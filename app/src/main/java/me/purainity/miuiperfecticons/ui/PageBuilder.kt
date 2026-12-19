package me.purainity.miuiperfecticons.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.isEmpty
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import me.purainity.miuiperfecticons.R
import me.purainity.miuiperfecticons.databinding.ItemNavigationBinding
import me.purainity.miuiperfecticons.databinding.ItemSwitchSettingBinding
import me.purainity.miuiperfecticons.databinding.ViewFeatureGroupBinding
import me.purainity.miuiperfecticons.tasks.TaskLogDialog

/** 二级页面公共构建辅助：统一分组标题、Filled 卡片、列表行、正文与按钮样式 */
class PageBuilder(
    private val activity: Activity,
    private val container: LinearLayout,
) {
    private val inflater: LayoutInflater get() = activity.layoutInflater

    fun clear() {
        container.removeAllViews()
    }

    fun heading(title: String, configure: (TextView) -> Unit = {}): TextView {
        val topPadding = if (container.isEmpty()) 4 else 20
        return TextView(activity).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
            text = title
            setPadding(dp(4), dp(topPadding), dp(4), dp(8))
            ViewCompat.setAccessibilityHeading(this, true)
            configure(this)
            container.addView(this)
        }
    }

    fun group(title: String, configureHeading: (TextView) -> Unit = {}): LinearLayout {
        heading(title, configureHeading)
        return untitledGroup()
    }

    fun untitledGroup(topMargin: Int = 0): LinearLayout {
        val group = ViewFeatureGroupBinding.inflate(inflater, container, false)
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.topMargin = dp(topMargin)
        container.addView(group.root, params)
        return group.items
    }

    fun paragraph(parent: LinearLayout, value: String, title: Boolean = false): TextView = TextView(activity).apply {
        setTextAppearance(
            if (title) com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
            else com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
        )
        if (!title) setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
        text = value
        val top = if (title || parent.isEmpty()) 16 else 4
        setPadding(dp(16), dp(top), dp(16), dp(if (title) 0 else 12))
        parent.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun action(
        parent: LinearLayout,
        @DrawableRes icon: Int?,
        title: String,
        subtitle: String? = null,
        external: Boolean = false,
        onClick: () -> Unit,
    ): ItemNavigationBinding {
        val row = ItemNavigationBinding.inflate(inflater, parent, true)
        if (icon == null) row.icon.visibility = View.GONE else row.icon.setImageResource(icon)
        row.title.text = title
        row.subtitle.text = subtitle
        row.subtitle.visibility = if (subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        row.trailingIcon.setImageResource(if (external) R.drawable.ic_external else R.drawable.ic_chevron)
        row.root.isFocusable = true
        row.root.setOnClickListener { onClick() }
        return row
    }

    fun switchRow(
        parent: LinearLayout,
        @DrawableRes icon: Int,
        title: String,
        subtitle: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
    ): ItemSwitchSettingBinding {
        val row = ItemSwitchSettingBinding.inflate(inflater, parent, true)
        row.icon.setImageResource(icon)
        row.title.text = title
        row.subtitle.text = subtitle
        row.toggle.contentDescription = title
        row.root.contentDescription = activity.getString(R.string.selection_with_description, title, subtitle)
        row.root.exposeSelectionState(row.toggle)
        row.root.setOnClickListener { row.toggle.isChecked = !row.toggle.isChecked }
        row.toggle.isChecked = checked
        row.toggle.setOnCheckedChangeListener { _, isChecked -> onCheckedChange(isChecked) }
        return row
    }

    fun filledButton(parent: LinearLayout, label: String, onClick: () -> Unit): MaterialButton = MaterialButton(activity).apply {
        text = label
        setOnClickListener { onClick() }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16), 0, dp(16), dp(12))
        }
        parent.addView(this, params)
    }

    fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
}

/** 通用外部链接打开，浏览器缺失时弹出提示 */
fun Activity.openExternalUrl(url: String, anchor: View, @StringRes fallbackMessage: Int = R.string.open_link_failed_simple) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Snackbar.make(anchor, fallbackMessage, Snackbar.LENGTH_LONG).show()
    }
}

fun Activity.showConfirmDialog(message: String, onConfirm: () -> Unit) {
    MaterialAlertDialogBuilder(this)
        .setMessage(message)
        .setNegativeButton(R.string.btn_cancel, null)
        .setPositiveButton(R.string.btn_ok) { _, _ -> onConfirm() }
        .show()
}

fun AppCompatActivity.showTaskLogDialog() {
    if (supportFragmentManager.findFragmentByTag("task-log") == null) {
        TaskLogDialog().show(supportFragmentManager, "task-log")
    }
}
