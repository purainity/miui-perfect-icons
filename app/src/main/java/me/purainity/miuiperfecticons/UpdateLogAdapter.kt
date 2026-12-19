package me.purainity.miuiperfecticons

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.purainity.miuiperfecticons.databinding.ItemCommitBinding
import me.purainity.miuiperfecticons.engine.OriginalChangelog

/** 复用日志列表项并按批分页展示，避免一次创建整份原版更新日志的所有视图 */
class UpdateLogAdapter(
    private val header: View,
    private val openUrl: (String) -> Unit,
    private val pageSize: Int = 25,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var allItems = emptyList<OriginalChangelog.Entry>()
    private var visibleCount = 0

    fun replace(entries: List<OriginalChangelog.Entry>) {
        val previous = allItems.take(visibleCount)
        allItems = entries.toList()
        visibleCount = minOf(pageSize, allItems.size)
        val current = allItems.take(visibleCount)
        // 位置 0 固定为顶部信息与操作区表头
        DiffUtil.calculateDiff(
            object : DiffUtil.Callback() {
                override fun getOldListSize() = previous.size + 1
                override fun getNewListSize() = current.size + 1
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    if (oldItemPosition == 0 || newItemPosition == 0) oldItemPosition == newItemPosition
                    else previous[oldItemPosition - 1] == current[newItemPosition - 1]
                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) = true
            },
            false,
        ).dispatchUpdatesTo(this)
    }

    fun loadNextPage(): Boolean {
        val previous = visibleCount
        visibleCount = minOf(visibleCount + pageSize, allItems.size)
        val added = visibleCount - previous
        if (added > 0) notifyItemRangeInserted(previous + 1, added)
        return added > 0
    }

    override fun getItemCount(): Int = visibleCount + 1

    override fun getItemViewType(position: Int): Int = if (position == 0) VIEW_HEADER else VIEW_ENTRY

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        if (viewType == VIEW_HEADER) return HeaderHolder(header)
        return EntryHolder(ItemCommitBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder !is EntryHolder) return
        val entry = allItems[position - 1]
        val row = holder.binding
        row.date.text = OriginalChangelog.localDate(entry.date)
        val (title, details) = OriginalChangelog.splitMessage(entry.message)
        row.message.text = title
        row.details.text = details.orEmpty()
        row.details.visibility = if (details == null) View.GONE else View.VISIBLE
        row.author.text = entry.author?.let { row.root.context.getString(R.string.updates_author, it) }.orEmpty()
        row.author.visibility = if (entry.author == null) View.GONE else View.VISIBLE
        row.external.visibility = if (entry.url == null) View.GONE else View.VISIBLE
        row.root.setOnClickListener(entry.url?.let { url -> View.OnClickListener { openUrl(url) } })
        row.root.isClickable = entry.url != null
        row.root.isFocusable = entry.url != null
    }

    private class HeaderHolder(header: View) : RecyclerView.ViewHolder(header)
    private class EntryHolder(val binding: ItemCommitBinding) : RecyclerView.ViewHolder(binding.root)

    private companion object {
        const val VIEW_HEADER = 0
        const val VIEW_ENTRY = 1
    }
}

/** 接近列表底部时异步追加下一页，避免在滚动回调中同步变更适配器 */
class UpdateLogPagingListener(
    private val manager: LinearLayoutManager,
    private val adapter: UpdateLogAdapter,
) : RecyclerView.OnScrollListener() {
    private var nextPagePending = false

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        if (!nextPagePending && manager.findLastVisibleItemPosition() >= adapter.itemCount - 3) {
            nextPagePending = true
            recyclerView.post {
                nextPagePending = false
                if (manager.findLastVisibleItemPosition() >= adapter.itemCount - 3) adapter.loadNextPage()
            }
        }
    }
}
