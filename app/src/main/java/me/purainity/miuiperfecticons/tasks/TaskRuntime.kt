package me.purainity.miuiperfecticons.tasks

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** 后台前台服务支持的任务类型 */
enum class TaskKind {
    MTZ,
    MODULE,
    SYNC,
    ARCHIVE;

    companion object {
        fun fromName(name: String?): TaskKind? = entries.firstOrNull { it.name == name }
    }
}

/** 单个任务对外的完整状态快照 */
data class TaskSnapshot(
    val running: Boolean = false,
    val kind: TaskKind? = null,
    val stage: String = "",
    val statusText: String = "",
    val completedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val resultUri: Uri? = null,
    val resultMime: String = "application/octet-stream",
    val resultLabel: String? = null,
    val error: String? = null,
    val canUseCache: Boolean = false,
)

/** 前台服务与页面共享的任务状态中心，页面重建或关闭后任务状态仍然保留 */
object TaskRuntime {
    private val _state = MutableStateFlow(TaskSnapshot())
    val state: StateFlow<TaskSnapshot> = _state.asStateFlow()

    private var clearingCache = false
    val cancelled = AtomicBoolean(false)

    @Synchronized
    fun current(): TaskSnapshot = _state.value

    /** 同一时间仅允许运行一个任务或一次缓存清理 */
    @Synchronized
    fun begin(kind: TaskKind, stage: String = ""): Boolean {
        if (_state.value.running || clearingCache) return false
        cancelled.set(false)
        _state.value = TaskSnapshot(running = true, kind = kind, stage = stage)
        return true
    }

    @Synchronized
    fun beginCacheClear(): Boolean {
        if (_state.value.running || clearingCache) return false
        clearingCache = true
        return true
    }

    @Synchronized
    fun endCacheClear() {
        clearingCache = false
    }

    @Synchronized
    fun isCacheClearing(): Boolean = clearingCache

    @Synchronized
    fun update(transform: (TaskSnapshot) -> TaskSnapshot) {
        _state.value = transform(_state.value)
    }

    fun status(text: String) = update { it.copy(statusText = text) }

    /** 供耗时循环轮询调用，任务取消或线程中断时立即抛出中断 */
    fun ensureActive() {
        if (cancelled.get() || Thread.currentThread().isInterrupted) {
            throw InterruptedException("操作已取消")
        }
    }
}
