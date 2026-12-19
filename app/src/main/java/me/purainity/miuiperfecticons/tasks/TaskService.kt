package me.purainity.miuiperfecticons.tasks

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.purainity.miuiperfecticons.MainActivity
import me.purainity.miuiperfecticons.R
import me.purainity.miuiperfecticons.config.AppSettings
import me.purainity.miuiperfecticons.engine.ArchivePacker
import me.purainity.miuiperfecticons.engine.AssemblyOptions
import me.purainity.miuiperfecticons.engine.DocumentStorage
import me.purainity.miuiperfecticons.engine.GitHubRepository
import me.purainity.miuiperfecticons.engine.MaskMissingException
import me.purainity.miuiperfecticons.engine.PackageAssembler
import me.purainity.miuiperfecticons.engine.PackageFormat
import me.purainity.miuiperfecticons.engine.RateLimitException
import me.purainity.miuiperfecticons.engine.RepositoryRules
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** 承载图标资源同步、历史图标存档与产物装配的 dataSync 前台服务 */
class TaskService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    @Volatile
    private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.task_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            TaskRuntime.cancelled.set(true)
            TaskRuntime.status(getString(R.string.task_log_cancelling))
            return START_NOT_STICKY
        }

        val kind = TaskKind.fromName(intent?.getStringExtra(EXTRA_KIND))
        if (kind == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val preparing = getString(R.string.task_stage_preparing)
        if (!TaskRuntime.begin(kind, preparing)) {
            // 若经 startForegroundService 拉起但未获准运行，确保前台契约满足后再退出
            if (!TaskRuntime.current().running) {
                startForeground(NOTIFICATION_ID, progressNotification(preparing, 0L, 0L), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, progressNotification(preparing, 0L, 0L), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val useCache = intent?.getBooleanExtra(EXTRA_USE_CACHE, false) ?: false

        serviceScope.launch {
            val outcome = withContext(Dispatchers.IO) { executeTask(kind, useCache) }
            if (!destroyed) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                if (!outcome.cancelled) {
                    runCatching { notifications.notify(NOTIFICATION_ID, finishedNotification(kind, outcome.saved, outcome.error)) }
                }
                stopSelf()
            }
            TaskRuntime.update {
                it.copy(
                    running = false,
                    stage = when {
                        outcome.cancelled -> getString(R.string.task_stage_cancelled)
                        outcome.error == null -> getString(R.string.task_stage_completed)
                        else -> getString(R.string.task_stage_failed)
                    },
                    resultUri = outcome.saved?.uri,
                    resultMime = outcome.saved?.mime ?: "application/octet-stream",
                    resultLabel = outcome.saved?.label,
                    error = outcome.error,
                    canUseCache = outcome.canUseCache,
                )
            }
        }
        return START_NOT_STICKY
    }

    private data class Outcome(
        val saved: DocumentStorage.SavedFile? = null,
        val error: String? = null,
        val cancelled: Boolean = false,
        val canUseCache: Boolean = false,
    )

    private fun executeTask(kind: TaskKind, useCache: Boolean): Outcome {
        val settings = AppSettings(this)
        return try {
            Outcome(saved = runTask(settings, kind, useCache))
        } catch (_: InterruptedException) {
            TaskRuntime.status(getString(R.string.task_log_cancelled))
            Outcome(cancelled = true)
        } catch (error: Exception) {
            val message = if (error is MaskMissingException) {
                getString(R.string.task_error_mask_missing)
            } else {
                error.message ?: getString(R.string.task_failed_generic)
            }
            TaskRuntime.status(message)
            var canUseCache = false
            if (error is RateLimitException && kind != TaskKind.SYNC) {
                try {
                    val repo = GitHubRepository(filesDir, TaskRuntime::ensureActive, endpoint = settings.githubEndpoint())
                    canUseCache = if (kind == TaskKind.ARCHIVE) {
                        repo.cachedArchiveEntries() != null
                    } else {
                        repo.hasCompleteSnapshot(settings.theme.id)
                    }
                } catch (_: InterruptedException) {
                    TaskRuntime.status(getString(R.string.task_log_cancelled))
                    return Outcome(cancelled = true)
                }
            }
            Outcome(error = message, canUseCache = canUseCache)
        }
    }

    private fun runTask(settings: AppSettings, kind: TaskKind, useCache: Boolean): DocumentStorage.SavedFile? {
        val storage = DocumentStorage(this, TaskRuntime::ensureActive)
        val theme = settings.theme
        val outputTree = if (kind == TaskKind.ARCHIVE) settings.customDirectory else settings.outputDirectory

        if (kind != TaskKind.SYNC && outputTree != null && !storage.hasWriteAccess(outputTree)) {
            throw IOException(getString(R.string.task_error_output_directory))
        }
        if (kind == TaskKind.ARCHIVE && outputTree == null) {
            throw IOException(getString(R.string.task_error_custom_directory_required))
        }
        if ((kind == TaskKind.MTZ || kind == TaskKind.MODULE) && settings.customEnabled && settings.customDirectory == null) {
            throw IOException(getString(R.string.task_error_custom_directory_invalid))
        }

        val progressLock = Any()
        var lastProgressAt = 0L
        val repo = GitHubRepository(
            directory = filesDir,
            ensureActive = TaskRuntime::ensureActive,
            log = TaskRuntime::status,
            endpoint = settings.githubEndpoint(),
            progress = { done, total ->
                synchronized(progressLock) {
                    val now = SystemClock.elapsedRealtime()
                    if (done != total && done != 0L && now - lastProgressAt < 250L) return@synchronized
                    lastProgressAt = now
                    TaskRuntime.update {
                        it.copy(stage = getString(R.string.task_stage_downloading), completedBytes = done, totalBytes = total)
                    }
                    runCatching {
                        notifications.notify(NOTIFICATION_ID, progressNotification(getString(R.string.task_notify_downloading), done, total))
                    }
                }
            },
        )

        // 图标存档与主题资源保持一致：正常触发始终检查远端并增量同步，仅在限流选择使用缓存时直读本地快照
        val archiveEntries = if (kind == TaskKind.ARCHIVE) {
            if (useCache) {
                val cached = repo.cachedArchiveEntries()
                    ?: throw IOException(getString(R.string.task_error_archive_cache_incomplete))
                TaskRuntime.status(getString(R.string.task_log_archive_cache_used))
                cached
            } else {
                repo.synchronize(theme.id, archiveOnly = true)
                repo.cachedArchiveEntries()
                    ?: throw IOException(getString(R.string.task_error_archive_verify_failed))
            }
        } else {
            if (useCache) {
                if (!repo.hasCompleteSnapshot(theme.id)) throw IOException(getString(R.string.task_error_cache_incomplete))
                TaskRuntime.status(getString(R.string.task_log_cache_used))
            } else {
                repo.synchronize(theme.id)
                settings.resourcesHaveUpdate = false
            }
            null
        }

        if (kind == TaskKind.SYNC) {
            TaskRuntime.status(getString(R.string.task_log_sync_done))
            return null
        }

        val workDir = File(cacheDir, "task-${UUID.randomUUID()}")
        val resultFile = File(cacheDir, "result-${UUID.randomUUID()}.zip")
        try {
            TaskRuntime.update { it.copy(stage = getString(R.string.task_stage_assembling), completedBytes = 0L, totalBytes = 0L) }
            val stageTitle = when (kind) {
                TaskKind.MODULE -> getString(R.string.task_notify_module)
                TaskKind.MTZ -> getString(R.string.task_notify_mtz)
                else -> getString(R.string.task_notify_archive)
            }
            runCatching { notifications.notify(NOTIFICATION_ID, progressNotification(stageTitle, 0L, 0L)) }

            val now = Date()
            val timestamp = SimpleDateFormat("MMddHHmm", Locale.ROOT).format(now)
            val fileName: String
            val mimeType: String

            if (kind == TaskKind.ARCHIVE) {
                val archiveDir = File(repo.files, "addition/Icons_Archiving")
                if (!archiveDir.isDirectory) throw IOException(getString(R.string.task_error_archive_missing))
                TaskRuntime.status(getString(R.string.task_log_archive_packing))
                ArchivePacker(TaskRuntime::ensureActive).pack(
                    archiveDir,
                    archiveEntries.orEmpty().map { it.path.removePrefix(RepositoryRules.ARCHIVE_PREFIX) },
                    resultFile,
                )
                fileName = getString(R.string.archive_filename)
                mimeType = "application/zip"
            } else {
                val customCopy = if (settings.customEnabled) {
                    val uri = settings.customDirectory ?: throw IOException(getString(R.string.task_error_custom_directory_invalid))
                    File(cacheDir, "custom-${UUID.randomUUID()}").also { dir ->
                        try {
                            storage.snapshotCustom(uri, dir)
                        } catch (error: Throwable) {
                            dir.deleteRecursively()
                            throw error
                        }
                    }
                } else {
                    null
                }
                try {
                    val format = if (kind == TaskKind.MTZ) PackageFormat.MTZ else PackageFormat.MODULE
                    val options = AssemblyOptions(
                        theme = theme,
                        useNewMask = settings.useNewMask,
                        disableAll = settings.disableAllDynamic,
                        disabledPackages = settings.disabledPackages,
                        customIcons = customCopy,
                        format = format,
                        timestamp = now,
                    )
                    // 遮罩由装配器从仓库缓存读取，模块安装脚本从 APK 内置 assets 读取
                    PackageAssembler(
                        moduleTemplate = { name -> assets.open(name).use { it.readBytes() } },
                        ensureActive = TaskRuntime::ensureActive,
                        log = TaskRuntime::status,
                    ).assemble(repo.files, workDir, resultFile, options)
                } finally {
                    customCopy?.deleteRecursively()
                }
                fileName = if (kind == TaskKind.MTZ) {
                    "${theme.assemblyName}完美图标补全-$timestamp.mtz"
                } else {
                    "${theme.assemblyName}模块-$timestamp.zip"
                }
                mimeType = if (kind == TaskKind.MTZ) "application/octet-stream" else "application/zip"
            }

            TaskRuntime.ensureActive()
            TaskRuntime.status(getString(R.string.task_stage_saving))
            val saved = storage.save(resultFile, fileName, mimeType, outputTree, replaceExisting = kind == TaskKind.ARCHIVE)
            val savedText = getString(
                when (kind) {
                    TaskKind.MTZ -> R.string.task_log_saved_mtz
                    TaskKind.MODULE -> R.string.task_log_saved_module
                    else -> R.string.task_log_saved_archive
                },
                saved.label,
            )
            TaskRuntime.status(
                if (kind == TaskKind.MTZ) "$savedText\n${getString(R.string.task_log_mtz_warning)}" else savedText,
            )
            return saved
        } finally {
            workDir.deleteRecursively()
            resultFile.delete()
        }
    }

    private fun progressNotification(title: String, done: Long, total: Long): Notification {
        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, TaskService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(if (total > 0) "${done / 1048576} / ${total / 1048576} MB" else getString(R.string.task_notify_background))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainPendingIntent())
            .setProgress(100, if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0, total <= 0)
            .addAction(0, getString(R.string.btn_cancel), cancelIntent)
            .build()
    }

    private fun finishedNotification(kind: TaskKind, output: DocumentStorage.SavedFile?, failure: String?): Notification {
        val titleRes = if (failure != null) {
            R.string.task_notify_failed
        } else {
            when (kind) {
                TaskKind.MTZ -> R.string.task_notify_done_mtz
                TaskKind.MODULE -> R.string.task_notify_done_module
                TaskKind.ARCHIVE -> R.string.task_notify_done_archive
                TaskKind.SYNC -> R.string.task_notify_sync_done
            }
        }
        val contentIntent = if (output == null) {
            mainPendingIntent()
        } else {
            PendingIntent.getActivity(
                this,
                3,
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(output.uri, output.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(if (failure == null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(getString(titleRes))
            .setContentText(output?.label ?: failure)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
        if (failure != null) {
            val retryIntent = Intent(this, TaskService::class.java).putExtra(EXTRA_KIND, kind.name)
            val pendingRetry = PendingIntent.getForegroundService(
                this,
                4,
                retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, getString(R.string.btn_retry), pendingRetry)
        }
        return builder.build()
    }

    private fun mainPendingIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        1,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun onTimeout(startId: Int, fgsType: Int) {
        TaskRuntime.cancelled.set(true)
        TaskRuntime.status(getString(R.string.task_timeout))
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        if (TaskRuntime.current().running) TaskRuntime.cancelled.set(true)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_USE_CACHE = "use_cache"
        private const val ACTION_CANCEL = "cancel"
        private const val CHANNEL = "generation"
        private const val NOTIFICATION_ID = 10

        fun start(context: Context, kind: TaskKind, useCache: Boolean = false) {
            val intent = Intent(context, TaskService::class.java)
                .putExtra(EXTRA_KIND, kind.name)
                .putExtra(EXTRA_USE_CACHE, useCache)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel() {
            TaskRuntime.cancelled.set(true)
        }
    }
}
