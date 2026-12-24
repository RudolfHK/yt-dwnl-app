package io.github.rudolfhk.audiosaver.core.history

import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadOptions
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import kotlinx.serialization.Serializable

enum class HistoryStatus {
    /** Everything that was asked for was saved. */
    SAVED,

    /** Audio and video were asked for; the audio was saved, the video failed. */
    PARTIAL,
    FAILED,
}

/** One finished download - a single link, or one song of a mix/album batch. */
@Serializable
data class HistoryEntry(
    val timeMillis: Long,
    val videoId: String,
    val title: String,
    val artist: String? = null,
    /** The mix/album/playlist the song was downloaded from, if any. */
    val collection: String? = null,
    /** Null when no audio file was requested. */
    val audio: FileOutcome? = null,
    /** Null when no video file was requested. */
    val video: FileOutcome? = null,
    /** The video quality that was asked for, so "Retry" can ask for the same again. */
    val videoQuality: String? = null,
    /** Saved along with the audio or video: the .lrc next to the song, the .srt next to the video. */
    val sideFiles: List<SavedFile> = emptyList(),
) {
    val status: HistoryStatus
        get() {
            val outcomes = listOfNotNull(audio, video)
            return when {
                outcomes.isNotEmpty() && outcomes.all { it.saved != null } -> HistoryStatus.SAVED
                outcomes.any { it.saved != null } -> HistoryStatus.PARTIAL
                else -> HistoryStatus.FAILED
            }
        }

    val watchUrl: String get() = "https://www.youtube.com/watch?v=$videoId"
    val requestedQuality: VideoQuality? get() = videoQuality?.let(VideoQuality::fromName)
}

/** What happened to one requested file: saved (with where) or failed (with why). */
@Serializable
data class FileOutcome(
    val saved: SavedFile? = null,
    /** [FailureReason] name, stored as text so renaming a reason never breaks old entries. */
    val failureReason: String? = null,
    val failureDetail: String? = null,
) {
    val reason: FailureReason?
        get() = failureReason?.let { name -> FailureReason.entries.firstOrNull { it.name == name } ?: FailureReason.UNKNOWN }

    companion object {
        fun saved(saved: SavedAudio, quality: String? = null) = FileOutcome(saved = SavedFile.of(saved, quality))
        fun failed(reason: FailureReason, detail: String) = FileOutcome(failureReason = reason.name, failureDetail = detail)
    }
}

@Serializable
data class SavedFile(
    val name: String,
    val location: String,
    val uri: String,
    val mimeType: String,
    val sizeBytes: Long,
    /** e.g. "720p" for videos. */
    val quality: String? = null,
) {
    fun toSavedAudio() = SavedAudio(name, location, uri, mimeType, sizeBytes)

    companion object {
        fun of(saved: SavedAudio, quality: String?) =
            SavedFile(saved.displayName, saved.location, saved.uri, saved.mimeType, saved.sizeBytes, quality)
    }
}

internal fun VideoId.historyTitleFallback() = "Video $value"

/** What kind of file this is, for people: "MP3", "M4A", "Opus", "Video 720p". */
val SavedFile.typeLabel: String
    get() = when {
        mimeType.startsWith("video/") || name.endsWith(".mp4", ignoreCase = true) ->
            listOfNotNull("Video", quality).joinToString(" ")
        mimeType == "audio/mpeg" || name.endsWith(".mp3", ignoreCase = true) -> "MP3"
        mimeType == "audio/mp4" || name.endsWith(".m4a", ignoreCase = true) -> "M4A"
        mimeType == "audio/ogg" || name.endsWith(".opus", ignoreCase = true) -> "Opus"
        mimeType == "audio/webm" || name.endsWith(".webm", ignoreCase = true) -> "WebM audio"
        else -> name.substringAfterLast('.', "file").uppercase()
    }

/** The files this download saved (audio first); empty when nothing was saved. */
val HistoryEntry.savedFiles: List<SavedFile> get() = listOfNotNull(audio?.saved, video?.saved)

/** [savedFiles] plus the .lrc and .srt that came with them: what "delete the files too" deletes. */
val HistoryEntry.allFiles: List<SavedFile> get() = savedFiles + sideFiles

/** "MP3 + Video 720p", or null when nothing was saved. */
val HistoryEntry.savedSummary: String?
    get() = savedFiles.map { it.typeLabel }.distinct().joinToString(" + ").ifEmpty { null }

/**
 * What "Retry" asks for: the formats that failed - for a partly saved entry (audio saved, video
 * failed) only the video, so the audio isn't saved a second time. Everything requested otherwise.
 */
fun HistoryEntry.retryOptions(): DownloadOptions {
    val audioFailed = audio?.let { it.saved == null } == true
    val videoFailed = video?.let { it.saved == null } == true
    val quality = requestedQuality ?: VideoQuality.BEST
    return if (audioFailed || videoFailed) {
        DownloadOptions(saveAudio = audioFailed, video = quality.takeIf { videoFailed })
    } else {
        DownloadOptions(saveAudio = audio != null || video == null, video = quality.takeIf { video != null })
    }
}

/**
 * Entries whose title, artist, list, file name or video id contain every word of [query], in any
 * order. Case and accents don't matter: "beyonce halo" finds "Beyoncé - Halo". Blank: all of them.
 * For a search box, keep one [HistorySearch] per history instead: it prepares the texts only once.
 */
fun List<HistoryEntry>.search(query: String): List<HistoryEntry> = HistorySearch(this).find(query)

/**
 * Searches one version of the history. The searchable text of every entry is prepared on the first
 * search and reused, so a keystroke only compares strings (it runs on the main thread).
 */
class HistorySearch(private val entries: List<HistoryEntry>) {
    private val haystacks: List<String> by lazy(LazyThreadSafetyMode.NONE) {
        entries.map { entry ->
            searchable(listOfNotNull(entry.title, entry.artist, entry.collection, entry.videoId).plus(entry.savedFiles.map { it.name }).joinToString(" "))
        }
    }

    fun find(query: String): List<HistoryEntry> {
        val words = searchable(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return entries
        return entries.filterIndexed { index, _ -> words.all { it in haystacks[index] } }
    }
}

private val COMBINING_MARKS = Regex("""\p{M}+""")
private val WHITESPACE = Regex("""\s+""")

private fun searchable(text: String): String {
    // Plain ASCII has no accents to remove: skip the (slow) Unicode decomposition.
    val folded = if (text.all { it < '\u0080' }) {
        text
    } else {
        COMBINING_MARKS.replace(java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD), "")
    }
    return WHITESPACE.replace(folded.lowercase(java.util.Locale.ROOT), " ").trim()
}
