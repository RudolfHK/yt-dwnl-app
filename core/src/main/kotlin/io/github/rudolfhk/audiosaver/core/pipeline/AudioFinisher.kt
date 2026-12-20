package io.github.rudolfhk.audiosaver.core.pipeline

import io.github.rudolfhk.audiosaver.core.audio.AudioAnalyzer
import io.github.rudolfhk.audiosaver.core.audio.PcmDecoder
import io.github.rudolfhk.audiosaver.core.audio.PcmSink
import io.github.rudolfhk.audiosaver.core.download.TransferRate
import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import io.github.rudolfhk.audiosaver.core.engine.AudioContainer
import io.github.rudolfhk.audiosaver.core.mp3.Mp3Exporter
import io.github.rudolfhk.audiosaver.core.opus.WebmOpusRemuxer
import io.github.rudolfhk.audiosaver.core.tag.Mp4Tagger
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import io.github.rudolfhk.audiosaver.core.video.DashMp4Muxer
import io.github.rudolfhk.audiosaver.core.video.NotFragmentedException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException

/** The finished audio file, ready to be saved. */
internal data class FinishedAudio(
    val file: File,
    val extension: String,
    val mimeType: String,
    val metadata: TrackMetadata,
    /** Things that didn't go as asked but didn't cost the song, shown next to the result. */
    val warnings: List<String>,
    /** The part of the download this file holds: lyrics timings shift by its start. */
    val cut: TimeRange = TimeRange.ALL,
)

/**
 * Turns the downloaded stream into the file the user asked for: optional analysis (loudness,
 * silence), optional trim, then M4A tagging, Opus remuxing or MP3 encoding.
 *
 * Rule: post-processing never costs the song. If a step fails, the best file that can still be
 * made is saved and a warning says what was skipped.
 */
internal class AudioFinisher(private val toolkit: Toolkit, private val workDir: File) {

    suspend fun finish(
        raw: File,
        container: AudioContainer,
        metadata: TrackMetadata,
        processing: Processing,
        /** Length of the downloaded track, if known: lets slow steps report a percentage. */
        durationMs: Long? = null,
        onStep: (StepProgress) -> Unit,
    ): FinishedAudio = withContext(Dispatchers.IO) { finishHere(raw, container, metadata, processing, durationMs, onStep) }

    private suspend fun finishHere(
        raw: File,
        container: AudioContainer,
        metadata: TrackMetadata,
        processing: Processing,
        durationMs: Long?,
        onStep: (StepProgress) -> Unit,
    ): FinishedAudio {
        val warnings = mutableListOf<String>()
        val decoder = toolkit.decoder
        var range = processing.trim
        var md = metadata

        if (processing.needsAnalysis) {
            if (decoder == null) {
                warnings += "Loudness and silence trimming need an audio decoder, which isn't available."
            } else {
                onStep(StepProgress(ProcessingStep.ANALYZING))
                try {
                    val analyzer = AudioAnalyzer()
                    runInterruptible { counting(decoder, ProcessingStep.ANALYZING, durationMs, onStep).decode(raw, analyzer) }
                    currentCoroutineContext().ensureActive()
                    if (processing.trimSilence) {
                        range = range.intersect(analyzer.audibleRange()) ?: range
                    }
                    if (processing.replayGain) {
                        md = md.copy(replayGain = analyzer.replayGain(range))
                        if (md.replayGain == null) warnings += "No loudness tag: the track is silent."
                    }
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive() // an interrupted cancel surfaces as an IOException
                    warnings += "Couldn't analyse the audio (${e.message}). Saved without loudness and silence processing."
                }
            }
        }

        var format = processing.audioFormat
        if (format == AudioFormat.MP3 && decoder == null) {
            warnings += "MP3 export needs an audio decoder, which isn't available. Saved as ${container.name}."
            format = if (container == AudioContainer.WEBM_OPUS) AudioFormat.OPUS else AudioFormat.M4A
        }
        if (format == AudioFormat.OPUS && container != AudioContainer.WEBM_OPUS) {
            warnings += "This video has no Opus stream. Saved as M4A instead."
            format = AudioFormat.M4A
        }
        if (format == AudioFormat.M4A && container == AudioContainer.WEBM_OPUS) {
            warnings += "This video has no AAC stream. Saved as Opus instead."
            format = AudioFormat.OPUS
        }

        return when (format) {
            AudioFormat.MP3 -> {
                onStep(StepProgress(ProcessingStep.ENCODING_MP3, fraction = if (durationMs != null) 0f else null))
                val out = File(workDir, raw.nameWithoutExtension + ".mp3")
                try {
                    runInterruptible { Mp3Exporter.export(raw, counting(decoder!!, ProcessingStep.ENCODING_MP3, durationMs, onStep), out, md, range) }
                    currentCoroutineContext().ensureActive()
                    FinishedAudio(out, "mp3", "audio/mpeg", md, warnings, range)
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive() // an interrupted cancel surfaces as an IOException
                    warnings += "MP3 encoding failed (${e.message}). Saved in YouTube's original format instead."
                    finishOriginal(raw, container, md, range, warnings, onStep)
                }
            }
            else -> finishOriginal(raw, container, md, range, warnings, onStep)
        }
    }

    /** M4A: (trim +) tag. Opus: remux to Ogg with tags (+ trim). Untagged original as last resort. */
    private suspend fun finishOriginal(
        raw: File,
        container: AudioContainer,
        md: TrackMetadata,
        range: TimeRange,
        warnings: MutableList<String>,
        onStep: (StepProgress) -> Unit,
    ): FinishedAudio {
        if (container == AudioContainer.WEBM_OPUS) {
            onStep(StepProgress(ProcessingStep.REMUXING_OPUS))
            val out = File(workDir, raw.nameWithoutExtension + ".opus")
            return try {
                runInterruptible { WebmOpusRemuxer.remux(raw, out, md, range) }
                FinishedAudio(out, "opus", "audio/ogg", md, warnings, range)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive() // an interrupted cancel surfaces as an IOException
                warnings += "Saved as WebM without embedded tags: ${e.message}"
                FinishedAudio(raw, container.extension, container.mimeType, md, warnings)
            }
        }
        // YouTube serves M4A as fragmented DASH, which many players can't play (or show 0:00):
        // always rewrite it as a regular M4A, cut to [range] if asked.
        var source = raw
        var cut = TimeRange.ALL
        val regular = File(workDir, raw.nameWithoutExtension + ".regular.m4a")
        try {
            runInterruptible { DashMp4Muxer.trimAudio(raw, regular, range) }
            source = regular
            cut = range
        } catch (e: NotFragmentedException) {
            // Already a regular MP4: fine as it is, but it can't be cut.
            if (!range.isWholeTrack) warnings += "Couldn't cut this file (${e.message}). Saved the whole track."
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive() // an interrupted cancel surfaces as an IOException
            warnings += if (range.isWholeTrack) {
                "Saved in YouTube's streaming layout (${e.message}). Some players may not play it."
            } else {
                "Couldn't cut (${e.message}). Saved the whole track."
            }
        }
        currentCoroutineContext().ensureActive()
        val tagged = File(workDir, raw.nameWithoutExtension + ".tagged.m4a")
        return try {
            runInterruptible { Mp4Tagger.tag(source, tagged, md) }
            FinishedAudio(tagged, "m4a", container.mimeType, md, warnings, cut)
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive() // an interrupted cancel surfaces as an IOException
            warnings += "Saved without embedded tags: ${e.message}"
            FinishedAudio(source, "m4a", container.mimeType, md, warnings, cut)
        }
    }

    /**
     * The decoder, reporting how far it got: decoding paces the slow steps (MP3 encoding runs on the
     * decoded samples as they come), so decoded frames / expected frames is the step's progress.
     */
    private fun counting(decoder: PcmDecoder, step: ProcessingStep, durationMs: Long?, onStep: (StepProgress) -> Unit): PcmDecoder {
        if (durationMs == null || durationMs <= 0) return decoder
        return PcmDecoder { file, sink ->
            val rate = TransferRate()
            var lastReport = 0L
            decoder.decode(
                file,
                object : PcmSink {
                    private var channels = 1
                    private var expected = 1L
                    private var frames = 0L
                    override fun start(sampleRate: Int, channels: Int) {
                        this.channels = channels.coerceAtLeast(1)
                        expected = (durationMs * sampleRate / 1000).coerceAtLeast(1)
                        sink.start(sampleRate, channels)
                    }

                    override fun write(samples: ShortArray, count: Int) {
                        sink.write(samples, count)
                        frames += count / channels
                        val now = System.nanoTime()
                        if (now - lastReport >= REPORT_EVERY_NS) {
                            lastReport = now
                            rate.update(now, frames)
                            // Never claim 100 % before it's done (the length is YouTube's rounded figure).
                            val fraction = (frames.toDouble() / expected).toFloat().coerceIn(0f, 0.99f)
                            onStep(StepProgress(step, fraction, rate.secondsLeft(expected)))
                        }
                    }
                },
            )
        }
    }

    private companion object {
        const val REPORT_EVERY_NS = 250_000_000L
    }
}
