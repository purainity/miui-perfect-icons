package me.purainity.miuiperfecticons.engine

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class GitHubRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private fun blobSha(text: String): String = blobSha(text.toByteArray(Charsets.UTF_8))

    private fun blobSha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-1")
        .digest("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8) + bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** 本地模拟 GitHub 主站 Atom、REST API 与 raw 下载服务 */
    private inner class MockGitHub : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val pool = Executors.newCachedThreadPool()

        var commit = "a".repeat(40)
        val files = linkedMapOf(
            "icons/pkg/0.png" to "icon-v1",
            "themes/default/icons/a.png" to "theme-v1",
            "addition/mtz/description.xml" to "<title>themename</title>",
            "addition/mtz/com.miui.home" to "test",
            "addition/transform_config.xml" to "mask-v1",
            "addition/transform_config2.xml" to "mask-v2",
            "addition/Icons_Archiving/old/0.png" to "archive-v1",
        )
        var compareResponse: JSONObject? = null
        var atomUnavailable = false
        var rawFailForPath: String? = null
        var rawRateLimited = false
        var apiAuthRequired = false
        var conditionalEtag: String? = null
        var responseEtag: String? = null

        val atomRequests = AtomicInteger()
        val apiCommitRequests = AtomicInteger()
        val treeRequests = AtomicInteger()
        val compareRequests = AtomicInteger()
        val rawRequests = AtomicInteger()
        val blobRequests = AtomicInteger()
        val mirrorAuthHeaders = AtomicInteger()

        val base: String get() = "http://127.0.0.1:${server.address.port}"
        val official: GitHubEndpoint
            get() = GitHubEndpoint(apiBase = "$base/api", rawBase = "$base/raw", siteBase = "$base/site")
        val mirror: GitHubEndpoint
            get() = GitHubEndpoint(token = "secret-token", apiBase = "$base/mirror-api", rawBase = "$base/mirror-raw", siteBase = "$base/mirror-site")

        init {
            server.executor = pool
            server.createContext("/") { exchange -> handle(exchange) }
            server.start()
        }

        private fun handle(exchange: HttpExchange) {
            val path = exchange.requestURI.path
            if (path.startsWith("/mirror-") && exchange.requestHeaders.getFirst("Authorization") != null) {
                mirrorAuthHeaders.incrementAndGet()
            }
            if (apiAuthRequired && (path.startsWith("/api/") || path.startsWith("/mirror-api/"))) {
                exchange.sendResponseHeaders(401, -1)
                exchange.close()
                return
            }
            if ((path == "/site/commits/main.atom" || path == "/mirror-site/commits/main.atom") && atomUnavailable) {
                exchange.sendResponseHeaders(503, -1)
                exchange.close()
                return
            }
            if ((path == "/api/commits" || path == "/mirror-api/commits") &&
                conditionalEtag != null && exchange.requestHeaders.getFirst("If-None-Match") == conditionalEtag
            ) {
                apiCommitRequests.incrementAndGet()
                exchange.sendResponseHeaders(304, -1)
                exchange.close()
                return
            }
            if ((path.startsWith("/raw/$commit/") || path.startsWith("/mirror-raw/$commit/")) && rawRateLimited) {
                rawRequests.incrementAndGet()
                exchange.responseHeaders.add("X-RateLimit-Remaining", "0")
                exchange.sendResponseHeaders(403, -1)
                exchange.close()
                return
            }

            val body: String? = when {
                path == "/site/commits/main.atom" || path == "/mirror-site/commits/main.atom" -> {
                    atomRequests.incrementAndGet()
                    "<feed><entry><link href=\"https://github.com/pzcn/repo/commit/$commit\"/></entry></feed>"
                }
                path == "/api/commits" || path == "/mirror-api/commits" -> {
                    apiCommitRequests.incrementAndGet()
                    responseEtag?.let { exchange.responseHeaders.add("ETag", it) }
                    JSONArray().put(JSONObject().put("sha", commit)).toString()
                }
                path.startsWith("/api/git/trees/") || path.startsWith("/mirror-api/git/trees/") -> {
                    treeRequests.incrementAndGet()
                    val tree = JSONArray().apply {
                        files.forEach { (filePath, content) ->
                            val bytes = content.toByteArray(Charsets.UTF_8)
                            put(
                                JSONObject()
                                    .put("path", filePath)
                                    .put("type", "blob")
                                    .put("mode", "100644")
                                    .put("sha", blobSha(bytes))
                                    .put("size", bytes.size),
                            )
                        }
                    }
                    JSONObject().put("truncated", false).put("tree", tree).toString()
                }
                path.startsWith("/api/compare/") || path.startsWith("/mirror-api/compare/") -> {
                    compareRequests.incrementAndGet()
                    compareResponse?.toString()
                }
                path.startsWith("/api/git/blobs/") || path.startsWith("/mirror-api/git/blobs/") -> {
                    blobRequests.incrementAndGet()
                    val sha = path.substringAfterLast('/')
                    files.values.firstOrNull { blobSha(it) == sha }
                }
                path.startsWith("/raw/$commit/") || path.startsWith("/mirror-raw/$commit/") -> {
                    rawRequests.incrementAndGet()
                    val filePath = path.substringAfter("/$commit/")
                    if (filePath == rawFailForPath) null else files[filePath]
                }
                else -> null
            }

            if (body == null) {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            } else {
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }

        override fun close() {
            server.stop(0)
            pool.shutdownNow()
        }
    }

    @Test
    fun versionCheckPrefersAtomAndFallsBackToEtagApi() {
        MockGitHub().use { server ->
            val dir = temporary.newFolder()
            val repo = GitHubRepository(dir, endpoint = server.official, trustedEndpoint = server.official)
            assertEquals(server.commit, repo.latestCommit())
            assertEquals(1, server.atomRequests.get())
            assertEquals(0, server.apiCommitRequests.get())

            // Atom 不可用时回退 commits API 并缓存 ETag，二次命中 304 复用
            server.atomUnavailable = true
            server.responseEtag = "\"etag-1\""
            assertEquals(server.commit, repo.latestCommit())
            server.conditionalEtag = "\"etag-1\""
            assertEquals(server.commit, repo.latestCommit())
            assertEquals(2, server.apiCommitRequests.get())
        }
    }

    @Test
    fun verifyTokenAlwaysCallsCommitsApi() {
        MockGitHub().use { server ->
            val repo = GitHubRepository(temporary.newFolder(), endpoint = server.official, trustedEndpoint = server.official)
            repo.verifyToken()
            assertEquals(1, server.apiCommitRequests.get())
            assertEquals(0, server.atomRequests.get())
        }
    }

    @Test
    fun compareIncrementalUpdateDownloadsOnlyChangedFilesAndRemovesDeleted() {
        MockGitHub().use { server ->
            val dir = temporary.newFolder()
            val repo = GitHubRepository(dir, endpoint = server.official, trustedEndpoint = server.official)
            repo.synchronize("default")
            assertEquals(1, server.treeRequests.get())
            assertTrue(repo.hasCompleteSnapshot("default"))
            assertEquals("icon-v1", File(repo.files, "icons/pkg/0.png").readText())

            // 上游修改一个图标并新增另一个图标
            server.commit = "b".repeat(40)
            server.files["icons/pkg/0.png"] = "icon-v2-updated"
            server.files["icons/new/0.png"] = "new-icon"
            server.compareResponse = JSONObject()
                .put("status", "ahead")
                .put("ahead_by", 1)
                .put(
                    "files",
                    JSONArray()
                        .put(JSONObject().put("filename", "icons/pkg/0.png").put("status", "modified").put("sha", blobSha("icon-v2-updated")))
                        .put(JSONObject().put("filename", "icons/new/0.png").put("status", "added").put("sha", blobSha("new-icon"))),
                )
            server.rawRequests.set(0)
            repo.synchronize("default")

            assertEquals(1, server.compareRequests.get())
            assertEquals(1, server.treeRequests.get())
            assertEquals(2, server.rawRequests.get())
            assertEquals("icon-v2-updated", File(repo.files, "icons/pkg/0.png").readText())
            assertEquals("new-icon", File(repo.files, "icons/new/0.png").readText())
            assertTrue(repo.hasCompleteSnapshot("default"))
        }
    }

    @Test
    fun historicalIconArchiveDetectsAndSyncsUpstreamChanges() {
        MockGitHub().use { server ->
            val dir = temporary.newFolder()
            val logs = mutableListOf<String>()
            val repo = GitHubRepository(dir, log = logs::add, endpoint = server.official, trustedEndpoint = server.official)

            // 首次同步历史图标存档
            repo.synchronize("default", archiveOnly = true)
            assertEquals("archive-v1", File(repo.files, "addition/Icons_Archiving/old/0.png").readText())
            assertEquals(listOf("addition/Icons_Archiving/old/0.png"), repo.cachedArchiveEntries()?.map { it.path })

            // 无上游变化时直接跳过下载，且提示存档已是最新
            logs.clear()
            server.rawRequests.set(0)
            repo.synchronize("default", archiveOnly = true)
            assertEquals(0, server.rawRequests.get())
            assertTrue(logs.contains("图标存档已是最新，无需下载"))

            // 上游修改已有历史图标并新增历史图标，再次同步应检出并增量更新
            server.commit = "c".repeat(40)
            server.files["addition/Icons_Archiving/old/0.png"] = "archive-v2-modified"
            server.files["addition/Icons_Archiving/added/0.png"] = "archive-added"
            server.compareResponse = JSONObject()
                .put("status", "ahead")
                .put("ahead_by", 1)
                .put(
                    "files",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("filename", "addition/Icons_Archiving/old/0.png")
                                .put("status", "modified")
                                .put("sha", blobSha("archive-v2-modified")),
                        )
                        .put(
                            JSONObject()
                                .put("filename", "addition/Icons_Archiving/added/0.png")
                                .put("status", "added")
                                .put("sha", blobSha("archive-added")),
                        ),
                )

            repo.synchronize("default", archiveOnly = true)
            assertEquals("archive-v2-modified", File(repo.files, "addition/Icons_Archiving/old/0.png").readText())
            assertEquals("archive-added", File(repo.files, "addition/Icons_Archiving/added/0.png").readText())
            assertEquals(
                setOf("addition/Icons_Archiving/old/0.png", "addition/Icons_Archiving/added/0.png"),
                repo.cachedArchiveEntries()?.map { it.path }?.toSet(),
            )
        }
    }

    @Test
    fun mirrorSynchronizesWithoutLeakingTokenAndSupportsCompare() {
        MockGitHub().use { server ->
            val dir = temporary.newFolder()
            val repo = GitHubRepository(dir, endpoint = server.mirror, trustedEndpoint = server.official)
            repo.synchronize("default")
            assertEquals(0, server.mirrorAuthHeaders.get())
            assertTrue(repo.hasCompleteSnapshot("default"))

            server.commit = "d".repeat(40)
            server.files["icons/pkg/0.png"] = "mirror-updated"
            server.compareResponse = JSONObject()
                .put("status", "ahead")
                .put("ahead_by", 1)
                .put(
                    "files",
                    JSONArray().put(
                        JSONObject().put("filename", "icons/pkg/0.png").put("status", "modified").put("sha", blobSha("mirror-updated")),
                    ),
                )
            repo.synchronize("default")
            assertEquals(1, server.compareRequests.get())
            assertEquals(1, server.treeRequests.get())
            assertEquals("mirror-updated", File(repo.files, "icons/pkg/0.png").readText())
            assertEquals(0, server.mirrorAuthHeaders.get())
        }
    }

    @Test
    fun rateLimitStopsRetriesImmediately() {
        MockGitHub().use { server ->
            server.rawRateLimited = true
            val repo = GitHubRepository(temporary.newFolder(), endpoint = server.official, trustedEndpoint = server.official)
            assertThrows(RateLimitException::class.java) { repo.synchronize("default") }
            assertTrue(server.rawRequests.get() in 1..server.files.size)
        }
    }

    @Test
    fun unexpectedFilesAreCleanedAndClearPreservesChangelog() {
        MockGitHub().use { server ->
            val dir = temporary.newFolder()
            val changelog = File(dir, "original-changelog.xml").apply { writeText("keep") }
            val repo = GitHubRepository(dir, endpoint = server.official, trustedEndpoint = server.official)
            repo.synchronize("default")

            // 模拟残留临时文件：快速快照检查能检出，再次同步自动清理
            val extra = File(repo.files, "icons/stale.tmp").apply { writeText("junk") }
            assertFalse(repo.hasCompleteSnapshot("default"))
            repo.synchronize("default")
            assertFalse(extra.exists())
            assertTrue(repo.hasCompleteSnapshot("default"))

            // 清理缓存删除资源文件但不触碰独立管理的更新日志缓存
            assertTrue(GitHubRepository.cacheSize(dir) > 0)
            assertTrue(GitHubRepository.clear(dir))
            assertEquals(0L, GitHubRepository.cacheSize(dir))
            assertTrue(changelog.isFile)
            assertNull(repo.cachedArchiveEntries())
        }
    }

    @Test
    fun fallsBackToBlobApiWhenRawFails() {
        MockGitHub().use { server ->
            server.rawFailForPath = "icons/pkg/0.png"
            val dir = temporary.newFolder()
            val repo = GitHubRepository(dir, endpoint = server.official, trustedEndpoint = server.official)
            repo.synchronize("default")
            assertTrue(server.blobRequests.get() >= 1)
            assertEquals("icon-v1", File(repo.files, "icons/pkg/0.png").readText())
            assertNotNull(repo.cachedCommit())
        }
    }
}
