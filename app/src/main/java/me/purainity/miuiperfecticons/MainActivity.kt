package me.purainity.miuiperfecticons

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.view.View
import android.widget.LinearLayout
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.purainity.miuiperfecticons.config.AppSettings
import me.purainity.miuiperfecticons.databinding.ActivityMainBinding
import me.purainity.miuiperfecticons.databinding.ItemNavigationBinding
import me.purainity.miuiperfecticons.engine.AnnouncementClient
import me.purainity.miuiperfecticons.engine.GitHubRepository
import me.purainity.miuiperfecticons.engine.OriginalChangelog
import me.purainity.miuiperfecticons.tasks.TaskKind
import me.purainity.miuiperfecticons.tasks.TaskRuntime
import me.purainity.miuiperfecticons.tasks.TaskService
import me.purainity.miuiperfecticons.ui.applySystemBarInsets
import me.purainity.miuiperfecticons.ui.exposeSelectionState
import me.purainity.miuiperfecticons.ui.openExternalUrl
import me.purainity.miuiperfecticons.ui.showTaskLogDialog

/** 应用首页：公告、更新入口、配置卡、生成按钮与文档外链 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: AppSettings
    private lateinit var updateRow: ItemNavigationBinding
    private lateinit var themeRow: ItemNavigationBinding
    private lateinit var customRow: ItemNavigationBinding
    private lateinit var dynamicRow: ItemNavigationBinding
    private lateinit var outputRow: ItemNavigationBinding
    private lateinit var networkRow: ItemNavigationBinding
    private lateinit var cacheRow: ItemNavigationBinding

    private var pendingTask: TaskKind? = null

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingTask?.let(::startTask)
        pendingTask = null
    }

    private val outputDirectoryPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            val previous = settings.outputDirectory
            settings.outputDirectory = uri
            if (previous != uri) releaseOutputPermission(previous)
            updateOutputDirectory()
        } catch (_: SecurityException) {
            showMessage(R.string.output_directory_permission_failed)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        settings = AppSettings(this)
        pendingTask = TaskKind.fromName(savedInstanceState?.getString(KEY_PENDING_TASK))

        setupRows()
        setupMaskSetting()
        addDocumentationRows()

        binding.generateMtz.setOnClickListener { confirmGeneration(TaskKind.MTZ) }
        binding.generateModule.setOnClickListener { confirmGeneration(TaskKind.MODULE) }
        binding.viewTask.setOnClickListener { showTaskLogDialog() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TaskRuntime.state.collect { state ->
                    binding.viewTask.visibility = if (state.running) View.VISIBLE else View.GONE
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSummaries()
        refreshCacheSize()
        refreshAnnouncement()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_PENDING_TASK, pendingTask?.name)
        super.onSaveInstanceState(outState)
    }

    private fun setupRows() {
        updateRow = addRow(binding.updateRows, R.drawable.ic_history, R.string.update_title, getString(R.string.update_subtitle)) {
            startActivity(Intent(this, UpdatesActivity::class.java))
        }
        themeRow = addRow(binding.configurationRows, R.drawable.ic_palette, R.string.choose_theme) {
            startActivity(Intent(this, ThemeSelectionActivity::class.java))
        }
        customRow = addRow(binding.configurationRows, R.drawable.ic_tune, R.string.custom_icons) {
            startActivity(Intent(this, CustomIconsActivity::class.java))
        }
        dynamicRow = addRow(binding.configurationRows, R.drawable.ic_animation, R.string.disable_dynamic_icons) {
            startActivity(Intent(this, DisableDynamicActivity::class.java))
        }
        outputRow = addRow(binding.configurationRows, R.drawable.ic_folder, R.string.output_directory) {
            chooseOutputDirectory()
        }
        networkRow = addRow(binding.configurationRows, R.drawable.ic_language, R.string.network_title) {
            startActivity(Intent(this, NetworkSettingsActivity::class.java))
        }
    }

    private fun setupMaskSetting() {
        binding.maskSwitch.isChecked = settings.useNewMask
        binding.maskSetting.exposeSelectionState(binding.maskSwitch)
        binding.maskSetting.setOnClickListener { binding.maskSwitch.isChecked = !binding.maskSwitch.isChecked }
        binding.maskSwitch.setOnCheckedChangeListener { _, checked -> settings.useNewMask = checked }
        binding.maskSystemUnknown.visibility = if (settings.systemVersion == null) View.VISIBLE else View.GONE
        binding.maskSetting.contentDescription = listOfNotNull(
            getString(R.string.new_mask),
            getString(R.string.new_mask_description),
            getString(R.string.new_mask_system_unknown).takeIf { settings.systemVersion == null },
        ).joinToString("，")
    }

    private fun refreshSummaries() {
        themeRow.subtitle.text = settings.theme.displayName
        themeRow.subtitle.visibility = View.VISIBLE
        updateOutputDirectory()

        customRow.subtitle.text = getString(if (settings.customEnabled) R.string.state_enabled else R.string.state_disabled)
        customRow.subtitle.visibility = View.VISIBLE

        dynamicRow.subtitle.text = when {
            settings.disableAllDynamic -> getString(R.string.dynamic_disabled_all)
            settings.disabledPackages.isEmpty() -> getString(R.string.state_disabled)
            else -> getString(R.string.dynamic_selected_apps, settings.disabledPackages.size)
        }
        dynamicRow.subtitle.visibility = View.VISIBLE

        networkRow.subtitle.text = when {
            settings.mirrorEnabled && settings.githubToken != null -> getString(R.string.network_summary_both)
            settings.mirrorEnabled -> getString(R.string.network_summary_mirror)
            settings.githubToken != null -> getString(R.string.network_summary_token)
            else -> getString(R.string.network_summary_none)
        }
        networkRow.subtitle.visibility = View.VISIBLE

        val latest = settings.latestChangelogTime?.let { OriginalChangelog.latestDate(it) }
        updateRow.subtitle.text = if (latest == null) {
            getString(R.string.update_check_hint)
        } else {
            getString(R.string.update_latest, latest) +
                if (settings.resourcesHaveUpdate) getString(R.string.update_has_update_suffix) else ""
        }
    }

    /** 独立协程统计缓存体积，避免被网络请求阻塞 */
    private fun refreshCacheSize() {
        lifecycleScope.launch {
            val size = withContext(Dispatchers.IO) { GitHubRepository.cacheSize(filesDir) }
            cacheRow.subtitle.text = getString(R.string.cache_size_current, Formatter.formatFileSize(this@MainActivity, size))
            cacheRow.subtitle.visibility = View.VISIBLE
        }
    }

    private fun refreshAnnouncement() {
        fun render(value: String?) {
            binding.announcementGroup.visibility = if (value.isNullOrBlank()) View.GONE else View.VISIBLE
            binding.announcement.text = value.orEmpty()
        }
        render(settings.cachedAnnouncement)
        lifecycleScope.launch {
            val latest = withContext(Dispatchers.IO) { AnnouncementClient.fetch() }
            if (latest != null) {
                settings.cachedAnnouncement = latest
                render(latest)
            }
        }
    }

    private fun clearCache() {
        if (TaskRuntime.current().running || TaskRuntime.isCacheClearing()) {
            showMessage(R.string.clear_cache_blocked_by_task)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_cache_title)
            .setMessage(R.string.clear_cache_message)
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.clear_cache_action) { _, _ ->
                if (!TaskRuntime.beginCacheClear()) {
                    showMessage(R.string.clear_cache_blocked_by_task)
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    val success = withContext(Dispatchers.IO) {
                        try {
                            GitHubRepository.clear(filesDir)
                        } finally {
                            TaskRuntime.endCacheClear()
                        }
                    }
                    showMessage(if (success) R.string.clear_cache_done else R.string.clear_cache_failed)
                    refreshCacheSize()
                }
            }
            .show()
    }

    private fun confirmGeneration(kind: TaskKind) {
        if (TaskRuntime.isCacheClearing()) {
            Snackbar.make(binding.root, R.string.clear_cache_in_progress, Snackbar.LENGTH_SHORT).show()
            return
        }
        if (TaskRuntime.current().running) {
            showTaskLogDialog()
            return
        }
        val titleRes = if (kind == TaskKind.MTZ) R.string.generate_mtz else R.string.generate_module_title
        val bodyRes = if (kind == TaskKind.MTZ) R.string.confirm_mtz_message else R.string.confirm_module_message
        MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setMessage("${getString(bodyRes)}\n\n${getString(R.string.confirm_generation_note)}")
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_continue) { _, _ -> requestTask(kind) }
            .show()
    }

    private fun requestTask(kind: TaskKind) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingTask = kind
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startTask(kind)
        }
    }

    private fun startTask(kind: TaskKind) {
        if (!TaskRuntime.current().running) TaskService.start(this, kind)
        showTaskLogDialog()
    }

    private fun chooseOutputDirectory() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.output_directory)
            .setItems(arrayOf(getString(R.string.choose_output_directory), getString(R.string.restore_default_directory))) { _, which ->
                when (which) {
                    0 -> try {
                        outputDirectoryPicker.launch(settings.outputDirectory)
                    } catch (_: ActivityNotFoundException) {
                        showMessage(R.string.directory_picker_unavailable)
                    }
                    1 -> {
                        val previous = settings.outputDirectory
                        settings.outputDirectory = null
                        releaseOutputPermission(previous)
                        updateOutputDirectory()
                    }
                }
            }
            .show()
    }

    private fun releaseOutputPermission(uri: Uri?) {
        if (uri == null || uri == settings.customDirectory || TaskRuntime.current().running) return
        val grant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return
        val flags = (if (grant.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        runCatching { contentResolver.releasePersistableUriPermission(uri, flags) }
    }

    private fun updateOutputDirectory() {
        val uri = settings.outputDirectory
        val text = when {
            uri == null -> getString(R.string.output_directory_default)
            contentResolver.persistedUriPermissions.none { it.uri == uri && it.isWritePermission } ->
                getString(R.string.output_directory_invalid)
            else -> getString(R.string.output_directory_value, treeDisplayName(uri))
        }
        outputRow.subtitle.text = text
        outputRow.subtitle.visibility = View.VISIBLE
    }

    private fun treeDisplayName(uri: Uri): String = try {
        DocumentsContract.getTreeDocumentId(uri)
    } catch (_: IllegalArgumentException) {
        uri.lastPathSegment ?: uri.authority.orEmpty()
    }

    /** 文档卡 12 条外链，末尾附加清理缓存与关于 */
    private fun addDocumentationRows() {
        val links = listOf(
            Triple(R.string.doc_preview, R.drawable.ic_preview, "https://icons-demo.pedroz.eu.org/"),
            Triple(R.string.doc_intro, R.drawable.ic_docs, "https://www.yuque.com/pedeoz/icons/crit9tn6d1334zt0"),
            Triple(R.string.doc_miui_guide, R.drawable.ic_docs, "https://www.yuque.com/pedeoz/icons/er8ige3ldvc7wn1n"),
            Triple(R.string.doc_custom_guide, R.drawable.ic_docs, "https://www.yuque.com/pedeoz/icons/bg668dqpli7brqgi"),
            Triple(R.string.doc_adaptation, R.drawable.ic_docs, "https://www.yuque.com/pedeoz/icons/ao7yvw37irgdghr6"),
            Triple(R.string.doc_release, R.drawable.ic_docs, "https://www.yuque.com/pedeoz/icons/xpqqtku1lkacpal4"),
            Triple(R.string.doc_icons_github, R.drawable.ic_github, "https://github.com/pzcn/Perfect-Icons-Completion-Project"),
            Triple(R.string.doc_app_github, R.drawable.ic_github, "https://github.com/pzcn/MIUI-Icons-APP"),
            Triple(R.string.doc_telegram_channel, R.drawable.ic_telegram, "https://t.me/miuiicons"),
            Triple(R.string.doc_telegram_group, R.drawable.ic_telegram, "https://t.me/miui_icons_dev"),
            Triple(R.string.doc_qq, R.drawable.ic_qq, "https://qm.qq.com/cgi-bin/qm/qr?k=_92-RGlaiz3Xm-9i8O3USqTSg29EYg44"),
            Triple(R.string.doc_privacy, R.drawable.ic_privacy, "https://iconsx.pedroz.eu.org/privacy.html"),
        )
        links.forEach { (title, icon, url) ->
            addRow(binding.documentationRows, icon, title, external = true) {
                openExternalUrl(url, binding.root, R.string.open_link_failed)
            }
        }
        cacheRow = addRow(binding.documentationRows, R.drawable.ic_delete_sweep, R.string.clear_cache) { clearCache() }
        addRow(binding.documentationRows, R.drawable.ic_info, R.string.about) {
            startActivity(Intent(this, AboutActivity::class.java))
        }
    }

    private fun addRow(
        parent: LinearLayout,
        @DrawableRes icon: Int,
        @StringRes title: Int,
        subtitle: String? = null,
        external: Boolean = false,
        onClick: () -> Unit,
    ): ItemNavigationBinding {
        val row = ItemNavigationBinding.inflate(layoutInflater, parent, true)
        row.icon.setImageResource(icon)
        row.title.setText(title)
        row.subtitle.text = subtitle
        row.subtitle.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
        row.trailingIcon.setImageResource(if (external) R.drawable.ic_external else R.drawable.ic_chevron)
        row.root.isFocusable = true
        row.root.setOnClickListener { onClick() }
        return row
    }

    private fun showMessage(@StringRes message: Int) {
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }

    private companion object {
        const val KEY_PENDING_TASK = "pending_task"
    }
}
