package me.purainity.miuiperfecticons

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.loadingindicator.LoadingIndicator
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import me.purainity.miuiperfecticons.config.AppSettings
import me.purainity.miuiperfecticons.config.MirrorPreset
import me.purainity.miuiperfecticons.config.MirrorPresets
import me.purainity.miuiperfecticons.databinding.ActivityFeatureBinding
import me.purainity.miuiperfecticons.databinding.DialogTextInputBinding
import me.purainity.miuiperfecticons.databinding.ItemMirrorOptionBinding
import me.purainity.miuiperfecticons.databinding.ItemNavigationBinding
import me.purainity.miuiperfecticons.engine.GitHubEndpoint
import me.purainity.miuiperfecticons.engine.GitHubRepository
import me.purainity.miuiperfecticons.engine.MirrorSpeedTester
import me.purainity.miuiperfecticons.ui.PageBuilder
import me.purainity.miuiperfecticons.ui.applySystemBarInsets
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** 网络设置页：管理 GitHub 访问令牌、第三方镜像开关与候选列表、以及并发延迟测速 */
class NetworkSettingsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityFeatureBinding
    private lateinit var settings: AppSettings
    private lateinit var page: PageBuilder

    private lateinit var tokenRow: ItemNavigationBinding
    private lateinit var mirrorContainer: LinearLayout
    private lateinit var mirrorSwitchView: View

    private val mirrorOptions = mutableListOf<Pair<MirrorPreset, ItemMirrorOptionBinding>>()
    private var speedTestJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityFeatureBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setTitle(R.string.network_title)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.swipe.isEnabled = false

        settings = AppSettings(this)
        page = PageBuilder(this, binding.content)
        buildPage()
    }

    private fun buildPage() {
        page.clear()
        val tokenGroup = page.group(getString(R.string.network_group_token))
        page.paragraph(tokenGroup, getString(R.string.network_token_note))
        tokenRow = page.action(tokenGroup, R.drawable.ic_key, getString(R.string.network_token_row), tokenSummary()) {
            editToken()
        }

        mirrorContainer = page.group(getString(R.string.network_group_mirror))
        page.paragraph(mirrorContainer, getString(R.string.network_mirror_note))
        val switchRow = page.switchRow(
            mirrorContainer,
            R.drawable.ic_language,
            getString(R.string.network_mirror_switch),
            getString(R.string.network_mirror_switch_summary),
            settings.mirrorEnabled,
        ) { checked ->
            settings.mirrorEnabled = checked
            rebuildMirrorDetails()
        }
        mirrorSwitchView = switchRow.root
        rebuildMirrorDetails()
    }

    private fun tokenSummary(): String =
        getString(if (settings.githubToken == null) R.string.network_token_unset else R.string.network_token_set)

    private fun updateTokenRow() {
        tokenRow.subtitle.text = tokenSummary()
    }

    /** 仅重建镜像开关行之后的内容，避免打断 MaterialSwitch 切换动画 */
    private fun rebuildMirrorDetails() {
        speedTestJob?.cancel()
        speedTestJob = null
        val keep = mirrorContainer.indexOfChild(mirrorSwitchView) + 1
        if (mirrorContainer.childCount > keep) {
            mirrorContainer.removeViews(keep, mirrorContainer.childCount - keep)
        }
        mirrorOptions.clear()
        if (!settings.mirrorEnabled) return

        val speedButton = page.filledButton(mirrorContainer, getString(R.string.network_mirror_speed)) {}
        speedButton.setOnClickListener { testAllMirrors(speedButton) }

        val selected = MirrorPresets.find(settings.mirrorPreset)
        MirrorPresets.all.forEach { preset ->
            val option = ItemMirrorOptionBinding.inflate(layoutInflater, mirrorContainer, true)
            option.title.text = preset.label
            option.subtitle.text = preset.description
            option.radio.isChecked = preset.id == selected.id
            option.speed.visibility = View.GONE
            option.root.contentDescription = getString(R.string.selection_with_description, preset.label, preset.description)
            option.root.setOnClickListener { selectMirror(preset) }
            option.root.setOnLongClickListener {
                testSingleMirror(preset, option)
                true
            }
            mirrorOptions.add(preset to option)
        }
        appendCustomPrefixRows()
    }

    private fun selectMirror(preset: MirrorPreset) {
        if (settings.mirrorPreset == preset.id) return
        settings.mirrorPreset = preset.id
        mirrorOptions.forEach { (candidate, option) -> option.radio.isChecked = candidate.id == preset.id }
        val keep = mirrorContainer.indexOfChild(mirrorOptions.last().second.root) + 1
        if (mirrorContainer.childCount > keep) {
            mirrorContainer.removeViews(keep, mirrorContainer.childCount - keep)
        }
        appendCustomPrefixRows()
    }

    private fun appendCustomPrefixRows() {
        if (MirrorPresets.find(settings.mirrorPreset).id != MirrorPresets.custom.id) return
        page.action(
            mirrorContainer,
            R.drawable.ic_link,
            getString(R.string.network_mirror_api_row),
            settings.mirrorCustomApi ?: getString(R.string.network_mirror_official_api),
        ) { editMirrorPrefix(api = true) }
        page.action(
            mirrorContainer,
            R.drawable.ic_link,
            getString(R.string.network_mirror_raw_row),
            settings.mirrorCustomRaw ?: getString(R.string.network_mirror_official_raw),
        ) { editMirrorPrefix(api = false) }
    }

    private fun testSingleMirror(preset: MirrorPreset, option: ItemMirrorOptionBinding) {
        if (speedTestJob?.isActive == true) {
            showMessage(getString(R.string.network_mirror_speed_running))
            return
        }
        option.speed.text = "…"
        option.speed.visibility = View.VISIBLE
        speedTestJob = lifecycleScope.launch {
            val result = MirrorSpeedTester.measure(settings.endpointForPreset(preset))
            option.speed.text = formatSpeed(result)
        }
    }

    /** 6 并发测速全部镜像预设，退出页面或切换开关时协程自动取消 */
    private fun testAllMirrors(button: MaterialButton) {
        if (speedTestJob?.isActive == true) {
            showMessage(getString(R.string.network_mirror_speed_running))
            return
        }
        if (mirrorOptions.isEmpty()) return
        button.isEnabled = false
        button.text = getString(R.string.network_mirror_speed_running)
        mirrorOptions.forEach { (_, option) ->
            option.speed.text = "…"
            option.speed.visibility = View.VISIBLE
        }
        val semaphore = Semaphore(6)
        speedTestJob = lifecycleScope.launch {
            try {
                mirrorOptions.map { (preset, option) ->
                    launch {
                        val result = semaphore.withPermit {
                            MirrorSpeedTester.measure(settings.endpointForPreset(preset))
                        }
                        option.speed.text = formatSpeed(result)
                    }
                }.joinAll()
            } finally {
                button.isEnabled = true
                button.text = getString(R.string.network_mirror_speed)
            }
        }
    }

    private fun formatSpeed(result: MirrorSpeedTester.Result): String = when (result) {
        is MirrorSpeedTester.Result.Success ->
            getString(R.string.network_mirror_speed_result, String.format(Locale.ROOT, "%.1f", result.seconds))
        MirrorSpeedTester.Result.Timeout -> getString(R.string.network_mirror_speed_timeout)
        MirrorSpeedTester.Result.Failed -> getString(R.string.network_mirror_speed_failed)
    }

    private fun editToken() {
        val input = DialogTextInputBinding.inflate(layoutInflater)
        input.inputLayout.hint = getString(R.string.network_token_hint)
        input.input.setText(settings.githubToken.orEmpty())
        input.input.requestFocus()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.network_token_dialog_title)
            .setView(input.root)
            .setNegativeButton(R.string.btn_cancel, null)
            .setNeutralButton(R.string.network_token_clear) { _, _ ->
                settings.githubToken = null
                updateTokenRow()
            }
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val token = input.input.text?.toString()?.trim().orEmpty()
                if (token.isEmpty()) {
                    settings.githubToken = null
                    updateTokenRow()
                } else {
                    verifyAndSaveToken(token)
                }
            }
            .show()
    }

    private fun verifyAndSaveToken(token: String) {
        val cancelled = AtomicBoolean(false)
        val progress = FrameLayout(this).apply {
            minimumHeight = page.dp(88)
            addView(
                LoadingIndicator(this@NetworkSettingsActivity),
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )
        }
        val verifyingDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.network_token_verifying)
            .setView(progress)
            .setCancelable(true)
            .setOnCancelListener { cancelled.set(true) }
            .setNegativeButton(R.string.btn_cancel) { _, _ -> cancelled.set(true) }
            .setPositiveButton(R.string.network_token_skip_verify) { _, _ ->
                cancelled.set(true)
                settings.githubToken = token
                updateTokenRow()
                showMessage(getString(R.string.network_token_saved_unverified))
            }
            .show()

        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                val probe = File(cacheDir, "token-verify-${UUID.randomUUID()}")
                try {
                    GitHubRepository(
                        directory = probe,
                        ensureActive = {
                            if (cancelled.get() || Thread.currentThread().isInterrupted) throw InterruptedException()
                        },
                        endpoint = GitHubEndpoint(token),
                    ).verifyToken()
                    null
                } catch (error: CancellationException) {
                    throw error
                } catch (failure: Exception) {
                    failure.message ?: getString(R.string.network_token_verify_failed)
                } finally {
                    probe.deleteRecursively()
                }
            }
            verifyingDialog.dismiss()
            if (cancelled.get()) return@launch
            if (error == null) {
                settings.githubToken = token
                updateTokenRow()
                showMessage(getString(R.string.network_token_saved))
            } else {
                MaterialAlertDialogBuilder(this@NetworkSettingsActivity)
                    .setTitle(R.string.network_token_verify_failed)
                    .setMessage(error)
                    .setNegativeButton(R.string.btn_cancel, null)
                    .setPositiveButton(R.string.network_token_save_anyway) { _, _ ->
                        settings.githubToken = token
                        updateTokenRow()
                    }
                    .show()
            }
        }
    }

    private fun editMirrorPrefix(api: Boolean) {
        val input = DialogTextInputBinding.inflate(layoutInflater)
        val titleRes = if (api) R.string.network_mirror_api_row else R.string.network_mirror_raw_row
        val hintRes = if (api) R.string.network_mirror_api_hint else R.string.network_mirror_raw_hint
        input.inputLayout.hint = getString(titleRes)
        input.input.inputType = InputType.TYPE_TEXT_VARIATION_URI
        input.input.setText((if (api) settings.mirrorCustomApi else settings.mirrorCustomRaw).orEmpty())
        input.input.requestFocus()
        MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setMessage(hintRes)
            .setView(input.root)
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val value = input.input.text?.toString()?.trim().orEmpty()
                if (value.isNotEmpty() && GitHubEndpoint.normalize(value) == null) {
                    showMessage(getString(R.string.network_mirror_invalid))
                    return@setPositiveButton
                }
                val saved = value.takeIf { it.isNotEmpty() }
                if (api) settings.mirrorCustomApi = saved else settings.mirrorCustomRaw = saved
                val keep = mirrorContainer.indexOfChild(mirrorOptions.last().second.root) + 1
                if (mirrorContainer.childCount > keep) {
                    mirrorContainer.removeViews(keep, mirrorContainer.childCount - keep)
                }
                appendCustomPrefixRows()
            }
            .show()
    }

    private fun showMessage(text: String) {
        Snackbar.make(binding.root, text, Snackbar.LENGTH_LONG).show()
    }
}
