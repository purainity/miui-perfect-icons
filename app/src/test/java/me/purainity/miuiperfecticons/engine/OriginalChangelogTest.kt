package me.purainity.miuiperfecticons.engine

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetSocketAddress
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference

class OriginalChangelogTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun parsesMultilineEntriesTimezonesAndSafeLinks() {
        val xml = """
            <group><text><title>2026.10.24 14:08</title><desc>新增图标

            详情 A &amp; B
            by 作者</desc><slice link="https://github.com/pzcn/repo/commit/abc" /></text></group>
            <group><text><title>2023.02.14 19:14</title><desc>单行更新</desc><slice link="https://example.com/" /></text></group>
            <Error><Code>AccessDenied</Code></Error>
        """.trimIndent()
        val entries = OriginalChangelog.parse(xml)
        assertEquals(2, entries.size)
        assertEquals("新增图标\n\n详情 A & B", entries[0].message)
        assertEquals("作者", entries[0].author)
        assertEquals("https://github.com/pzcn/repo/commit/abc", entries[0].url)
        assertEquals("2026.10.24 06:08", OriginalChangelog.localDate(entries[0].date, ZoneId.of("UTC")))
        assertEquals("2026-10-23", OriginalChangelog.latestDate(entries[0].date, ZoneId.of("America/Los_Angeles")))

        val (title, details) = OriginalChangelog.splitMessage(entries[0].message)
        assertEquals("新增图标", title)
        assertEquals("详情 A & B", details)

        assertNull(entries[1].author)
        assertNull(entries[1].url)
        assertNull(OriginalChangelog.splitMessage(entries[1].message).second)
    }

    @Test
    fun repositoryRefreshesWithRedirectAndKeepsCacheOnFailure() {
        val payload = AtomicReference("<group><text><title>2026.10.24 14:08</title><desc>第一行\n第二行\nby 作者</desc></text></group>")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "/changelog")
            exchange.sendResponseHeaders(307, -1)
            exchange.close()
        }
        server.createContext("/changelog") { exchange ->
            val bytes = payload.get().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val repo = OriginalChangelogRepository(temporary.root, "http://127.0.0.1:${server.address.port}/redirect")
            val first = repo.refresh()
            assertEquals("第一行\n第二行", first.single().message)
            assertEquals(first, repo.cached())

            payload.set("<Error><Code>AccessDenied</Code></Error>")
            assertThrows(IOException::class.java) { repo.refresh() }
            assertEquals(first, repo.cached())
        } finally {
            server.stop(0)
        }
    }
}
