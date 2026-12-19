package me.purainity.miuiperfecticons

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.purainity.miuiperfecticons.config.AppSettings
import me.purainity.miuiperfecticons.databinding.ActivityFeatureBinding
import me.purainity.miuiperfecticons.databinding.ItemSwitchSettingBinding
import me.purainity.miuiperfecticons.engine.DocumentStorage
import me.purainity.miuiperfecticons.tasks.TaskKind
import me.purainity.miuiperfecticons.tasks.TaskRuntime
import me.purainity.miuiperfecticons.tasks.TaskService
import me.purainity.miuiperfecticons.ui.PageBuilder
import me.purainity.miuiperfecticons.ui.applySystemBarInsets
import me.purainity.miuiperfecticons.ui.openExternalUrl
import me.purainity.miuiperfecticons.ui.showConfirmDialog
import me.purainity.miuiperfecticons.ui.showTaskLogDialog

/** 图标自定义页：管理 SAF 自定义图标目录、导入三类自定义内容以及同步下载历史图标存档 */
class CustomIconsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityFeatureBinding
    private lateinit var settings: AppSettings
    private lateinit var page: PageBuilder

    private var importTarget = CATEGORY_STATIC
    private var pendingArchive = false

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (pendingArchive) {
            pendingArchive = false
            startArchiveTask()
        }
    }

    private val customDirectoryPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) {
            renderPage()
            return@registerForActivityResult
        }
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { DocumentStorage(this@CustomIconsActivity).ensureCustomFolders(uri) }
                    val previous = settings.customDirectory
                    settings.customDirectory = uri
                    settings.customEnabled = true
                    if (previous != null && previous != uri && previous != settings.outputDirectory) releaseTree(previous)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    showMessage(error.message ?: getString(R.string.custom_directory_unusable))
                }
                renderPage()
            }
        } catch (_: SecurityException) {
            showMessage(getString(R.string.custom_directory_write_failed))
            renderPage()
        }
    }

    private val importFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val category = importTarget
        importTarget = CATEGORY_STATIC
        if (uris.isNotEmpty()) confirmImport(category, uris, sourceIsTree = false)
    }

    private val importDirectory = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val category = importTarget
        importTarget = CATEGORY_STATIC
        if (uri != null) confirmImport(category, listOf(uri), sourceIsTree = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityFeatureBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setTitle(R.string.custom_icons)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.swipe.isEnabled = false

        settings = AppSettings(this)
        page = PageBuilder(this, binding.content)
        importTarget = savedInstanceState?.getString(KEY_IMPORT_TARGET) ?: CATEGORY_STATIC
        pendingArchive = savedInstanceState?.getBoolean(KEY_PENDING_ARCHIVE) ?: false

        renderPage()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_IMPORT_TARGET, importTarget)
        outState.putBoolean(KEY_PENDING_ARCHIVE, pendingArchive)
        super.onSaveInstanceState(outState)
    }

    private fun renderPage() {
        page.clear()
        val control = page.group(getString(R.string.custom_group_title))
        lateinit var switchRow: ItemSwitchSettingBinding
        switchRow = page.switchRow(
            control,
            R.drawable.ic_check_box,
            getString(R.string.custom_icons_toggle),
            getString(R.string.custom_icons_summary),
            settings.customEnabled,
        ) { checked ->
            if (checked) {
                enableCustomIcons(switchRow)
            } else {
                settings.customEnabled = false
                renderPage()
            }
        }
        if (!settings.customEnabled) return

        val folder = page.group(getString(R.string.custom_group_directory))
        page.paragraph(folder, getString(R.string.custom_rule_static_title), title = true)
        page.paragraph(folder, getString(R.string.custom_rule_static_body))
        page.paragraph(folder, getString(R.string.custom_rule_dynamic_title), title = true)
        page.paragraph(folder, getString(R.string.custom_rule_dynamic_body))
        page.paragraph(folder, getString(R.string.custom_rule_addon_title), title = true)
        page.paragraph(folder, getString(R.string.custom_rule_addon_body))
        val displayPath = settings.customDirectory?.let { uri ->
            runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: uri.lastPathSegment
        } ?: getString(R.string.custom_directory_none)
        page.action(folder, R.drawable.ic_folder, getString(R.string.custom_directory_row), displayPath) {
            chooseCustomDirectory()
        }

        val imports = page.group(getString(R.string.custom_group_import))
        page.action(imports, R.drawable.ic_add_photo_alternate, getString(R.string.import_static_files), getString(R.string.import_static_files_sub)) {
            importTarget = CATEGORY_STATIC
            importFiles.launch(arrayOf("image/png"))
        }
        page.action(imports, R.drawable.ic_create_new_folder, getString(R.string.import_static_directory), getString(R.string.import_static_directory_sub)) {
            importTarget = CATEGORY_STATIC
            importDirectory.launch(null)
        }
        page.action(imports, R.drawable.ic_animation, getString(R.string.import_dynamic_directory), getString(R.string.import_dynamic_directory_sub)) {
            importTarget = CATEGORY_DYNAMIC
            importDirectory.launch(null)
        }
        page.action(imports, R.drawable.ic_archive, getString(R.string.import_addon_files)) {
            importTarget = CATEGORY_ADDON
            importFiles.launch(arrayOf("*/*"))
        }

        val archive = page.group(getString(R.string.custom_group_archive))
        page.action(archive, R.drawable.ic_download, getString(R.string.archive_download), getString(R.string.archive_download_sub)) {
            requestArchiveDownload()
        }
        page.action(archive, R.drawable.ic_inventory_2, getString(R.string.archive_view), external = true) {
            openExternalUrl("https://github.com/pzcn/Perfect-Icons-Completion-Project/tree/main/addition/Icons_Archiving", binding.root)
        }
    }

    /** 重新开启时优先复用已保存且仍具持久读写权限的目录 */
    private fun enableCustomIcons(switchRow: ItemSwitchSettingBinding) {
        val previous = settings.customDirectory
        if (previous == null || !DocumentStorage(this).hasReadWriteAccess(previous)) {
            chooseCustomDirectory()
            return
        }
        switchRow.root.isEnabled = false
        switchRow.toggle.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { DocumentStorage(this@CustomIconsActivity).ensureCustomFolders(previous) }
                settings.customEnabled = true
                renderPage()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                renderPage()
                showMessage(error.message ?: getString(R.string.custom_directory_previous_unusable))
                chooseCustomDirectory()
            }
        }
    }

    private fun chooseCustomDirectory() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_custom_directory_title)
            .setMessage(R.string.choose_custom_directory_message)
            .setNegativeButton(R.string.btn_cancel) { _, _ -> renderPage() }
            .setOnCancelListener { renderPage() }
            .setPositiveButton(R.string.choose_custom_directory_action) { _, _ ->
                try {
                    customDirectoryPicker.launch(recommendedCustomUri())
                } catch (_: ActivityNotFoundException) {
                    showMessage(getString(R.string.directory_picker_unavailable))
                    renderPage()
                }
            }
            .show()
    }

    private fun confirmImport(category: String, sources: List<Uri>, sourceIsTree: Boolean) {
        showConfirmDialog(getString(R.string.import_confirm, category)) {
            val destination = settings.customDirectory
            if (destination == null) {
                showMessage(getString(R.string.custom_directory_required))
                return@showConfirmDialog
            }
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        DocumentStorage(this@CustomIconsActivity).importDocuments(destination, category, sources, sourceIsTree)
                    }
                    showMessage(getString(R.string.import_done))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    showMessage(error.message ?: getString(R.string.import_failed))
                }
            }
        }
    }

    private fun requestArchiveDownload() {
        if (TaskRuntime.current().running) {
            showTaskLogDialog()
            return
        }
        if (TaskRuntime.isCacheClearing()) {
            showMessage(getString(R.string.clear_cache_in_progress))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingArchive = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startArchiveTask()
        }
    }

    private fun startArchiveTask() {
        TaskService.start(this, TaskKind.ARCHIVE)
        showTaskLogDialog()
    }

    private fun releaseTree(uri: Uri) {
        if (TaskRuntime.current().running) return
        val grant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return
        val flags = (if (grant.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if (grant.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        runCatching { contentResolver.releasePersistableUriPermission(uri, flags) }
    }

    private fun recommendedCustomUri(): Uri = DocumentsContract.buildDocumentUri(
        "com.android.externalstorage.documents",
        "primary:${Environment.DIRECTORY_DOCUMENTS}/MIUI完美图标自定义",
    )

    private fun showMessage(text: String) {
        Snackbar.make(binding.root, text, Snackbar.LENGTH_LONG).show()
    }

    private companion object {
        const val CATEGORY_STATIC = "静态图标"
        const val CATEGORY_DYNAMIC = "动态图标"
        const val CATEGORY_ADDON = "高级附加"
        const val KEY_IMPORT_TARGET = "import_target"
        const val KEY_PENDING_ARCHIVE = "pending_archive"
    }
}
