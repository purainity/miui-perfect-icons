package me.purainity.miuiperfecticons.engine

import java.net.HttpURLConnection
import java.net.URL

/** 沿用原版接口拉取首页中文公告，上限 64 KB */
object AnnouncementClient {
    private const val URL_ANNOUNCEMENT = "https://miuiicons-generic.pkg.coding.net/icons/files/announce3000.txt?version=latest"
    private const val MAX_CHARS = 65_536

    fun fetch(): String? {
        val connection = (URL(URL_ANNOUNCEMENT).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "MIUI-Perfect-Icons")
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val text = StringBuilder()
                val buffer = CharArray(4096)
                while (text.length < MAX_CHARS) {
                    val count = reader.read(buffer, 0, minOf(buffer.size, MAX_CHARS - text.length))
                    if (count < 0) break
                    text.appendRange(buffer, 0, count)
                }
                text.toString().trim().takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
