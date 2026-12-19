package me.purainity.miuiperfecticons.config

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import me.purainity.miuiperfecticons.engine.GitHubEndpoint

/** 统一管理应用持久化配置与内容缓存状态（保留原有文件名与键名以兼容升级） */
class AppSettings(context: Context) {
    private val appContext = context.applicationContext
    private val settings = appContext.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
    private val content = appContext.getSharedPreferences(PREFS_CONTENT, Context.MODE_PRIVATE)

    var theme: IconTheme
        get() = IconThemes.find(settings.getString(KEY_THEME, null))
        set(value) {
            require(IconThemes.all.contains(value))
            settings.edit { putString(KEY_THEME, value.id) }
        }

    var outputDirectory: Uri?
        get() = settings.getString(KEY_OUTPUT_DIRECTORY, null)?.let(Uri::parse)
        set(value) {
            settings.edit { putString(KEY_OUTPUT_DIRECTORY, value?.toString()) }
        }

    var customDirectory: Uri?
        get() = settings.getString(KEY_CUSTOM_DIRECTORY, null)?.let(Uri::parse)
        set(value) {
            settings.edit { putString(KEY_CUSTOM_DIRECTORY, value?.toString()) }
        }

    var customEnabled: Boolean
        get() = settings.getBoolean(KEY_CUSTOM_ENABLED, false)
        set(value) {
            settings.edit { putBoolean(KEY_CUSTOM_ENABLED, value) }
        }

    var disableAllDynamic: Boolean
        get() = settings.getBoolean(KEY_DISABLE_ALL, false)
        set(value) {
            settings.edit { putBoolean(KEY_DISABLE_ALL, value) }
        }

    var disabledPackages: Set<String>
        get() = settings.getStringSet(KEY_DISABLED_PACKAGES, emptySet())?.toSet() ?: emptySet()
        set(value) {
            settings.edit { putStringSet(KEY_DISABLED_PACKAGES, value.toSet()) }
        }

    /** 通过 getprop 读取 ro.miui.ui.version.code（避免私有 API 反射），无法读取或非数字时返回 null */
    val systemVersion: String? by lazy {
        try {
            ProcessBuilder("getprop", "ro.miui.ui.version.code")
                .start()
                .inputStream
                .bufferedReader()
                .use { it.readLine().orEmpty().trim() }
                .takeIf { it.toIntOrNull() != null }
        } catch (_: Exception) {
            null
        }
    }

    var useNewMask: Boolean
        get() = settings.getBoolean(KEY_NEW_MASK, MaskDefaults.useNewMask(systemVersion))
        set(value) {
            settings.edit { putBoolean(KEY_NEW_MASK, value) }
        }

    /** GitHub 访问令牌：明文保存于应用私有存储，仅附加于官方域名请求 */
    var githubToken: String?
        get() = settings.getString(KEY_GITHUB_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }
        set(value) {
            settings.edit { putString(KEY_GITHUB_TOKEN, value?.trim()?.takeIf { it.isNotEmpty() }) }
        }

    /** 镜像开关默认关闭，开启后替换对应请求的基址 */
    var mirrorEnabled: Boolean
        get() = settings.getBoolean(KEY_MIRROR_ENABLED, false)
        set(value) {
            settings.edit { putBoolean(KEY_MIRROR_ENABLED, value) }
        }

    var mirrorPreset: String
        get() = settings.getString(KEY_MIRROR_PRESET, null) ?: MirrorPresets.default.id
        set(value) {
            require(MirrorPresets.all.any { it.id == value })
            settings.edit { putString(KEY_MIRROR_PRESET, value) }
        }

    var mirrorCustomApi: String?
        get() = settings.getString(KEY_MIRROR_CUSTOM_API, null)
        set(value) {
            settings.edit { putString(KEY_MIRROR_CUSTOM_API, value?.trim()?.takeIf { it.isNotEmpty() }) }
        }

    var mirrorCustomRaw: String?
        get() = settings.getString(KEY_MIRROR_CUSTOM_RAW, null)
        set(value) {
            settings.edit { putString(KEY_MIRROR_CUSTOM_RAW, value?.trim()?.takeIf { it.isNotEmpty() }) }
        }

    var cachedAnnouncement: String?
        get() = content.getString(KEY_ANNOUNCEMENT, null)
        set(value) {
            content.edit { putString(KEY_ANNOUNCEMENT, value) }
        }

    var latestChangelogTime: String?
        get() = content.getString(KEY_UPDATES_LATEST_TIME, null)
        set(value) {
            content.edit { putString(KEY_UPDATES_LATEST_TIME, value) }
        }

    var resourcesHaveUpdate: Boolean
        get() = content.getBoolean(KEY_RESOURCES_HAVE_UPDATE, false)
        set(value) {
            content.edit { putBoolean(KEY_RESOURCES_HAVE_UPDATE, value) }
        }

    /** 组装当前生效的 GitHub 端点配置，未启用镜像时始终直连官方地址 */
    fun githubEndpoint(): GitHubEndpoint {
        val token = githubToken
        if (!mirrorEnabled) return GitHubEndpoint(token)
        val preset = MirrorPresets.find(mirrorPreset)
        return endpointForPreset(preset, token)
    }

    /** 计算指定镜像预设对应的端点，供镜像配置与测速共用 */
    fun endpointForPreset(preset: MirrorPreset, token: String? = null): GitHubEndpoint {
        val isCustom = preset.id == MirrorPresets.custom.id
        val apiBase = if (isCustom) {
            mirrorCustomApi?.let(GitHubEndpoint::normalize) ?: GitHubEndpoint.API_DEFAULT
        } else {
            preset.apiBase ?: GitHubEndpoint.API_DEFAULT
        }
        val rawBase = if (isCustom) {
            mirrorCustomRaw?.let(GitHubEndpoint::normalize) ?: GitHubEndpoint.RAW_DEFAULT
        } else {
            preset.rawBase ?: GitHubEndpoint.RAW_DEFAULT
        }
        val siteBase = preset.siteBase ?: GitHubEndpoint.SITE_DEFAULT
        return GitHubEndpoint(token, apiBase, rawBase, siteBase)
    }

    private companion object {
        const val PREFS_SETTINGS = "settings"
        const val PREFS_CONTENT = "content"

        const val KEY_CUSTOM_DIRECTORY = "custom_directory"
        const val KEY_CUSTOM_ENABLED = "custom_enabled"
        const val KEY_DISABLE_ALL = "disable_all_dynamic"
        const val KEY_DISABLED_PACKAGES = "disabled_packages"
        const val KEY_GITHUB_TOKEN = "github_token"
        const val KEY_MIRROR_CUSTOM_API = "mirror_custom_api"
        const val KEY_MIRROR_CUSTOM_RAW = "mirror_custom_raw"
        const val KEY_MIRROR_ENABLED = "mirror_enabled"
        const val KEY_MIRROR_PRESET = "mirror_preset"
        const val KEY_THEME = "theme_id"
        const val KEY_NEW_MASK = "use_new_mask"
        const val KEY_OUTPUT_DIRECTORY = "output_directory"

        const val KEY_ANNOUNCEMENT = "announcement"
        const val KEY_UPDATES_LATEST_TIME = "updates_latest_time"
        const val KEY_RESOURCES_HAVE_UPDATE = "resources_have_update"
    }
}
