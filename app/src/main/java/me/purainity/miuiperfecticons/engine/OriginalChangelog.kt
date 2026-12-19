package me.purainity.miuiperfecticons.engine

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** 解析原版 changelog2.xml，保留发布时间、完整正文、作者与可选详情链接 */
object OriginalChangelog {
    data class Entry(val date: String, val message: String, val author: String?, val url: String?)

    fun parse(source: String): List<Entry> {
        val document = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                isExpandEntityReferences = false
            }
            // 原版日志由多个独立 group 节点拼接而成，包裹根节点后解析
            factory.newDocumentBuilder().parse(InputSource(StringReader("<root>$source</root>")))
        } catch (error: Exception) {
            throw IOException("更新日志格式无效", error)
        }

        val groups = document.documentElement.getElementsByTagName("group")
        val result = ArrayList<Entry>(groups.length)
        for (index in 0 until groups.length) {
            val group = groups.item(index) as? Element ?: continue
            val text = group.getElementsByTagName("text").item(0) as? Element ?: continue
            val date = text.getElementsByTagName("title").item(0)?.textContent?.trim().orEmpty()
            val description = text.getElementsByTagName("desc").item(0)?.textContent?.trim().orEmpty()
            if (date.isEmpty() || description.isEmpty()) continue

            val lines = description.lines()
            val authorMatch = Regex("^by\\s+(.+)$").matchEntire(lines.last().trim())
            val message = if (authorMatch == null) description else lines.dropLast(1).joinToString("\n").trimEnd()
            val author = authorMatch?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            val link = (text.getElementsByTagName("slice").item(0) as? Element)?.getAttribute("link")
            val url = link?.takeIf { value ->
                runCatching {
                    val uri = URI(value)
                    uri.scheme.equals("https", true) && uri.host.equals("github.com", true)
                }.getOrDefault(false)
            }
            result.add(Entry(date, message, author, url))
        }
        if (result.isEmpty()) throw IOException("更新日志没有可显示的内容")
        return result
    }

    /** 将提交信息拆分为首行标题与可选正文 */
    fun splitMessage(message: String): Pair<String, String?> {
        val separator = message.indexOf('\n')
        if (separator < 0) return message.trimEnd('\r') to null
        val title = message.substring(0, separator).trimEnd('\r')
        val details = message.substring(separator + 1).trim('\r', '\n').takeUnless { it.isBlank() }
        return title to details
    }

    /** 原版工作流记录上海时间，展示时换算至设备时区 */
    fun localDate(date: String, zone: ZoneId = ZoneId.systemDefault()): String = try {
        val formatter = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm", Locale.ROOT)
        LocalDateTime.parse(date, formatter)
            .atZone(ZoneId.of("Asia/Shanghai"))
            .withZoneSameInstant(zone)
            .format(formatter)
    } catch (_: Exception) {
        date
    }

    fun latestDate(date: String, zone: ZoneId = ZoneId.systemDefault()): String? =
        localDate(date, zone).take(10)
            .takeIf { it.matches(Regex("\\d{4}\\.\\d{2}\\.\\d{2}")) }
            ?.replace('.', '-')
}

/** 负责原版更新日志的网络拉取与本地持久缓存（离线可看，刷新失败保留旧缓存） */
class OriginalChangelogRepository(private val directory: File, private val url: String = SOURCE) {
    private val cacheFile = File(directory, "original-changelog.xml")

    fun cached(): List<OriginalChangelog.Entry>? = try {
        OriginalChangelog.parse(cacheFile.readText(Charsets.UTF_8))
    } catch (_: Exception) {
        null
    }

    fun refresh(): List<OriginalChangelog.Entry> {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "MIUI-Perfect-Icons")
        }
        val content = try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("更新日志请求失败：HTTP ${connection.responseCode}")
            }
            connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("操作已取消")
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_BYTES) throw IOException("更新日志文件过大")
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }
        } finally {
            connection.disconnect()
        }

        val entries = OriginalChangelog.parse(content)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建更新日志缓存目录")
        val temp = File.createTempFile("changelog-", ".tmp", directory)
        try {
            temp.writeText(content, Charsets.UTF_8)
            try {
                Files.move(temp.toPath(), cacheFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), cacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
        return entries
    }

    private companion object {
        const val SOURCE = "https://miuiicons-generic.pkg.coding.net/icons/files/changelog2.xml?version=latest"
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
