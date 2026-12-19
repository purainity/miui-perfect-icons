package me.purainity.miuiperfecticons.engine

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Git blob 摘要计算与校验（格式为 "blob <size>\0<content>" 的 SHA-1） */
object GitBlob {
    fun matches(file: File, size: Long, sha: String, ensureActive: () -> Unit = {}): Boolean {
        return try {
            ensureActive()
            if (!file.isFile || file.length() != size) return false
            file.inputStream().buffered().use { digest(size, it, ensureActive) == sha }
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    fun digest(size: Long, input: InputStream, ensureActive: () -> Unit = {}): String {
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob $size\u0000".toByteArray(Charsets.UTF_8))
        var actual = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
            actual += count
        }
        require(actual == size) { "文件大小与清单不一致" }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

/** 仓库路径合法性、主题拉取前缀与装配必需文件规则 */
object RepositoryRules {
    const val ARCHIVE_PREFIX = "addition/Icons_Archiving/"
    val SHA_PATTERN = Regex("[0-9a-f]{40}")
    val THEME_ID_PATTERN = Regex("[A-Za-z0-9_-]+")
    private val EXCLUDED_COMMON_THEMES = setOf("lrone", "luck7")

    fun validPath(path: String): Boolean = path.isNotEmpty() && !path.startsWith('/') &&
        !path.contains('\\') && path.split('/').all { it.isNotEmpty() && it != "." && it != ".." && '\u0000' !in it }

    /** 计算同步所需的仓库路径前缀；lrone 与 luck7 不并入 themes/common */
    fun prefixes(themeId: String, archiveOnly: Boolean = false): List<String> {
        require(themeId.matches(THEME_ID_PATTERN))
        if (archiveOnly) return listOf(ARCHIVE_PREFIX)
        return buildList {
            add("icons/")
            add("themes/$themeId/")
            if (themeId !in EXCLUDED_COMMON_THEMES) add("themes/common/")
            add("addition/mtz/")
            add("addition/transform_config.xml")
            add("addition/transform_config2.xml")
        }
    }

    /** 校验文件清单是否覆盖装配所需的核心目录与 MTZ 外壳 */
    fun hasRequiredPackageFiles(paths: Set<String>, themeId: String): Boolean =
        paths.any { it.startsWith("icons/") } &&
            paths.any { it.startsWith("themes/$themeId/") } &&
            "addition/mtz/description.xml" in paths &&
            "addition/mtz/com.miui.home" in paths

    /** 目录前缀以 / 结尾做前缀匹配，单文件前缀要求路径全等 */
    fun contains(prefix: String, path: String): Boolean =
        if (prefix.endsWith('/')) path.startsWith(prefix) else path == prefix
}
