package me.purainity.miuiperfecticons

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.materialswitch.MaterialSwitch
import me.purainity.miuiperfecticons.config.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@Suppress("unused")
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    @Test
    fun mainActivityPersistsMaskToggle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = AppSettings(context)
        val previous = settings.useNewMask
        try {
            settings.useNewMask = false
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val switch = activity.findViewById<MaterialSwitch>(R.id.maskSwitch)
                    assertFalse(switch.isChecked)
                    activity.findViewById<android.view.View>(R.id.maskSetting).performClick()
                    assertEquals(true, switch.isChecked)
                    assertEquals(true, settings.useNewMask)
                }
            }
        } finally {
            settings.useNewMask = previous
        }
    }

    @Test
    fun secondaryActivitiesLaunchCleanly() {
        listOf(
            AboutActivity::class.java,
            ThemeSelectionActivity::class.java,
            DisableDynamicActivity::class.java,
            NetworkSettingsActivity::class.java,
            CustomIconsActivity::class.java,
            UpdatesActivity::class.java,
        ).forEach { activityClass ->
            ActivityScenario.launch(activityClass).use { scenario ->
                scenario.onActivity { activity ->
                    assertFalse(activity.isFinishing)
                }
            }
        }
    }
}
