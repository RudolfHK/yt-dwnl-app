package io.github.rudolfhk.audiosaver

import android.content.Context
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.settings.AdvancedSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Subtitles for videos and lyrics for music: off until the user turns them on, and stored like every other setting. */
@RunWith(AndroidJUnit4::class)
class SettingsOnDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "advanced-settings-test"

    @Before @After fun clean() {
        context.deleteSharedPreferences(file)
    }

    @Test fun subtitlesAndLyricsAreOffOnANewInstall() {
        val settings = AdvancedSettings(context, file).current
        assertFalse(settings.subtitles)
        assertFalse(settings.lyrics)
        val processing = settings.processing()
        assertFalse(processing.subtitles)
        assertFalse(processing.lyrics)
        assertEquals("no captions wanted, no languages needed", emptyList<String>(), processing.subtitleLanguages)
    }

    @Test fun lyricsCanBeTurnedOnAndStayOnAfterARestart() {
        AdvancedSettings(context, file).update { it.copy(lyrics = true) }
        val reopened = AdvancedSettings(context, file)
        assertTrue(reopened.current.lyrics)
        assertFalse("the other switch stays off", reopened.current.subtitles)
        val processing = reopened.current.processing()
        assertTrue(processing.lyrics)
        assertTrue("the phone's languages pick the track", processing.subtitleLanguages.isNotEmpty())
        assertEquals(1, reopened.current.changedCount)

        reopened.reset()
        assertFalse(AdvancedSettings(context, file).current.lyrics)
    }

    @Test fun anEarlierSubtitlesChoiceIsKept() {
        context.getSharedPreferences(file, Context.MODE_PRIVATE).edit { putBoolean("subtitles", true) }
        val settings = AdvancedSettings(context, file).current
        assertTrue(settings.subtitles)
        assertFalse(settings.lyrics)
    }
}
