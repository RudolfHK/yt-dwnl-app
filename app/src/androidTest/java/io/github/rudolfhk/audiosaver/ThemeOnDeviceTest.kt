package io.github.rudolfhk.audiosaver

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.settings.ThemeMode
import io.github.rudolfhk.audiosaver.settings.ThemeSetting
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The theme switch, tapped in the side menu. Android 10 and 11 need the app's own way, newer ones do it themselves. */
@RunWith(AndroidJUnit4::class)
class ThemeOnDeviceTest {

    @get:Rule val app = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val theme = context.audioSaverApp.theme

    @After fun likeTheSystemAgain() = theme.set(ThemeMode.SYSTEM)

    @Test fun theSwitchInTheMenuChangesTheScreenAndIsRemembered() {
        assertEquals("the default", ThemeMode.SYSTEM, theme.mode.value)
        val system = app.activityRule.scenario.isDark()
        app.onNodeWithContentDescription(context.getString(R.string.menu_button)).performClick()

        choose(R.string.theme_dark)
        waitForLook(dark = true)
        assertEquals("the next start reads it from here", ThemeMode.DARK, ThemeSetting(context).mode.value)

        choose(R.string.theme_light)
        waitForLook(dark = false)
        assertEquals(ThemeMode.LIGHT, ThemeSetting(context).mode.value)

        choose(R.string.theme_system)
        waitForLook(dark = system)
        assertEquals(ThemeMode.SYSTEM, ThemeSetting(context).mode.value)
    }

    @Test fun theShareSheetFollows() {
        for (mode in listOf(ThemeMode.DARK, ThemeMode.LIGHT)) {
            theme.set(mode)
            val share = Intent(context, ShareActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "https://youtu.be/aqz-KE-bpKQ")
            ActivityScenario.launch<ShareActivity>(share).use { sheet ->
                app.waitUntil("the sheet is $mode", TIMEOUT_MS) { sheet.isDark() == (mode == ThemeMode.DARK) }
            }
        }
    }

    private fun choose(option: Int) {
        // Still open after the previous choice, although the screen was built anew.
        app.onNodeWithContentDescription(context.getString(R.string.drawer_close)).assertIsDisplayed()
        app.onNodeWithText(context.getString(option)).performScrollTo().performClick()
    }

    /** What Compose drew, and Android's clock and battery icons above it. */
    private fun waitForLook(dark: Boolean) = app.waitUntil("a ${if (dark) "dark" else "light"} screen", TIMEOUT_MS) {
        val scenario = app.activityRule.scenario
        scenario.isDark() == dark && scenario.hasDarkIcons() == !dark && menuBrightness().let { if (dark) it < 0.3f else it > 0.7f }
    }

    private fun <A : Activity> ActivityScenario<A>.read(value: (Activity) -> Boolean): Boolean {
        var result = false
        onActivity { result = value(it) }
        return result
    }

    private fun ActivityScenario<out Activity>.isDark() =
        read { it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }

    private fun ActivityScenario<out Activity>.hasDarkIcons() =
        read { WindowCompat.getInsetsController(it.window, it.window.decorView).isAppearanceLightStatusBars }

    /** The open menu's background at the right edge, 0 (black) to 1 (white). */
    private fun menuBrightness(): Float {
        val screen = instrumentation.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false) ?: return 0.5f
        return Color.luminance(screen.getPixel(screen.width - 4, screen.height / 2))
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
    }
}
