package me.purainity.miuiperfecticons

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.purainity.miuiperfecticons.config.AppSettings
import me.purainity.miuiperfecticons.databinding.ActivityFeatureBinding
import me.purainity.miuiperfecticons.engine.GitHubRepository
import me.purainity.miuiperfecticons.engine.OriginalChangelog
import me.purainity.miuiperfecticons.engine.OriginalChangelogRepository
import me.purainity.miuiperfecticons.tasks.TaskKind
import me.purainity.miuiperfecticons.tasks.TaskRuntime
import me.purainity.miuiperfecticons.tasks.TaskService
import me.purainity.miuiperfecticons.ui.PageBuilder
import me.purainity.miuiperfecticons.ui.applySystemBarInsets
import me.purainity.miuiperfecticons.ui.openExternalUrl
import me.purainity.miuiperfecticons.ui.showConfirmDialog
import me.purainity.miuiperfecticons.ui.showTaskLogDialog
import java.text.SimpleDateFormat
import java.util.Locale

/** 更新日志及检查更新页：展示本地图标库状态、检查远端更新与原版更新日志列表 */
class UpdatesActivity : AppCompatActivity() {
    private lateinit var binding: ActivityFeatureBinding
    private lateinit var settings: AppSettings
    private lateinit var page: PageBuilder

    private lateinit var resourceSummary: TextView
    private lateinit var downloadButton: MaterialButton
    private lateinit var checkButton: MaterialButton
    private lateinit var updateStatus: TextView
    private lateinit var updateButton: MaterialButton
    private lateinit var listPlaceholder: TextView
    private lateinit var logList: RecyclerView
    private lateinit var logAdapter: UpdateLogAdapter

    private var loadingLogs = false
    private var hasValidCache = false
    private var taskWasRunning = false
    private var pendingSync = false

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (pendingSync) {
            pendingSync = false
            startSyncTask()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityFeatureBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setTitle(R.string.update_title)
        binding.toolbar.setNavigationOnClickListener { finish() }

        settings = AppSettings(this)
        page = PageBuilder(this, binding.content)
        pendingSync = savedInstanceState?.getBoolean(KEY_PENDING_SYNC) ?: false

        setupSwipeRefresh()
        buildHeader()
        attachLogList()
        observeSyncCompletion()
        refreshResourceSummary()
        loadCachedLogs()
        refreshLogs()
    }

    override fun onResume() {
        super.onResume()
        refreshResourceSummary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_PENDING_SYNC, pendingSync)
        super.onSaveInstanceState(outState)
    }

    private fun setupSwipeRefresh() {
        binding.swipe.isEnabled = true
        binding.swipe.setColorSchemeColors(MaterialColors.getColor(binding.swipe, androidx.appcompat.R.attr.colorPrimary))
        binding.swipe.setProgressBackgroundColorSchemeColor(
            MaterialColors.getColor(binding.swipe, com.google.android.material.R.attr.colorSurfaceContainerHigh),
        )
        binding.swipe.setOnRefreshListener { refreshLogs() }
    }

    private fun buildHeader() {
        val resources = page.group(getString(R.string.updates_group_status))
        resourceSummary = page.paragraph(resources, getString(R.string.updates_status_loading))
        downloadButton = page.filledButton(resources, getString(R.string.updates_download)) {
            showConfirmDialog(getString(R.string.updates_download_confirm)) { requestSync() }
        }.apply { visibility = View.GONE }

        checkButton = page.filledButton(resources, getString(R.string.updates_check)) { checkForUpdates() }
        updateStatus = page.paragraph(resources, "").apply { visibility = View.GONE }
        updateButton = page.filledButton(resources, getString(R.string.updates_update_resources)) { requestSync() }
            .apply { visibility = View.GONE }

        val notifications = page.group(getString(R.string.updates_group_notifications))
        page.action(
            notifications,
            R.drawable.ic_wechat,
            getString(R.string.updates_subscribe),
            getString(R.string.updates_subscribe_sub),
            external = true,
        ) {
            openExternalUrl("https://iconsx.pedroz.eu.org/push.html", binding.root)
        }

        page.heading(getString(R.string.updates_heading)) { heading ->
            ViewCompat.addAccessibilityAction(heading, getString(R.string.refresh_updates)) { _, _ ->
                refreshLogs()
                true
            }
        }
        listPlaceholder = page.paragraph(binding.content, getString(R.string.updates_list_loading))
    }

    /** 将顶部状态与操作区作为 RecyclerView 表头，使长日志可按页复用视图 */
    private fun attachLogList() {
        binding.featureScroll.removeView(binding.content)
        binding.featureScroll.visibility = View.GONE
        binding.content.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        binding.content.setPadding(page.dp(16), page.dp(8), page.dp(16), page.dp(8))

        val list = layoutInflater.inflate(R.layout.view_update_list, binding.refreshContent, false) as RecyclerView
        val manager = LinearLayoutManager(this)
        val adapter = UpdateLogAdapter(binding.content, { url -> openExternalUrl(url, binding.root) })
        list.layoutManager = manager
        list.itemAnimator = null
        list.adapter = adapter
        list.addOnScrollListener(UpdateLogPagingListener(manager, adapter))
        binding.refreshContent.addView(list)
        binding.swipe.setOnChildScrollUpCallback { _, _ -> list.canScrollVertically(-1) }
        logList = list
        logAdapter = adapter
    }

    private fun observeSyncCompletion() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TaskRuntime.state.collect { state ->
                    if (state.running) {
                        taskWasRunning = true
                    } else if (taskWasRunning) {
                        taskWasRunning = false
                        if (state.kind == TaskKind.SYNC && state.stage == getString(R.string.task_stage_completed)) {
                            updateButton.visibility = View.GONE
                            updateStatus.visibility = View.GONE
                        }
                        refreshResourceSummary()
                    }
                }
            }
        }
    }

    private fun refreshResourceSummary() {
        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) {
                val repo = GitHubRepository(filesDir, endpoint = settings.githubEndpoint())
                Triple(repo.iconCount(), repo.cachedCommit(), repo.cachedDate())
            }
            val (iconCount, commit, dateMillis) = info
            val countText = iconCount?.toString() ?: getString(R.string.updates_summary_none)
            val shaText = commit?.take(7) ?: getString(R.string.updates_summary_none)
            val dateText = dateMillis.takeIf { it > 0L }
                ?.let { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(it) }
                ?: getString(R.string.updates_summary_none)
            resourceSummary.text = getString(R.string.updates_summary, countText, shaText, dateText)
            downloadButton.visibility = if (iconCount == null) View.VISIBLE else View.GONE
        }
    }

    private fun checkForUpdates() {
        checkButton.isEnabled = false
        updateButton.visibility = View.GONE
        updateStatus.visibility = View.VISIBLE
        updateStatus.text = getString(R.string.updates_check_running)
        lifecycleScope.launch {
            try {
                val (latest, old) = withContext(Dispatchers.IO) {
                    val repo = GitHubRepository(filesDir, endpoint = settings.githubEndpoint())
                    repo.latestCommit() to repo.cachedCommit()
                }
                val hasUpdate = old != latest
                settings.resourcesHaveUpdate = hasUpdate
                updateStatus.text = getString(
                    R.string.updates_check_result,
                    getString(if (hasUpdate) R.string.updates_has_new else R.string.updates_already_latest),
                    old ?: getString(R.string.updates_version_none),
                    latest,
                )
                updateButton.visibility = if (old != null && hasUpdate) View.VISIBLE else View.GONE
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateStatus.text = error.message ?: getString(R.string.updates_check_failed)
            } finally {
                checkButton.isEnabled = true
            }
        }
    }

    private fun loadCachedLogs() {
        lifecycleScope.launch {
            val cached = withContext(Dispatchers.IO) { OriginalChangelogRepository(filesDir).cached() } ?: return@launch
            settings.latestChangelogTime = cached.first().date
            hasValidCache = true
            renderLogs(cached)
        }
    }

    private fun refreshLogs() {
        if (loadingLogs) return
        loadingLogs = true
        binding.swipe.isRefreshing = true
        lifecycleScope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { OriginalChangelogRepository(filesDir).refresh() }
                settings.latestChangelogTime = entries.first().date
                hasValidCache = true
                renderLogs(entries)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!hasValidCache) listPlaceholder.text = getString(R.string.updates_list_failed)
                Snackbar.make(binding.root, error.message ?: getString(R.string.updates_refresh_failed), Snackbar.LENGTH_LONG).show()
            } finally {
                loadingLogs = false
                binding.swipe.isRefreshing = false
            }
        }
    }

    private fun renderLogs(entries: List<OriginalChangelog.Entry>) {
        listPlaceholder.visibility = View.GONE
        logAdapter.replace(entries)
        logList.post {
            val manager = logList.layoutManager as? LinearLayoutManager ?: return@post
            if (manager.findLastVisibleItemPosition() >= logAdapter.itemCount - 3) logAdapter.loadNextPage()
        }
    }

    private fun requestSync() {
        if (TaskRuntime.current().running) {
            showTaskLogDialog()
            return
        }
        if (TaskRuntime.isCacheClearing()) {
            Snackbar.make(binding.root, R.string.clear_cache_in_progress, Snackbar.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSync = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startSyncTask()
        }
    }

    private fun startSyncTask() {
        TaskService.start(this, TaskKind.SYNC)
        showTaskLogDialog()
    }

    private companion object {
        const val KEY_PENDING_SYNC = "pending_sync"
    }
}
