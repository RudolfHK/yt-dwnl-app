package io.github.rudolfhk.audiosaver.settings

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The look chosen in the side menu. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Remembers the [ThemeMode] and applies it to every screen, the share sheet and the status bar.
 * Compose simply follows the configuration, as it does for the system's own dark mode.
 *
 * Android 12 and newer take the choice over: they restart the open screens and use it for the start
 * screen too. Android 10 and 11 have nothing like it, so there every activity adds [override] to its
 * configuration (ThemedActivity), and only the empty start screen still follows the system.
 */
class ThemeSetting(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("theme", Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(ThemeMode.entries.firstOrNull { it.name == prefs.getString(K_MODE, null) } ?: ThemeMode.SYSTEM)
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()

    fun set(mode: ThemeMode) {
        if (mode == _mode.value) return
        _mode.value = mode
        prefs.edit { putString(K_MODE, mode.name) }
        tellAndroid(mode)
    }

    /** At every start: Android keeps the choice itself, but a phone updated from 11 to 12 hasn't heard of it yet. */
    fun onAppStart() {
        if (_mode.value != ThemeMode.SYSTEM) tellAndroid(_mode.value)
    }

    private fun tellAndroid(mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        app.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
            when (mode) {
                ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO // for an app this means: like the system
                ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    /** For activities on Android 10 and 11. Null: nothing to change, the system decides. */
    fun override(): Configuration? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return null
        val night = when (_mode.value) {
            ThemeMode.SYSTEM -> return null
            ThemeMode.LIGHT -> Configuration.UI_MODE_NIGHT_NO
            ThemeMode.DARK -> Configuration.UI_MODE_NIGHT_YES
        }
        // Everything left at 0 keeps the phone's value.
        return Configuration().apply {
            fontScale = 0f
            uiMode = night
        }
    }

    private companion object {
        const val K_MODE = "mode"
    }
}
