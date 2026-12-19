package me.purainity.miuiperfecticons.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Collections
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

/** GitHub API 或文件通道触发速率限制 */
class RateLimitException(message: String) : IOException(message)

/** 携带令牌的请求被 401 拒绝，属确定性失败，不进入重试 */
private class AuthorizationFailure(message: String) : IOException(message)

/**
 * 上游图标仓库同步与本地缓存管理
 * 支持主图标库主题同步与历史图标存档（addition/Icons_Archiving）按需增量同步
 */
class GitHubRepository(
    val directory: File,
    private val ensureActive: () -> Unit = {},
    private val log: (String) -> Unit = {},
    private val progress: (Long, Long) -> Unit = { _, _ -> },
    private val endpoint: GitHubEndpoint = GitHubEndpoint(),
    private val trustedEndpoint: GitHubEndpoint = GitHubEndpoint(token = endpoint.token),
) {
    /** size 为 -1 表示体积未知（Compare 变更表不含文件大小），下载校验后按实际字节回填 */
    data class Entry(val path: String, val sha: String, var size: Long)

    private val indexFile = File(directory, "index.json")
    private val indexLock = Any()
    private val index = readIndex()
    private var dirtyCount = 0

    val files: File get() = File(directory, "repo")
    private val mirroredApi: Boolean get() = endpoint.apiBase != trustedEndpoint.apiBase

    fun cachedCommit(): String? = synchronized(indexLock) { index.optString("commit").takeIf { it.isNotEmpty() } }

    fun cachedDate(): Long = synchronized(indexLock) { index.optLong("date", 0L) }

    fun iconCount(): Int? = File(files, "icons").takeIf { it.isDirectory }?.listFiles()?.count { it.isDirectory }

    /** 快速校验指定主题的本地快照是否完整可用 */
    fun hasCompleteSnapshot(themeId: String): Boolean =
        themeId.matches(RepositoryRules.THEME_ID_PATTERN) && try {
            val entries = validatedSnapshot(File(directory, "snapshot-$themeId.json"))
            val prefixes = RepositoryRules.prefixes(themeId)
            entries != null &&
                entries.all { entry -> prefixes.any { RepositoryRules.contains(it, entry.path) } } &&
                entries.mapTo(HashSet()) { it.path }.let { wanted ->
                    RepositoryRules.hasRequiredPackageFiles(wanted, themeId) &&
                        CacheContents.unexpected(files, prefixes, wanted, ensureActive).isEmpty()
                }
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            false
        }

    /** 读取已校验完整的历史图标存档清单 */
    fun cachedArchiveEntries(): List<Entry>? =
        validatedSnapshot(File(directory, "archive-snapshot.json"), RepositoryRules.ARCHIVE_PREFIX)

    /** 版本检查：优先主站 Atom feed（不占 API 限额），失败回退 commits API（ETag 304 复用） */
    fun latestCommit(): String = synchronized(API_LOCK) {
        // 自定义 API 镜像未配置主站镜像时直接请求镜像 API，避免触碰官方主站
        if (!mirroredApi || endpoint.siteBase != trustedEndpoint.siteBase) {
            probeAtomFeed(endpoint.atomUrl())?.let { return@synchronized it }
        }
        val metadata = readApiMetadata().takeIf { it.optString("base") == endpoint.apiBase } ?: JSONObject()
        val etag = metadata.optString("etag").takeIf { it.isNotEmpty() }
        val cachedLatest = metadata.optString("latest").takeIf { it.isNotEmpty() }
        val url = endpoint.apiUrl("commits?per_page=1")
        var response = requestBytes(url, if (cachedLatest == null) null else etag)
        if (response.code == 304 && cachedLatest != null) return@synchronized cachedLatest
        if (response.code == 304) response = requestBytes(url)
        val sha = JSONArray(response.body.toString(Charsets.UTF_8)).getJSONObject(0).getString("sha")
        requireSha(sha)
        saveApiMetadata(endpoint.apiBase, sha, response.etag)
        sha
    }

    /** 验证访问令牌有效性：直连 API 端点，不以不携带令牌的 Atom 结果替代 */
    fun verifyToken() {
        val response = requestBytes(endpoint.apiUrl("commits?per_page=1"))
        val sha = JSONArray(response.body.toString(Charsets.UTF_8)).getJSONObject(0).getString("sha")
        requireSha(sha)
    }

    /** 同步主题资源或历史图标存档，返回同步后的最新 commit SHA */
    fun synchronize(themeId: String, archiveOnly: Boolean = false): String {
        val commit = latestCommit()
        val prefixes = RepositoryRules.prefixes(themeId, archiveOnly)
        val snapshotName = if (archiveOnly) "archive-snapshot.json" else "snapshot-$themeId.json"
        val selected = selectEntries(commit, prefixes, snapshotName)
        if (selected.isEmpty()) throw IOException("仓库文件清单为空")
        if (!archiveOnly && !RepositoryRules.hasRequiredPackageFiles(selected.mapTo(HashSet()) { it.path }, themeId)) {
            throw IOException("仓库中缺少主图标库、所选主题或 MTZ 外壳")
        }

        val pending = selected.filterNot { isCached(it) }
        val totalBytes = if (pending.any { it.size < 0 }) 0L else pending.sumOf { it.size }
        if (pending.isEmpty()) {
            log(if (archiveOnly) "图标存档已是最新，无需下载" else "主图标仓库没有更新，无需下载")
        } else {
            val doneBytes = AtomicLong(0L)
            progress(0L, totalBytes)
            try {
                // 单文件重试耗尽不中断整轮，结束后对失败项统一补下一轮，仍失败才报错
                var failures = downloadRound(pending, commit, doneBytes, totalBytes)
                if (failures.isNotEmpty()) {
                    log("正在重试 ${failures.size} 个失败文件…")
                    failures = downloadRound(failures.map { it.entry }, commit, doneBytes, totalBytes)
                }
                if (failures.isNotEmpty()) {
                    val failure = failures.first()
                    val damaged = generateSequence(failure.cause as Throwable?) { it.cause }
                        .any { it.message?.contains("下载损坏") == true || it.message?.contains("文件大小与清单不一致") == true }
                    val message = if (damaged) "文件下载损坏，请重新尝试下载" else "文件下载失败"
                    throw IOException("$message：${failure.entry.path}", failure.cause)
                }
            } finally {
                synchronized(indexLock) { writeIndex() }
            }
        }

        ensureActive()
        val wanted = selected.mapTo(HashSet()) { it.path }
        CacheContents.removeUnexpected(CacheContents.unexpected(files, prefixes, wanted, ensureActive), ensureActive)
        if (selected.any { entry ->
                ensureActive()
                val file = safeFile(entry.path)
                !file.isFile || file.length() != entry.size
            }
        ) {
            throw IOException("缓存文件不完整，请重新下载资源")
        }

        synchronized(indexLock) {
            val paths = index.getJSONObject("paths")
            val sizes = index.getJSONObject("sizes")
            val obsolete = paths.keys().asSequence().toList()
                .filter { path -> prefixes.any { RepositoryRules.contains(it, path) } && path !in wanted }
            obsolete.forEach { path ->
                deleteFileAndEmptyParents(safeFile(path))
                paths.remove(path)
                sizes.remove(path)
            }
            if (!archiveOnly) {
                index.put("commit", commit)
                index.put("date", System.currentTimeMillis())
            }
            writeIndex()
            writeSnapshot(snapshotName, commit, selected)
        }
        return commit
    }

    private fun validatedSnapshot(snapshotFile: File, prefix: String? = null): List<Entry>? {
        return try {
            val snapshot = JSONObject(snapshotFile.readText())
            if (snapshot.optInt("version") != SNAPSHOT_VERSION) return null
            val items = snapshot.getJSONArray("files")
            if (items.length() == 0) return null
            val paths = synchronized(indexLock) { index.getJSONObject("paths") }
            val seen = HashSet<String>(items.length())
            val result = ArrayList<Entry>(items.length())
            for (i in 0 until items.length()) {
                ensureActive()
                val item = items.getJSONObject(i)
                val path = item.getString("path")
                val sha = item.getString("sha")
                val size = item.getLong("size")
                val file = safeFile(path)
                if (!RepositoryRules.validPath(path) || (prefix != null && !path.startsWith(prefix)) ||
                    !seen.add(path) || !sha.matches(RepositoryRules.SHA_PATTERN) || size < 0 ||
                    paths.optString(path) != sha || !file.isFile || file.length() != size
                ) {
                    return null
                }
                result.add(Entry(path, sha, size))
            }
            result
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    /** 清单选择：同源快照与最新提交一致时零请求复用；否则优先 Compare 增量，不可靠时回退全量 Trees */
    private fun selectEntries(commit: String, prefixes: List<String>, snapshotName: String): List<Entry> {
        val base = readSnapshotBase(File(directory, snapshotName))
        if (base != null) {
            if (base.first == commit) return base.second
            val merged = probeCompare(base.first, commit)?.let { diff ->
                try {
                    RepositoryCompare.merge(base.second, diff, prefixes)
                } catch (_: Exception) {
                    null
                }
            }
            if (merged != null) return merged
            log("正在拉取完整文件清单…")
        }
        return listFromTrees(commit, prefixes)
    }

    private fun readSnapshotBase(snapshotFile: File): Pair<String, List<Entry>>? {
        return try {
            val snapshot = JSONObject(snapshotFile.readText())
            if (snapshot.optInt("version") != SNAPSHOT_VERSION || snapshot.optString("apiBase") != endpoint.apiBase) {
                return null
            }
            val baseCommit = snapshot.optString("commit")
            if (!baseCommit.matches(RepositoryRules.SHA_PATTERN)) return null
            val items = snapshot.getJSONArray("files")
            if (items.length() == 0) return null
            val entries = ArrayList<Entry>(items.length())
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val path = item.getString("path")
                val sha = item.getString("sha")
                val size = item.getLong("size")
                if (!RepositoryRules.validPath(path) || !sha.matches(RepositoryRules.SHA_PATTERN) || size < 0) return null
                entries.add(Entry(path, sha, size))
            }
            baseCommit to entries
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    /** Atom feed 属零限额优化通道：单次不重试，失败立即回退 commits API */
    private fun probeAtomFeed(url: String): String? {
        return try {
            ensureActive()
            val connection = open(url, noCache = true)
            try {
                if (connection.responseCode != 200) return null
                val xml = connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
                Regex("/commit/([0-9a-f]{40})").find(xml)?.groupValues?.get(1)?.also(::requireSha)
            } finally {
                connection.disconnect()
            }
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    /** Compare 增量通道：单次尝试，任意失败回退全量 Trees */
    private fun probeCompare(base: String, commit: String): JSONObject? {
        return try {
            ensureActive()
            val connection = open(endpoint.apiUrl("compare/$base...$commit"))
            try {
                if (connection.responseCode != 200) return null
                JSONObject(connection.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8))
            } finally {
                connection.disconnect()
            }
        } catch (error: InterruptedException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private fun listFromTrees(commit: String, prefixes: List<String>): List<Entry> {
        val response = requestBytes(endpoint.apiUrl("git/trees/$commit?recursive=1"))
        val tree = JSONObject(response.body.toString(Charsets.UTF_8))
        if (tree.optBoolean("truncated")) throw IOException("GitHub 文件清单不完整，请稍后重试")
        val items = tree.getJSONArray("tree")
        val selected = ArrayList<Entry>()
        for (i in 0 until items.length()) {
            ensureActive()
            val item = items.getJSONObject(i)
            val path = item.getString("path")
            if (item.optString("type") != "blob" || item.optString("mode") == "120000" ||
                prefixes.none { RepositoryRules.contains(it, path) }
            ) {
                continue
            }
            if (!RepositoryRules.validPath(path)) throw IOException("仓库包含无效路径")
            val sha = item.getString("sha")
            requireSha(sha)
            val size = item.optLong("size", -1L)
            if (size < 0) throw IOException("文件清单缺少大小：$path")
            selected.add(Entry(path, sha, size))
        }
        return selected
    }

    /** 快速判断文件是否已缓存：命中索引且磁盘长度一致即跳过，仅在索引缺失或体积未知时校验摘要 */
    private fun isCached(entry: Entry): Boolean {
        val file = safeFile(entry.path)
        if (!file.isFile) return false
        val actualLength = file.length()
        synchronized(indexLock) {
            val paths = index.getJSONObject("paths")
            val sizes = index.getJSONObject("sizes")
            if (paths.optString(entry.path) == entry.sha) {
                if (entry.size >= 0 && actualLength == entry.size) {
                    if (sizes.optLong(entry.path, -1L) != entry.size) {
                        sizes.put(entry.path, entry.size)
                        dirtyCount++
                    }
                    return true
                }
                if (entry.size < 0) {
                    val indexedSize = sizes.optLong(entry.path, -1L)
                    if (indexedSize >= 0 && actualLength == indexedSize) {
                        entry.size = indexedSize
                        return true
                    }
                }
            }
        }

        // 索引缺失、旧版索引未记录大小或发生切换时，校验真实文件内容并补写索引
        val targetSize = if (entry.size < 0) actualLength else entry.size
        if (!GitBlob.matches(file, targetSize, entry.sha, ensureActive)) return false
        entry.size = targetSize
        synchronized(indexLock) {
            index.getJSONObject("paths").put(entry.path, entry.sha)
            index.getJSONObject("sizes").put(entry.path, targetSize)
            dirtyCount++
        }
        return true
    }

    private data class DownloadFailure(val entry: Entry, val cause: Exception)

    private fun downloadRound(
        entries: List<Entry>,
        commit: String,
        doneBytes: AtomicLong,
        totalBytes: Long,
    ): List<DownloadFailure> {
        val failures = Collections.synchronizedList(mutableListOf<DownloadFailure>())
        val executor = Executors.newFixedThreadPool(DOWNLOAD_CONCURRENCY)
        val completion = ExecutorCompletionService<Unit>(executor)
        try {
            entries.forEach { entry ->
                completion.submit {
                    ensureActive()
                    try {
                        downloadWithRetry(entry, commit)
                        synchronized(indexLock) {
                            index.getJSONObject("paths").put(entry.path, entry.sha)
                            index.getJSONObject("sizes").put(entry.path, entry.size)
                            if (++dirtyCount >= INDEX_FLUSH_INTERVAL) writeIndex()
                        }
                        progress(doneBytes.addAndGet(entry.size), totalBytes)
                    } catch (error: InterruptedException) {
                        throw error
                    } catch (error: AuthorizationFailure) {
                        throw error
                    } catch (error: RateLimitException) {
                        throw error
                    } catch (error: Exception) {
                        ensureActive()
                        failures += DownloadFailure(entry, error)
                    }
                }
            }
            repeat(entries.size) {
                ensureActive()
                try {
                    completion.take().get()
                } catch (error: ExecutionException) {
                    when (val cause = error.cause) {
                        is InterruptedException -> throw cause
                        is AuthorizationFailure -> throw cause
                        is RateLimitException -> throw cause
                        else -> throw IOException("下载任务失败", cause)
                    }
                }
            }
        } finally {
            executor.shutdownNow()
            executor.awaitTermination(35, TimeUnit.SECONDS)
        }
        return failures.toList()
    }

    /** raw 主通道最多 6 次尝试（指数退避上限 16s），耗尽后经 GitHub Blob API 兜底 2 次 */
    private fun downloadWithRetry(entry: Entry, commit: String) {
        var lastError: Exception? = null
        val rawUrl = endpoint.rawUrl(commit, encodePath(entry.path))
        for (attempt in 0 until MAX_RAW_ATTEMPTS) {
            ensureActive()
            try {
                fetchToFile(entry, rawUrl)
                return
            } catch (error: InterruptedException) {
                throw error
            } catch (error: AuthorizationFailure) {
                throw error
            } catch (error: RateLimitException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                lastError = error
                if (attempt < MAX_RAW_ATTEMPTS - 1) Thread.sleep(minOf(1000L shl attempt, MAX_BACKOFF_MS))
            }
        }
        val blobUrl = endpoint.apiUrl("git/blobs/${entry.sha}")
        for (attempt in 0 until MAX_BLOB_ATTEMPTS) {
            ensureActive()
            try {
                fetchToFile(entry, blobUrl, accept = "application/vnd.github.raw")
                return
            } catch (error: InterruptedException) {
                throw error
            } catch (error: AuthorizationFailure) {
                throw error
            } catch (error: RateLimitException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                lastError = error
                if (attempt < MAX_BLOB_ATTEMPTS - 1) Thread.sleep(2000L)
            }
        }
        throw IOException("下载失败：${entry.path}", lastError)
    }

    private fun fetchToFile(entry: Entry, url: String, accept: String? = null) {
        val target = safeFile(entry.path)
        target.parentFile?.mkdirs()
        val temporary = File.createTempFile("download-", ".tmp", target.parentFile)
        var connection: HttpURLConnection? = null
        try {
            connection = open(url)
            if (accept != null) connection.setRequestProperty("Accept", accept)
            val code = connection.responseCode
            if (code == 401 && endpoint.authorize(url) != null) throw AuthorizationFailure("GitHub 令牌无效或已过期")
            if (code == 403 && connection.getHeaderField("X-RateLimit-Remaining") == "0") throw rateLimitFailure()
            if (code != 200) throw IOException("下载失败：HTTP $code")
            connection.inputStream.use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            // 仅在 blob SHA 校验通过后才回填未知体积并原子落盘
            val expectedSize = if (entry.size < 0) temporary.length() else entry.size
            val actualSha = temporary.inputStream().buffered().use { GitBlob.digest(expectedSize, it, ensureActive) }
            if (actualSha != entry.sha) throw IOException("文件下载损坏，请重新尝试下载：${entry.path}")
            atomicReplace(temporary, target)
            entry.size = expectedSize
        } finally {
            connection?.disconnect()
            temporary.delete()
        }
    }

    private class Response(val code: Int, val body: ByteArray, val etag: String?)

    private fun requestBytes(url: String, etag: String? = null): Response {
        var lastError: IOException? = null
        repeat(MAX_RAW_ATTEMPTS) { attempt ->
            ensureActive()
            val connection = open(url, noCache = true)
            try {
                if (etag != null) connection.setRequestProperty("If-None-Match", etag)
                val code = connection.responseCode
                if (code == 401 && endpoint.authorize(url) != null) throw AuthorizationFailure("GitHub 令牌无效或已过期")
                if (code == 403 && connection.getHeaderField("X-RateLimit-Remaining") == "0") throw rateLimitFailure()
                if (code == 304) return Response(code, byteArrayOf(), connection.getHeaderField("ETag"))
                if (code != 200) throw IOException("GitHub 请求失败：HTTP $code")
                val body = connection.inputStream.use { it.readBytes() }
                return Response(code, body, connection.getHeaderField("ETag"))
            } catch (error: RateLimitException) {
                throw error
            } catch (error: AuthorizationFailure) {
                throw error
            } catch (error: IOException) {
                lastError = error
                ensureActive()
                if (attempt < MAX_RAW_ATTEMPTS - 1) Thread.sleep(minOf(1000L shl attempt, MAX_BACKOFF_MS))
            } finally {
                connection.disconnect()
            }
        }
        val error = lastError ?: IOException("GitHub 请求失败")
        if (error is UnknownHostException || error is SocketTimeoutException ||
            error is ConnectException || error is SSLException
        ) {
            throw IOException("未检测到网络连接，取消操作。请检查网络后重试", error)
        }
        throw error
    }

    private fun open(url: String, noCache: Boolean = false): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = endpoint.followRedirectsFor(url)
            if (noCache) {
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            setRequestProperty("User-Agent", "MIUI-Perfect-Icons")
            setRequestProperty("Accept", "application/vnd.github+json")
            endpoint.authorize(url)?.let { setRequestProperty("Authorization", "Bearer $it") }
        }

    private fun rateLimitFailure(): RateLimitException = RateLimitException(
        if (endpoint.token == null) "GitHub 匿名 API 限额已用完，请稍后重试" else "GitHub API 限额已用完，请稍后重试",
    )

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    private fun safeFile(path: String): File {
        require(RepositoryRules.validPath(path))
        val root = files.canonicalFile
        val result = File(root, path).canonicalFile
        require(result.path.startsWith(root.path + File.separator))
        return result
    }

    private fun deleteFileAndEmptyParents(file: File) {
        file.delete()
        var parent = file.parentFile
        val root = files.canonicalFile
        while (parent != null && parent != root && parent.isDirectory && parent.list()?.isEmpty() == true) {
            if (!parent.delete()) break
            parent = parent.parentFile
        }
    }

    private fun readIndex(): JSONObject = try {
        JSONObject(indexFile.readText()).apply {
            if (!has("paths")) put("paths", JSONObject())
            if (!has("sizes")) put("sizes", JSONObject())
        }
    } catch (_: Exception) {
        JSONObject().put("paths", JSONObject()).put("sizes", JSONObject())
    }

    private fun writeIndex() {
        directory.mkdirs()
        val temp = File(directory, "index.json.tmp")
        temp.writeText(index.toString())
        atomicReplace(temp, indexFile)
        dirtyCount = 0
    }

    private fun writeSnapshot(snapshotName: String, commit: String, entries: List<Entry>) {
        directory.mkdirs()
        val payload = JSONObject()
            .put("version", SNAPSHOT_VERSION)
            .put("commit", commit)
            .put("apiBase", endpoint.apiBase)
            .put(
                "files",
                JSONArray().apply {
                    entries.forEach {
                        put(JSONObject().put("path", it.path).put("sha", it.sha).put("size", it.size))
                    }
                },
            )
        val temp = File(directory, "$snapshotName.tmp")
        temp.writeText(payload.toString())
        atomicReplace(temp, File(directory, snapshotName))
    }

    private fun readApiMetadata(): JSONObject = try {
        JSONObject(File(directory, "api.json").readText())
    } catch (_: Exception) {
        JSONObject()
    }

    private fun saveApiMetadata(base: String, sha: String, etag: String?) {
        directory.mkdirs()
        val temp = File(directory, "api.json.tmp")
        temp.writeText(JSONObject().put("base", base).put("latest", sha).put("etag", etag ?: "").toString())
        atomicReplace(temp, File(directory, "api.json"))
    }

    private fun atomicReplace(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun requireSha(sha: String) {
        if (!sha.matches(RepositoryRules.SHA_PATTERN)) throw IOException("GitHub 返回了无效的 SHA")
    }

    companion object {
        private const val SNAPSHOT_VERSION = 2
        private const val DOWNLOAD_CONCURRENCY = 6
        private const val MAX_RAW_ATTEMPTS = 6
        private const val MAX_BLOB_ATTEMPTS = 2
        private const val MAX_BACKOFF_MS = 16_000L
        private const val INDEX_FLUSH_INTERVAL = 32
        private val API_LOCK = Any()

        /** 资源缓存自有文件范围：清理与统计仅触碰这些，不动同目录的更新日志缓存 */
        private fun isManaged(name: String): Boolean =
            name == "repo" || name == "index.json" || name == "api.json" ||
                name == "index.json.tmp" || name == "api.json.tmp" ||
                name == "archive-snapshot.json" || name.startsWith("snapshot-")

        fun cacheSize(directory: File): Long =
            directory.listFiles()?.filter { isManaged(it.name) }?.sumOf { file ->
                if (file.isDirectory) file.walkTopDown().filter { it.isFile }.sumOf { it.length() } else file.length()
            } ?: 0L

        fun clear(directory: File): Boolean =
            directory.listFiles()?.filter { isManaged(it.name) }?.all { it.deleteRecursively() } ?: true
    }
}
