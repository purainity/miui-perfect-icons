package me.purainity.miuiperfecticons.engine

import org.json.JSONObject

/**
 * GitHub Compare API 增量合并：将两提交间的变更表套用到上次快照条目
 * 遇到分叉、提交跨度过大、文件达到截断上限或条目不完整时返回 null，由调用方回退全量 Trees 清单
 */
object RepositoryCompare {
    const val MAX_AHEAD = 200
    const val MAX_FILES = 300

    /** 变更文件不含体积信息，暂以 -1 占位，校验或下载后由调用方按实际字节数回填 */
    fun merge(
        base: List<GitHubRepository.Entry>,
        diff: JSONObject,
        prefixes: List<String>,
    ): List<GitHubRepository.Entry>? {
        if (diff.optString("status") != "ahead") return null
        if (diff.optInt("ahead_by", Int.MAX_VALUE) > MAX_AHEAD) return null
        val files = diff.optJSONArray("files") ?: return null
        if (files.length() >= MAX_FILES) return null

        val byPath = LinkedHashMap<String, GitHubRepository.Entry>(base.size)
        for (entry in base) {
            if (byPath.put(entry.path, entry) != null) return null
        }

        val removed = HashSet<String>()
        val changes = ArrayList<GitHubRepository.Entry>()
        val destinations = HashSet<String>()
        for (index in 0 until files.length()) {
            val item = files.getJSONObject(index)
            val path = item.optString("filename")
            val previous = item.optString("previous_filename").takeIf { it.isNotEmpty() }
            val status = item.optString("status")
            if (!RepositoryRules.validPath(path) || !destinations.add(path)) return null
            if (previous != null && !RepositoryRules.validPath(previous)) return null
            if ((status == "renamed") != (previous != null)) return null
            if (previous != null) removed.add(previous)

            when (status) {
                "removed" -> removed.add(path)
                "added", "modified", "changed", "renamed" -> {
                    if (prefixes.none { RepositoryRules.contains(it, path) }) continue
                    val sha = item.optString("sha")
                    if (!sha.matches(RepositoryRules.SHA_PATTERN)) return null
                    changes.add(GitHubRepository.Entry(path, sha, -1))
                }
                else -> return null
            }
        }

        // 先移除全部删除与重命名源路径，再写入新路径，避免链式重命名互相覆盖
        removed.forEach(byPath::remove)
        changes.forEach { byPath[it.path] = it }
        return byPath.values.toList()
    }
}
