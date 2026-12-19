package me.purainity.miuiperfecticons.engine

/**
 * GitHub 访问端点配置：管理访问令牌及 API / 主站 / 文件下载三组地址基址
 * 令牌仅附带于官方 api.github.com 与 raw.githubusercontent.com 请求，主站域及第三方镜像一律不发送令牌
 * rawBase 以 @ 结尾表示 jsDelivr 引用形态（{base}{commit}/{path}），其余形态按 {base}/{commit}/{path} 拼接
 */
class GitHubEndpoint(
    val token: String? = null,
    val apiBase: String = API_DEFAULT,
    val rawBase: String = RAW_DEFAULT,
    val siteBase: String = SITE_DEFAULT,
) {
    fun apiUrl(path: String): String = "$apiBase/$path"

    fun siteUrl(path: String): String = "$siteBase/$path"

    /** 版本检查优先通道：主站 Atom feed（不占 API 限额） */
    fun atomUrl(): String = siteUrl("commits/main.atom")

    fun rawUrl(commit: String, encodedPath: String): String =
        if (rawBase.endsWith(AT)) "$rawBase$commit/$encodedPath" else "$rawBase/$commit/$encodedPath"

    /** 仅向官方 API 与 raw 域名提供访问令牌 */
    fun authorize(url: String): String? =
        token?.takeIf { url.startsWith("$API_HOST/") || url.startsWith("$RAW_HOST/") }

    /** 镜像请求跟随服务端 30x 重定向，官方域名维持不重定向语义 */
    val followRedirects: Boolean
        get() = apiBase != API_DEFAULT || rawBase != RAW_DEFAULT || siteBase != SITE_DEFAULT

    fun followRedirectsFor(url: String): Boolean = followRedirects &&
        OFFICIAL_HOSTS.none { url.startsWith("$it/") }

    companion object {
        const val API_DEFAULT = "https://api.github.com/repos/pzcn/Perfect-Icons-Completion-Project"
        const val RAW_DEFAULT = "https://raw.githubusercontent.com/pzcn/Perfect-Icons-Completion-Project"
        const val SITE_DEFAULT = "https://github.com/pzcn/Perfect-Icons-Completion-Project"

        private const val API_HOST = "https://api.github.com"
        private const val RAW_HOST = "https://raw.githubusercontent.com"
        private const val SITE_HOST = "https://github.com"
        private const val AT = "@"
        private val OFFICIAL_HOSTS = listOf(API_HOST, RAW_HOST, SITE_HOST)

        /** 规范化用户输入的基址：去除首尾空白与尾部斜杠，要求 http/https 开头且不含空白 */
        fun normalize(value: String): String? {
            val trimmed = value.trim().trimEnd('/')
            return trimmed.takeIf { it.matches(Regex("https?://\\S+")) }
        }
    }
}
