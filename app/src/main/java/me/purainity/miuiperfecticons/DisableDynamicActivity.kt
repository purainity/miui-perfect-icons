package me.purainity.miuiperfecticons

import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import me.purainity.miuiperfecticons.config.AppSettings
import me.purainity.miuiperfecticons.databinding.ActivityFeatureBinding
import me.purainity.miuiperfecticons.ui.PageBuilder
import me.purainity.miuiperfecticons.ui.applySystemBarInsets
import me.purainity.miuiperfecticons.ui.showConfirmDialog

/** 禁用动态图标页：查看当前禁用列表、选择部分应用、禁用全部或清空列表 */
class DisableDynamicActivity : AppCompatActivity() {
    private lateinit var binding: ActivityFeatureBinding
    private lateinit var settings: AppSettings
    private lateinit var page: PageBuilder

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityFeatureBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setTitle(R.string.disable_dynamic_icons)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.swipe.isEnabled = false

        settings = AppSettings(this)
        page = PageBuilder(this, binding.content)
        renderPage()
    }

    override fun onResume() {
        super.onResume()
        renderPage()
    }

    private fun renderPage() {
        page.clear()
        val status = when {
            settings.disableAllDynamic -> getString(R.string.dynamic_status_all)
            settings.disabledPackages.isEmpty() -> getString(R.string.dynamic_status_empty)
            else -> settings.disabledPackages.sorted().joinToString("\n")
        }
        page.paragraph(page.group(getString(R.string.dynamic_group_status)), status)

        val partial = page.group(getString(R.string.dynamic_group_some))
        page.paragraph(partial, getString(R.string.dynamic_warning))
        page.action(
            partial,
            R.drawable.ic_app_registration,
            getString(R.string.dynamic_choose_apps),
            getString(R.string.dynamic_choose_apps_sub),
        ) {
            startActivity(Intent(this, AppSelectionActivity::class.java))
        }

        val all = page.group(getString(R.string.dynamic_group_all))
        page.action(all, R.drawable.ic_select_all, getString(R.string.dynamic_disable_all), getString(R.string.dynamic_disable_all_sub)) {
            showConfirmDialog(getString(R.string.dynamic_disable_all_confirm)) {
                settings.disableAllDynamic = true
                settings.disabledPackages = emptySet()
                renderPage()
            }
        }
        page.action(all, R.drawable.ic_remove_selection, getString(R.string.dynamic_clear_list), getString(R.string.dynamic_clear_list_sub)) {
            showConfirmDialog(getString(R.string.dynamic_clear_list_confirm)) {
                settings.disableAllDynamic = false
                settings.disabledPackages = emptySet()
                renderPage()
            }
        }

        page.paragraph(page.group(getString(R.string.dynamic_group_notes)), getString(R.string.dynamic_notes))
    }
}
