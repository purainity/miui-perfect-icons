package me.purainity.miuiperfecticons

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import me.purainity.miuiperfecticons.databinding.ActivityFeatureBinding
import me.purainity.miuiperfecticons.databinding.ItemOpenSourceProjectBinding
import me.purainity.miuiperfecticons.databinding.ViewAboutHeaderBinding
import me.purainity.miuiperfecticons.ui.OpenSourceProjects
import me.purainity.miuiperfecticons.ui.PageBuilder
import me.purainity.miuiperfecticons.ui.applySystemBarInsets
import me.purainity.miuiperfecticons.ui.openExternalUrl

/** 关于页：应用版本、项目外链、原项目完整致谢名单与开源许可列表 */
class AboutActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val binding = ActivityFeatureBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarInsets()
        binding.toolbar.setTitle(R.string.about)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.swipe.isEnabled = false

        val page = PageBuilder(this, binding.content)

        val identity = page.untitledGroup()
        val header = ViewAboutHeaderBinding.inflate(layoutInflater, identity, true)
        header.appVersion.text = getString(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)

        val project = page.untitledGroup(topMargin = 16)
        page.action(project, R.drawable.ic_code, getString(R.string.about_project_github), "https://github.com/purainity/miui-perfect-icons", external = true) {
            openExternalUrl("https://github.com/purainity/miui-perfect-icons", binding.root)
        }
        page.action(project, R.drawable.ic_person, getString(R.string.about_author), "https://github.com/purainity", external = true) {
            openExternalUrl("https://github.com/purainity", binding.root)
        }
        page.action(project, R.drawable.ic_extension, getString(R.string.about_theme_extension), getString(R.string.about_theme_extension_sub), external = true) {
            openExternalUrl("https://github.com/purainity/miui-theme-extension", binding.root)
        }

        val thanks = page.group(getString(R.string.thanks_group))
        page.paragraph(thanks, getString(R.string.thanks_team_title), title = true)
        page.paragraph(thanks, getString(R.string.thanks_team))
        page.paragraph(thanks, getString(R.string.thanks_drawers_title), title = true)
        page.paragraph(thanks, getString(R.string.thanks_drawers))
        page.paragraph(thanks, getString(R.string.thanks_license_title), title = true)
        page.paragraph(thanks, getString(R.string.thanks_license))
        page.paragraph(thanks, getString(R.string.thanks_special_title), title = true)
        page.paragraph(thanks, getString(R.string.thanks_special))
        page.paragraph(thanks, getString(R.string.thanks_donors_title), title = true)
        page.paragraph(thanks, getString(R.string.thanks_donors))

        val licenses = page.group(getString(R.string.licenses_group))
        OpenSourceProjects.all.forEach { item ->
            val row = ItemOpenSourceProjectBinding.inflate(layoutInflater, licenses, true)
            row.title.text = item.name
            row.projectMeta.text = getString(R.string.licenses_project_meta, item.author, item.license)
            row.projectUrl.text = item.url
            row.root.isFocusable = true
            row.root.setOnClickListener { openExternalUrl(item.url, binding.root) }
        }
    }
}
