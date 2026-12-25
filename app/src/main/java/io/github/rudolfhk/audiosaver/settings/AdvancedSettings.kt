package io.github.rudolfhk.audiosaver.settings

import android.content.Context
import android.os.LocaleList
import androidx.core.content.edit
import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import io.github.rudolfhk.audiosaver.core.pipeline.AudioFormat
import io.github.rudolfhk.audiosaver.core.pipeline.Processing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Everything on the "Advanced settings" screen. Defaults are what a new install gets. */
data class Settings(
    /** Opus: YouTube's best audio, not re-encoded, so it's ready right after the download. */
    val audioFormat: AudioFormat = AudioFormat.OPUS,
    val coverArt: Boolean = true,
    val smartTitles: Boolean = true,
    val replayGain: Boolean = false,
    val trimSilence: Boolean = false,
    /** Shows start/end fields for single links. */
    val manualTrim: Boolean = false,
    val reviewTags: Boolean = false,
    val onlyNewSongs: Boolean = true,
    val parallelChunks: Boolean = false,
    val updateCheck: Boolean = true,
    /** Installs a new release in the background (on Wi-Fi, while the app is closed). Needs [updateCheck]. Off by default. */
    val autoInstall: Boolean = false,
    /** Saves a .srt next to each downloaded video. Off by default. */
    val subtitles: Boolean = false,
    /** Saves the captions as synced lyrics (.lrc) next to each downloaded song. Off by default. */
    val lyrics: Boolean = false,
    /** Sharing a link opens the small "save" sheet instead of the whole app. */
    val quickShare: Boolean = true,
) {
    /** How many settings differ from the defaults (badge in the side menu). */
    val changedCount: Int
        get() {
            val d = Settings()
            return listOf(
                audioFormat != d.audioFormat, coverArt != d.coverArt, smartTitles != d.smartTitles,
                replayGain != d.replayGain, trimSilence != d.trimSilence, manualTrim != d.manualTrim,
                reviewTags != d.reviewTags, onlyNewSongs != d.onlyNewSongs, parallelChunks != d.parallelChunks,
                updateCheck != d.updateCheck, autoInstall != d.autoInstall, subtitles != d.subtitles, lyrics != d.lyrics,
                quickShare != d.quickShare,
            ).count { it }
        }

    /** Both switches it needs are on. */
    val installsAutomatically: Boolean get() = updateCheck && autoInstall

    /** What the pipeline does for a single link; [trim] comes from the start/end fields. */
    fun processing(trim: TimeRange = TimeRange.ALL) = Processing(
        audioFormat = audioFormat,
        coverArt = coverArt,
        smartTitles = smartTitles,
        replayGain = replayGain,
        trimSilence = trimSilence,
        trim = if (manualTrim) trim else TimeRange.ALL,
        reviewTags = reviewTags,
        parallelChunks = parallelChunks,
        subtitles = subtitles,
        lyrics = lyrics,
        subtitleLanguages = if (subtitles || lyrics) phoneLanguages() else emptyList(),
    )
}

/** The phone's languages, best first ("de-DE", "en-US"), for choosing a caption track. */
private fun phoneLanguages(): List<String> {
    val locales = LocaleList.getDefault()
    return (0 until locales.size()).map { locales[it].toLanguageTag() }
}

/**
 * Persists [Settings] in SharedPreferences and publishes changes. One instance per process.
 * [fileName] is only changed by tests, so they never touch the user's settings.
 */
class AdvancedSettings(context: Context, fileName: String = "advanced") {
    private val prefs = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
    private val defaults = Settings()

    init {
        migrate()
    }

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    val current: Settings get() = _settings.value

    fun update(change: (Settings) -> Settings) {
        val next = change(_settings.value)
        _settings.value = next
        prefs.edit {
            putString(K_FORMAT, next.audioFormat.name)
            putBoolean(K_COVER, next.coverArt)
            putBoolean(K_TITLES, next.smartTitles)
            putBoolean(K_GAIN, next.replayGain)
            putBoolean(K_SILENCE, next.trimSilence)
            putBoolean(K_TRIM, next.manualTrim)
            putBoolean(K_REVIEW, next.reviewTags)
            putBoolean(K_ONLY_NEW, next.onlyNewSongs)
            putBoolean(K_PARALLEL, next.parallelChunks)
            putBoolean(K_UPDATES, next.updateCheck)
            putBoolean(K_AUTO_INSTALL, next.autoInstall)
            putBoolean(K_SUBTITLES, next.subtitles)
            putBoolean(K_LYRICS, next.lyrics)
            putBoolean(K_QUICK_SHARE, next.quickShare)
        }
    }

    fun reset() = update { Settings() }

    /**
     * Every key is stored on any change, so a stored format usually just means "whatever the default
     * was then". Version 2 made MP3 the default (M4A moved to it). Version 3 makes Opus the default:
     * MP3 moves to it once. M4A stored after version 2 was a real choice and is kept.
     */
    private fun migrate() {
        val from = prefs.getInt(K_SCHEMA, 1)
        if (from >= SCHEMA) return
        val stored: String? = prefs.getString(K_FORMAT, null)
        prefs.edit {
            if (stored == AudioFormat.MP3.name || (from < 2 && stored == AudioFormat.M4A.name)) remove(K_FORMAT)
            putInt(K_SCHEMA, SCHEMA)
        }
    }

    private fun read() = Settings(
        audioFormat = prefs.getString(K_FORMAT, null)?.let { name -> AudioFormat.entries.firstOrNull { it.name == name } }
            ?: defaults.audioFormat,
        coverArt = prefs.getBoolean(K_COVER, defaults.coverArt),
        smartTitles = prefs.getBoolean(K_TITLES, defaults.smartTitles),
        replayGain = prefs.getBoolean(K_GAIN, defaults.replayGain),
        trimSilence = prefs.getBoolean(K_SILENCE, defaults.trimSilence),
        manualTrim = prefs.getBoolean(K_TRIM, defaults.manualTrim),
        reviewTags = prefs.getBoolean(K_REVIEW, defaults.reviewTags),
        onlyNewSongs = prefs.getBoolean(K_ONLY_NEW, defaults.onlyNewSongs),
        parallelChunks = prefs.getBoolean(K_PARALLEL, defaults.parallelChunks),
        updateCheck = prefs.getBoolean(K_UPDATES, defaults.updateCheck),
        autoInstall = prefs.getBoolean(K_AUTO_INSTALL, defaults.autoInstall),
        subtitles = prefs.getBoolean(K_SUBTITLES, defaults.subtitles),
        lyrics = prefs.getBoolean(K_LYRICS, defaults.lyrics),
        quickShare = prefs.getBoolean(K_QUICK_SHARE, defaults.quickShare),
    )

    private companion object {
        const val K_FORMAT = "audio_format"
        const val K_COVER = "cover_art"
        const val K_TITLES = "smart_titles"
        const val K_GAIN = "replay_gain"
        const val K_SILENCE = "trim_silence"
        const val K_TRIM = "manual_trim"
        const val K_REVIEW = "review_tags"
        const val K_ONLY_NEW = "only_new_songs"
        const val K_PARALLEL = "parallel_chunks"
        const val K_UPDATES = "update_check"
        const val K_AUTO_INSTALL = "auto_install"
        const val K_SUBTITLES = "subtitles"
        const val K_LYRICS = "lyrics"
        const val K_QUICK_SHARE = "quick_share"
        const val K_SCHEMA = "schema"
        const val SCHEMA = 3
    }
}
