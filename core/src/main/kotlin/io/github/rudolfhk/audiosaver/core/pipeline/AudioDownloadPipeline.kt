package io.github.rudolfhk.audiosaver.core.pipeline

import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import io.github.rudolfhk.audiosaver.core.download.ConnectionReport
import io.github.rudolfhk.audiosaver.core.download.DownloadProgressListener
import io.github.rudolfhk.audiosaver.core.download.HttpAudioDownloader
import io.github.rudolfhk.audiosaver.core.download.TransferRate
import io.github.rudolfhk.audiosaver.core.engine.AudioContainer
import io.github.rudolfhk.audiosaver.core.engine.AudioSaveException
import io.github.rudolfhk.audiosaver.core.engine.ExtractionEngine
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.ResolvedAudio
import io.github.rudolfhk.audiosaver.core.engine.VideoStreamSource
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.subtitle.Cue
import io.github.rudolfhk.audiosaver.core.subtitle.SubtitleChooser
import io.github.rudolfhk.audiosaver.core.subtitle.SubtitleConverter
import io.github.rudolfhk.audiosaver.core.subtitle.SubtitleTrack
import io.github.rudolfhk.audiosaver.core.tag.CoverArt
import io.github.rudolfhk.audiosaver.core.tag.CoverGeometry
import io.github.rudolfhk.audiosaver.core.tag.Mp4Tagger
import io.github.rudolfhk.audiosaver.core.tag.ParsedTitle
import io.github.rudolfhk.audiosaver.core.tag.TitleParser
import io.github.rudolfhk.audiosaver.core.tag.TopicDescription
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import io.github.rudolfhk.audiosaver.core.video.DashMp4Muxer
import io.github.rudolfhk.audiosaver.core.video.MuxException
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

enum class MediaKind {
    AUDIO,
    VIDEO,

    /** A .srt that belongs next to a video. */
    SUBTITLE,

    /** A .lrc (synced lyrics) that belongs next to a song, in the song's folder. */
    LYRICS,
}

/** Where finished files go. On Android this is MediaStore (Music/ or Movies/); in tests a plain directory. */
interface AudioSink {
    /**
     * Copies [file] into permanent storage and returns what actually landed there, read back from
     * the storage itself (not just echoed from the request).
     */
    suspend fun save(
        file: File,
        displayName: String,
        mimeType: String,
        metadata: TrackMetadata,
        subfolder: String? = null,
        kind: MediaKind = MediaKind.AUDIO,
    ): SavedAudio
}

/**
 * What to save for a single video: the audio file (M4A), the video file (MP4, at [video] quality),
 * or both. With video only, the audio stream is still downloaded - it is the MP4's soundtrack - but
 * no audio file is saved. Batches from mixes/albums always use [AUDIO_ONLY].
 */
data class DownloadOptions(
    val saveAudio: Boolean = true,
    val video: VideoQuality? = null,
    val processing: Processing = Processing(),
) {
    init {
        require(saveAudio || video != null) { "Nothing to download" }
    }

    val saveVideo: Boolean get() = video != null

    companion object {
        val AUDIO_ONLY = DownloadOptions()
        fun videoOnly(quality: VideoQuality) = DownloadOptions(saveAudio = false, video = quality)
    }
}

/**
 * How the video part ended. When both files were requested, this sits next to the audio's
 * outcome (a failed video never costs the saved audio). For a video-only job a failure is
 * reported as [DownloadState.Failed] instead, like any other failed download.
 */
sealed interface VideoResult {
    data class Saved(
        val saved: SavedAudio,
        val width: Int,
        val height: Int,
        val fps: Int,
        /** With "parallel chunk downloads" on: how the connections were used and what they gained. */
        val connections: ConnectionReport? = null,
        /** The .srt saved next to the video, when subtitles were asked for and found. */
        val subtitles: SavedAudio? = null,
        /** Why no .srt was saved although subtitles were asked for. */
        val subtitleNote: String? = null,
    ) : VideoResult
    data class Failed(val reason: FailureReason, val detail: String) : VideoResult
}

/**
 * Where a track sits when it's downloaded as part of a collection. Only albums carry album fields;
 * a mix or playlist is not an album, so its tracks are tagged exactly like single downloads.
 */
data class TrackContext(
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNumber: Int? = null,
    val trackTotal: Int? = null,
    /** Sub-folder below the app's music folder, e.g. the album name. Sanitised by the pipeline. */
    val subfolder: String? = null,
) {
    companion object {
        val NONE = TrackContext()
    }
}

data class SavedAudio(
    val displayName: String,
    /** Human-readable location, e.g. "Music/MediaKeep". */
    val location: String,
    /** content:// URI on Android, file path elsewhere. */
    val uri: String,
    val mimeType: String,
    val sizeBytes: Long,
)

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Resolving(val videoId: VideoId) : DownloadState

    /**
     * [totalBytes] == null means size unknown: show an indeterminate bar, never a guessed percentage.
     * With a video, the counts cover audio + video together so one bar spans both downloads.
     */
    data class Downloading(
        val videoId: VideoId,
        val title: String,
        val bytesDownloaded: Long,
        val totalBytes: Long?,
        val withVideo: Boolean = false,
        /** Video-only job: the bytes include the soundtrack, but only an MP4 will be saved. */
        val videoOnly: Boolean = false,
        val uploader: String? = null,
        /** Current speed; null in the first second or when nothing is known yet. */
        val bytesPerSecond: Long? = null,
        /** Estimated time to finish everything still to download; null when unknown. */
        val secondsLeft: Long? = null,
        /** Parallel chunk downloads (video part, when switched on): connections and their gain. */
        val connections: ConnectionReport? = null,
    ) : DownloadState {
        val fraction: Float? get() = totalBytes?.takeIf { it > 0 }?.let { (bytesDownloaded.toDouble() / it).toFloat().coerceIn(0f, 1f) }
    }

    data class Saving(val videoId: VideoId, val title: String) : DownloadState

    /** Combining the video and audio streams into one MP4, tagging and saving it. */
    data class Merging(val videoId: VideoId, val title: String) : DownloadState

    /** A slower step after the download: analysis, MP3 encoding, Opus remuxing, or waiting for the user's tags. */
    data class Processing(
        val videoId: VideoId,
        val title: String,
        val step: ProcessingStep,
        /** 0..1 when the step can measure itself (MP3 encoding, analysis), else null. */
        val fraction: Float? = null,
        val secondsLeft: Long? = null,
    ) : DownloadState

    /**
     * [saved] is the audio file (null when only the video was requested);
     * [video] is null when no video was requested.
     */
    data class Done(
        val videoId: VideoId,
        val saved: SavedAudio?,
        val taggingWarning: String?,
        val video: VideoResult? = null,
        /** The .lrc saved next to the song, when lyrics were asked for and found. */
        val lyrics: SavedAudio? = null,
        /** Why no .lrc was saved although lyrics were asked for. */
        val lyricsNote: String? = null,
    ) : DownloadState {
        /** The .srt and .lrc saved along with the main files. */
        val sideFiles: List<SavedAudio> get() = listOfNotNull(lyrics, (video as? VideoResult.Saved)?.subtitles)
    }
    data class Failed(val videoId: VideoId, val reason: FailureReason, val detail: String) : DownloadState
    data class Cancelled(val videoId: VideoId) : DownloadState

    val isActive: Boolean get() = this is Resolving || this is Downloading || this is Saving || this is Merging || this is Processing
}

/**
 * The whole "link in, audio file out" job: resolve -> download to a temp file -> tag -> save -> verify,
 * optionally followed by the video: download -> merge with the audio -> tag -> save -> verify.
 * Phases are reported through [onState]; any failure ends in [DownloadState.Failed] with the most
 * specific reason available, cancellation in [DownloadState.Cancelled].
 */
class AudioDownloadPipeline(
    private val engine: ExtractionEngine,
    private val downloader: HttpAudioDownloader,
    private val sink: AudioSink,
    private val workDir: File,
    private val toolkit: Toolkit = Toolkit(),
) {
    private val finisher = AudioFinisher(toolkit, workDir)

    suspend fun run(
        videoId: VideoId,
        context: TrackContext = TrackContext.NONE,
        options: DownloadOptions = DownloadOptions.AUDIO_ONLY,
        onState: (DownloadState) -> Unit,
    ) {
        val raw = File(workDir, "$videoId.part")
        val muxAudio = File(workDir, "$videoId.mux.part")
        val rawVideo = File(workDir, "$videoId.video.part")
        val merged = File(workDir, "$videoId.merged.mp4")
        val processing = options.processing
        try {
            coroutineScope {
                onState(DownloadState.Resolving(videoId))
                val audio = engine.resolve(videoId)
                workDir.mkdirs()

                // Decide the video part up front, so a missing stream or a full disk is reported
                // before anything big is downloaded - and never costs the audio.
                var videoResult: VideoResult? = null
                var videoStream: VideoStreamSource? = null
                options.video?.let { quality ->
                    val (stream, problem) = videoStreamFor(audio, quality)
                    videoResult = problem ?: stream?.let { checkSpace(audio, it, options.saveAudio) }
                    if (videoResult == null) videoStream = stream
                }
                if (!options.saveAudio && videoStream == null) {
                    // Video only and it can't be made: that's simply this download failing.
                    throw (videoResult as VideoResult.Failed).let { AudioSaveException(it.reason, it.detail) }
                }

                // The audio file comes from the stream matching the chosen format; the video is
                // always merged with the AAC stream (an MP4 can't hold YouTube's WebM Opus).
                val fileSource = if (options.saveAudio && processing.audioFormat == AudioFormat.OPUS) audio.opusStream ?: audio.stream else audio.stream
                val separateMuxAudio = videoStream != null && fileSource !== audio.stream
                // One bar over everything downloaded - known only if every part's size is known.
                val parts = listOfNotNull(fileSource, audio.stream.takeIf { separateMuxAudio }, videoStream).map { it.contentLength }
                val combinedTotal = if (parts.all { it != null }) parts.sumOf { it!! } else null

                // Tags, cover art and the user's review run alongside the download.
                val proposed = metadataFor(audio, context, processing)
                val cover = if (processing.coverArt && toolkit.cropper != null) async { fetchCover(audio, withVideo = videoStream != null) } else null
                val reviewer = toolkit.reviewer?.takeIf { processing.reviewTags }
                val review = reviewer?.let { r ->
                    async {
                        // "Cancel download" in the dialog stops everything right away, not after the
                        // download has finished.
                        r.review(TagProposal(audio.title, proposed)).also { if (it == null) this@coroutineScope.cancel("Cancelled while confirming the tags") }
                    }
                }

                val withVideo = videoStream != null
                // Each part gets its own speed meter: between parts the audio is processed and saved,
                // and that pause must not drag the measured speed down.
                fun progress(offset: Long, connections: () -> ConnectionReport? = { null }) = ThrottledProgress { done, total, rate ->
                    // A single file: whatever the server says (Content-Length) beats nothing. With
                    // several, only a total covering all of them is honest, else indeterminate.
                    val shownTotal = if (!withVideo && !separateMuxAudio) total ?: combinedTotal else combinedTotal
                    rate.update(System.nanoTime(), offset + done)
                    onState(
                        DownloadState.Downloading(
                            videoId, audio.title, offset + done, shownTotal,
                            withVideo = withVideo, videoOnly = !options.saveAudio, uploader = proposed.artist,
                            bytesPerSecond = rate.perSecond, secondsLeft = rate.secondsLeft(shownTotal),
                            connections = connections(),
                        ),
                    )
                }
                val first = progress(0)
                downloader.download(fileSource, raw, listener = first::report)
                first.flush()
                var downloaded = raw.length()

                // Wait for the user's tags (if asked) and the cover before writing any tags.
                var metadata = proposed
                if (review != null) {
                    if (!review.isCompleted) onState(DownloadState.Processing(videoId, proposed.title, ProcessingStep.WAITING_FOR_TAGS))
                    metadata = review.await() ?: throw CancellationException("Cancelled while confirming the tags")
                }
                val covers = cover?.await()
                metadata = metadata.copy(cover = covers?.square)
                val coverWarning = covers?.warning

                var saved: SavedAudio? = null
                var lyrics: SavedAudio? = null
                var lyricsNote: String? = null
                var warnings: List<String> = listOfNotNull(coverWarning)
                // Captions are fetched at most once, also when the video and the song both want them.
                val captions = CaptionLoader(audio, processing.subtitleLanguages)
                if (options.saveAudio) {
                    val finished = finisher.finish(raw, fileSource.container, metadata, processing, audio.durationSeconds?.times(1000)) { p ->
                        onState(DownloadState.Processing(videoId, metadata.title, p.step, p.fraction, p.secondsLeft))
                    }
                    onState(DownloadState.Saving(videoId, metadata.title))
                    val fileName = FileNames.forTrack(metadata.artist, metadata.title, finished.extension, context.trackNumber)
                    val subfolder = context.subfolder?.let(FileNames::forFolder)
                    val song = saveVerified(finished.file, fileName, finished.mimeType, finished.metadata, subfolder, MediaKind.AUDIO)
                    saved = song
                    warnings = warnings + finished.warnings
                    if (processing.lyrics) {
                        val (file, note) = saveLyrics(videoId, song, captions.get(), finished.cut, finished.metadata, subfolder)
                        lyrics = file
                        lyricsNote = note
                    }
                }

                val video = videoStream
                if (video != null) {
                    videoResult = try {
                        val audioForVideo = if (separateMuxAudio) {
                            val p = progress(downloaded)
                            downloader.download(audio.stream, muxAudio, listener = p::report)
                            p.flush()
                            downloaded += muxAudio.length()
                            muxAudio
                        } else {
                            raw
                        }
                        // With parallel chunks on, the downloader says how many connections it uses and
                        // what they gain; that goes into the progress and the result.
                        var connectionReport: ConnectionReport? = null
                        val videoProgress = progress(downloaded) { connectionReport }
                        downloader.download(
                            video, rawVideo, processing.videoConnections,
                            object : DownloadProgressListener {
                                override fun onProgress(bytesDownloaded: Long, totalBytes: Long?) = videoProgress.report(bytesDownloaded, totalBytes)
                                override fun onConnections(report: ConnectionReport) {
                                    connectionReport = report
                                }
                            },
                        )
                        videoProgress.flush()
                        onState(DownloadState.Merging(videoId, metadata.title))
                        // Videos get the thumbnail in its own 16:9 shape, songs the square.
                        val savedVideo = saveVideo(metadata.copy(replayGain = null, cover = covers?.picture ?: metadata.cover), video, audioForVideo, rawVideo, merged)
                            .copy(connections = connectionReport)
                        if (processing.subtitles) withSubtitles(videoId, savedVideo, captions.get(), metadata) else savedVideo
                    } catch (e: Exception) {
                        if (e is CancellationException || !currentCoroutineContext().isActive) throw e
                        // The audio is already saved: report the video's own failure next to it.
                        VideoResult.Failed(
                            (e as? AudioSaveException)?.reason ?: FailureReason.UNKNOWN,
                            (e as? AudioSaveException)?.detail ?: "${e::class.java.simpleName}: ${e.message}",
                        )
                    }
                }
                val result = videoResult
                if (!options.saveAudio && result is VideoResult.Failed) throw AudioSaveException(result.reason, result.detail)
                onState(DownloadState.Done(videoId, saved, warnings.joinToString("\n").ifEmpty { null }, result, lyrics, lyricsNote))
            }
        } catch (e: Exception) {
            // Blocking I/O aborted by cancellation surfaces as an IOException, not a CancellationException.
            if (e is CancellationException || !currentCoroutineContext().isActive) {
                onState(DownloadState.Cancelled(videoId))
                throw e as? CancellationException ?: CancellationException("Cancelled").apply { initCause(e) }
            }
            onState(
                if (e is AudioSaveException) {
                    DownloadState.Failed(videoId, e.reason, e.detail)
                } else {
                    DownloadState.Failed(videoId, FailureReason.UNKNOWN, "${e::class.java.simpleName}: ${e.message}")
                },
            )
        } finally {
            listOf(raw, muxAudio, rawVideo, merged).forEach(File::delete)
            workDir.listFiles { f -> f.name.startsWith("$videoId.") }?.forEach(File::delete)
        }
    }

    private class Covers(val square: CoverArt?, val picture: CoverArt?, val warning: String?)

    /**
     * Square cover for the song, 16:9 for the video, or a warning saying why there's none. Never
     * fails the download. YouTube lists a "maxres" image for videos that don't have one (HTTP 404),
     * so the next-largest thumbnails are tried before giving up.
     */
    private suspend fun fetchCover(audio: ResolvedAudio, withVideo: Boolean): Covers {
        val candidates = CoverGeometry.byPreference(audio.thumbnails).take(COVER_ATTEMPTS)
        if (candidates.isEmpty()) return Covers(null, null, null)
        var problem = ""
        for (thumbnail in candidates) {
            val bytes = try {
                downloader.fetchBytes(thumbnail.url)
            } catch (e: AudioSaveException) {
                problem = e.detail
                continue
            }
            val cropper = toolkit.cropper
            val square = withContext(Dispatchers.Default) { cropper?.cropSquare(bytes, COVER_SIZE) }
            if (square == null) {
                problem = "the thumbnail couldn't be decoded."
                continue
            }
            val picture = if (withVideo) withContext(Dispatchers.Default) { cropper?.cropPicture(bytes, VIDEO_COVER_WIDTH) } else null
            return Covers(square, picture, null)
        }
        return Covers(null, null, "No cover art: $problem")
    }

    private fun videoStreamFor(audio: ResolvedAudio, quality: VideoQuality): Pair<VideoStreamSource?, VideoResult.Failed?> {
        if (audio.stream.container != AudioContainer.M4A) {
            return null to VideoResult.Failed(
                FailureReason.NO_VIDEO_STREAM, // the audio is there, only not in a form an MP4 can hold
                "An MP4 needs the AAC (M4A) audio stream, and this video only offers ${audio.stream.container.extension}.",
            )
        }
        val stream = quality.pick(audio.videoStreams)
            ?: return null to VideoResult.Failed(
                FailureReason.NO_VIDEO_STREAM,
                "YouTube offered ${audio.videoStreams.size} video stream(s), none of them H.264 in MP4.",
            )
        return stream to null
    }

    /**
     * Peak use in the work folder: raw audio + raw video + merged file. The video's size is known
     * before downloading, so a full disk is reported before wasting data.
     */
    private fun checkSpace(audio: ResolvedAudio, video: VideoStreamSource, savesAudio: Boolean): VideoResult.Failed? {
        val videoBytes = video.contentLength ?: return null
        val needed = (2 * videoBytes + 2 * (audio.stream.contentLength ?: 0)) * 11 / 10 + 20L * 1024 * 1024
        val free = workDir.usableSpace
        if (free <= 0 || free >= needed) return null
        return VideoResult.Failed(
            FailureReason.STORAGE,
            "Not enough free space for the ${video.height}p video: it needs about ${needed / 1_000_000} MB while working, " +
                "${free / 1_000_000} MB are free." + if (savesAudio) " The audio was still saved." else "",
        )
    }

    private suspend fun saveVideo(
        metadata: TrackMetadata,
        stream: VideoStreamSource,
        rawAudio: File,
        rawVideo: File,
        merged: File,
    ): VideoResult.Saved {
        // The tags are written while merging: adding them afterwards copies the whole video once more.
        val tags = Mp4Tagger.userData(metadata)
        try {
            runInterruptible(Dispatchers.IO) { DashMp4Muxer.mux(rawVideo, rawAudio, merged, tags) }
        } catch (e: MuxException) {
            throw AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Couldn't merge video and audio: ${e.message}", e)
        } catch (e: IOException) {
            if (!currentCoroutineContext().isActive) throw e // interrupted by a cancel
            throw AudioSaveException(FailureReason.STORAGE, "Couldn't write the merged video: ${e.message}", e)
        }
        withContext(Dispatchers.IO) { rawVideo.delete() }
        val name = FileNames.forTrack(metadata.artist, metadata.title, "mp4")
        val saved = saveVerified(merged, name, VIDEO_MIME, metadata, null, MediaKind.VIDEO)
        return VideoResult.Saved(saved, stream.width, stream.height, stream.fps)
    }

    private suspend fun saveVerified(
        file: File,
        displayName: String,
        mimeType: String,
        metadata: TrackMetadata,
        subfolder: String?,
        kind: MediaKind,
    ): SavedAudio {
        val saved = try {
            sink.save(file, displayName, mimeType, metadata, subfolder, kind)
        } catch (e: IOException) {
            throw AudioSaveException(FailureReason.STORAGE, e.message ?: e::class.java.simpleName, e)
        } catch (e: SecurityException) {
            throw AudioSaveException(FailureReason.STORAGE, e.message ?: "Permission denied", e)
        }
        verify(saved, expectedSize = file.length())
        return saved
    }

    /** The captions chosen for this video, or why there are none. */
    private sealed interface Captions {
        class Found(val track: SubtitleTrack, val cues: List<Cue>) : Captions
        /** [failed]: there are captions, but loading them went wrong. */
        class Missing(val reason: String, val failed: Boolean = false) : Captions
    }

    /** Fetches and parses the best caption track on first use and keeps the answer. */
    private inner class CaptionLoader(private val audio: ResolvedAudio, private val languages: List<String>) {
        private var result: Captions? = null

        suspend fun get(): Captions = result ?: load().also { result = it }

        private suspend fun load(): Captions {
            val track = SubtitleChooser.choose(audio.subtitles, languages)
                ?: return Captions.Missing("This video has no subtitles.")
            return try {
                val text = downloader.fetchBytes(track.url, maxBytes = MAX_SUBTITLE_BYTES).toString(Charsets.UTF_8)
                val cues = withContext(Dispatchers.Default) { SubtitleConverter.parse(text, track.format) }
                if (cues.isEmpty()) Captions.Missing("YouTube sent the ${track.languageCode} subtitles without any text.") else Captions.Found(track, cues)
            } catch (e: Exception) {
                if (e is CancellationException || !currentCoroutineContext().isActive) throw e
                Captions.Missing((e as? AudioSaveException)?.detail ?: "${e::class.java.simpleName}: ${e.message}", failed = true)
            }
        }
    }

    /**
     * Saves the best caption track as "<video name>.<language>.srt" next to the video, so players
     * pick it up. Best effort: a missing or broken caption never costs the saved video.
     */
    private suspend fun withSubtitles(videoId: VideoId, video: VideoResult.Saved, captions: Captions, metadata: TrackMetadata): VideoResult.Saved {
        val found = when (captions) {
            is Captions.Missing -> return video.copy(subtitleNote = if (captions.failed) "Subtitles not saved: ${captions.reason}" else captions.reason)
            is Captions.Found -> captions
        }
        return try {
            val file = File(workDir, "$videoId.srt")
            withContext(Dispatchers.IO) {
                // With a byte order mark: TVs and older players then read accents and other scripts right.
                file.writeBytes(UTF8_BOM + SubtitleConverter.toSrt(found.cues).toByteArray(Charsets.UTF_8))
            }
            val language = found.track.languageCode.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "und" }
            val name = video.saved.displayName.substringBeforeLast('.') + ".$language.srt"
            video.copy(subtitles = saveVerified(file, name, SRT_MIME, metadata, null, MediaKind.SUBTITLE))
        } catch (e: Exception) {
            if (e is CancellationException || !currentCoroutineContext().isActive) throw e
            video.copy(subtitleNote = "Subtitles not saved: " + ((e as? AudioSaveException)?.detail ?: "${e::class.java.simpleName}: ${e.message}"))
        }
    }

    /**
     * Saves the captions as "<song name>.lrc" in the song's folder: music players show synced
     * lyrics from a .lrc with exactly the song's name. Timings follow the cut the song got (manual
     * trim or trimmed silence). Best effort, like subtitles: it never costs the song.
     */
    private suspend fun saveLyrics(videoId: VideoId, song: SavedAudio, captions: Captions, cut: TimeRange, metadata: TrackMetadata, subfolder: String?): Pair<SavedAudio?, String?> {
        val found = when (captions) {
            is Captions.Missing -> return null to if (captions.failed) "Lyrics not saved: ${captions.reason}" else "No lyrics. ${captions.reason}"
            is Captions.Found -> captions
        }
        val text = SubtitleConverter.toLrc(SubtitleConverter.cut(found.cues, cut), metadata.title, metadata.artist)
        if (text.lines().none { LRC_LINE.matches(it) }) return null to "No lyrics. The subtitles have no words in this part of the song."
        return try {
            val file = File(workDir, "$videoId.lrc")
            withContext(Dispatchers.IO) { file.writeText(text, Charsets.UTF_8) }
            val name = song.displayName.substringBeforeLast('.') + ".lrc"
            saveVerified(file, name, LRC_MIME, metadata, subfolder, MediaKind.LYRICS) to null
        } catch (e: Exception) {
            if (e is CancellationException || !currentCoroutineContext().isActive) throw e
            null to "Lyrics not saved: " + ((e as? AudioSaveException)?.detail ?: "${e::class.java.simpleName}: ${e.message}")
        }
    }

    private fun metadataFor(audio: ResolvedAudio, context: TrackContext, processing: Processing): TrackMetadata {
        val (artist, title) = if (processing.smartTitles) {
            TitleParser.parse(audio.title, audio.channel ?: audio.uploader)
        } else {
            ParsedTitle(audio.uploader, audio.title)
        }
        // Label uploads ("Artist - Topic") describe the release: album, label, release date.
        val topic = TopicDescription.parse(audio.description)
        return TrackMetadata(
            title = title,
            artist = artist,
            year = topic?.year ?: audio.uploadYear,
            comment = audio.videoId.watchUrl,
            album = context.album ?: topic?.album,
            albumArtist = context.albumArtist,
            trackNumber = context.trackNumber,
            trackTotal = context.trackTotal,
            releaseDate = topic?.releaseDate,
            label = topic?.label,
            copyright = topic?.copyright,
        )
    }

    /** Never report success on the strength of "no exception was thrown". */
    private fun verify(saved: SavedAudio, expectedSize: Long) {
        if (saved.sizeBytes <= 0L) {
            throw AudioSaveException(FailureReason.STORAGE, "The saved file is empty (${saved.uri})")
        }
        if (saved.sizeBytes != expectedSize) {
            throw AudioSaveException(
                FailureReason.STORAGE,
                "The saved file has ${saved.sizeBytes} bytes, expected $expectedSize (${saved.uri})",
            )
        }
    }

    companion object {
        const val VIDEO_MIME = "video/mp4"
        const val SRT_MIME = "application/x-subrip"
        /** What MediaStore knows .lrc files as (Android 11+ keeps them next to songs). */
        const val LRC_MIME = "application/lrc"
        private val LRC_LINE = Regex("""^\[\d{2,}:\d{2}\.\d{2}].+""")
        private const val MAX_SUBTITLE_BYTES = 4 * 1024 * 1024
        private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        private const val COVER_SIZE = 720
        private const val VIDEO_COVER_WIDTH = 1280
        private const val COVER_ATTEMPTS = 3
    }

    /** Reports at most every 1% / 200 ms so the UI and notification aren't flooded. */
    private class ThrottledProgress(private val emit: (Long, Long?, TransferRate) -> Unit) {
        private val rate = TransferRate()
        private var lastEmitAt = 0L
        private var lastPermille = -1L
        private var last: Pair<Long, Long?> = 0L to null

        fun report(done: Long, total: Long?) {
            last = done to total
            val now = System.nanoTime()
            val permille = total?.let { if (it > 0) done * 1000 / it else 0 }
            val stepReached = permille != null && permille / 10 != lastPermille / 10
            if (stepReached || now - lastEmitAt > 200_000_000L || done == total) {
                lastEmitAt = now
                lastPermille = permille ?: lastPermille
                emit(done, total, rate)
            }
        }

        fun flush() = emit(last.first, last.second, rate)
    }
}

object FileNames {
    private val ILLEGAL = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
    private val WHITESPACE = Regex("""\s+""")
    private const val MAX_BASE_LENGTH = 120

    /**
     * File names hold at most 255 bytes, and many scripts need 2 to 4 per letter. This leaves room
     * for the extension, a " (12)" after a name clash and ".zh-Hant-TW.srt" next to a video.
     */
    private const val MAX_BASE_BYTES = 225

    /** "Artist - Title.m4a", or "03 - Title.m4a" inside an album folder. */
    fun forTrack(artist: String?, title: String, extension: String, trackNumber: Int? = null): String {
        val base = if (trackNumber != null) {
            // Plain digits: with the phone's locale, Arabic or Persian phones would get "٠٣".
            "%02d - %s".format(Locale.ROOT, trackNumber, title)
        } else {
            listOfNotNull(artist?.takeIf { it.isNotBlank() && !title.contains(it, ignoreCase = true) }, title)
                .joinToString(" - ")
        }
        return clean(base, "audio") + "." + extension
    }

    fun forFolder(name: String): String = clean(name, "Untitled")

    private fun clean(base: String, fallback: String): String =
        ILLEGAL.replace(base, "_").replace(WHITESPACE, " ").trim().trim('.').ifEmpty { fallback }
            .fitting().trimEnd()

    /** The start that fits both limits. Never half an emoji: a lone surrogate isn't valid text and ends up as "?" in the name. */
    private fun String.fitting(): String {
        var end = 0
        var bytes = 0
        while (end < length) {
            val codePoint = codePointAt(end)
            bytes += when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            val next = end + Character.charCount(codePoint)
            if (next > MAX_BASE_LENGTH || bytes > MAX_BASE_BYTES) break
            end = next
        }
        return substring(0, end)
    }
}
