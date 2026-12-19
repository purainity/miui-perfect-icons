package me.purainity.miuiperfecticons

import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.MenuItem
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.purainity.miuiperfecticons.config.AppSettings
import me.purainity.miuiperfecticons.databinding.ActivityFeatureBinding
import me.purainity.miuiperfecticons.ui.applySystemBarInsets
import java.text.Collator
import java.util.Locale

/** 应用多选与搜索页：从已安装应用中选择需禁用动态图标的包名，点击顶栏确认才落盘 */
class AppSelectionActivity : AppCompatActivity() {
    private lateinit var binding: ActivityFeatureBinding
    private lateinit var settings: AppSettings
    private lateinit var selectedApps: MutableSet<String>

    @SuppressLint("AlwaysShowAction")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityFeatureBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets(includeIme = true)
        binding.toolbar.setTitle(R.string.apps_title)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.swipe.visibility = View.GONE
        binding.appSelection.root.visibility = View.VISIBLE

        settings = AppSettings(this)
        selectedApps = savedInstanceState?.getStringArrayList(KEY_SELECTED)?.toMutableSet()
            ?: settings.disabledPackages.toMutableSet()

        val confirmItem = binding.toolbar.menu.add("")
        confirmItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        fun updateCount() {
            confirmItem.title = getString(R.string.apps_confirm_count, selectedApps.size)
        }
        updateCount()
        confirmItem.setOnMenuItemClickListener {
            settings.disabledPackages = selectedApps
            settings.disableAllDynamic = false
            finish()
            true
        }

        val views = binding.appSelection
        val adapter = AppSelectionAdapter(packageManager, selectedApps, ::updateCount)
        views.apps.layoutManager = LinearLayoutManager(this)
        views.apps.adapter = adapter

        var loading = true
        var loadError: String? = null
        fun updateState() {
            views.loading.visibility = if (loading) View.VISIBLE else View.GONE
            views.empty.visibility = if (!loading && (loadError != null || adapter.itemCount == 0)) View.VISIBLE else View.GONE
            views.empty.text = loadError ?: getString(
                if (views.search.text.isNullOrBlank()) R.string.no_visible_apps else R.string.no_matching_apps,
            )
        }

        fun applyFilter(query: String) {
            adapter.filter(query)
            views.clearSearch.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
            updateState()
        }

        views.clearSearch.setOnClickListener { views.search.text?.clear() }
        views.search.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = applyFilter(s?.toString().orEmpty())
                override fun afterTextChanged(s: Editable?) = Unit
            },
        )

        lifecycleScope.launch {
            try {
                val apps = withContext(Dispatchers.IO) {
                    val pm = packageManager
                    @Suppress("DEPRECATION")
                    pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
                        .map { info -> AppSelectionAdapter.App(info.packageName, pm.getApplicationLabel(info).toString(), info) }
                        .sortedWith(compareBy(Collator.getInstance(Locale.CHINA)) { it.label })
                }
                loading = false
                adapter.setApps(apps)
                applyFilter(views.search.text?.toString().orEmpty())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                loading = false
                loadError = error.message ?: getString(R.string.apps_load_failed)
                updateState()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList(KEY_SELECTED, ArrayList(selectedApps))
        super.onSaveInstanceState(outState)
    }

    private companion object {
        const val KEY_SELECTED = "selected_apps"
    }
}
