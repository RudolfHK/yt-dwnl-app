package io.github.rudolfhk.audiosaver

import android.content.Context
import androidx.activity.ComponentActivity

/** A screen in the look chosen in the side menu, on Android 10 and 11 too (newer ones see to it themselves). */
abstract class ThemedActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        newBase.audioSaverApp.theme.override()?.let(::applyOverrideConfiguration)
    }
}
