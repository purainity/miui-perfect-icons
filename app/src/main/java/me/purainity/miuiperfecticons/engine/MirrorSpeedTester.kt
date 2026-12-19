package me.purainity.miuiperfecticons.engine

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/** 镜像文件通道延迟测速：下载固定 commit 引用的 710 字节示例 PNG 并校验文件头 */
object MirrorSpeedTester {
    sealed class Result {
        data class Success(val seconds: Double) : Result()
        data object Timeout : Result()
        data object Failed : Result()
    }

    suspend fun measure(endpoint: GitHubEndpoint): Result = withContext(Dispatchers.IO) {
        val url = endpoint.rawUrl(SPEED_TEST_COMMIT, SPEED_TEST_PATH)
        var connection: HttpURLConnection? = null
        try {
            val start = SystemClock.elapsedRealtime()
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext Result.Failed

            var total = 0L
            val head = ByteArray(PNG_SIGNATURE.size)
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            connection.inputStream.use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (total < head.size) {
                        val copy = minOf(count, head.size - total.toInt())
                        System.arraycopy(buffer, 0, head, total.toInt(), copy)
                    }
                    total += count
                }
            }
            if (total < head.size || !head.contentEquals(PNG_SIGNATURE)) return@withContext Result.Failed
            Result.Success((SystemClock.elapsedRealtime() - start) / 1000.0)
        } catch (error: CancellationException) {
            throw error
        } catch (_: SocketTimeoutException) {
            Result.Timeout
        } catch (_: Exception) {
            Result.Failed
        } finally {
            connection?.disconnect()
        }
    }

    // 必须使用 commit SHA 引用：jsDelivr 的分支引用对本仓库大文件树回源失败
    private const val SPEED_TEST_COMMIT = "fb8b5c9224510fedb653a7dceafdcb364b4e2263"
    private const val SPEED_TEST_PATH = "addition/Icons_Addon/icons/miui.icons.example/0.png"
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
}
