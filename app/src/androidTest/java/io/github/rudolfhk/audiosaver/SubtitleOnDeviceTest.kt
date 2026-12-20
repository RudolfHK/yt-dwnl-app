package io.github.rudolfhk.audiosaver

import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.core.pipeline.AudioDownloadPipeline
import io.github.rudolfhk.audiosaver.core.pipeline.MediaKind
import io.github.rudolfhk.audiosaver.core.subtitle.Cue
import io.github.rudolfhk.audiosaver.core.subtitle.SubtitleConverter
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import io.github.rudolfhk.audiosaver.download.MediaStoreAudioSink
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The question behind "Save subtitles": does Android let an app without storage permission put a
 * .srt into Movies/MediaKeep, next to the video, where players look for it? Answered on real
 * systems in CI (Dec 2026): Android 11+ yes (API 35), Android 10 no (API 29: "allowed directories
 * are Download, Documents"), so there the sink uses Download/MediaKeep. The same question for a
 * .lrc next to the songs in Music/MediaKeep ("Lyrics for music").
 */
@RunWith(AndroidJUnit4::class)
class SubtitleOnDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val work = File(context.cacheDir, "subtitle-test").apply { deleteRecursively(); mkdirs() }
    private val saved = mutableListOf<Uri>()
    private val metadata = TrackMetadata("Subtitle Test", "Media Keep Tests", 2026, null)

    @After fun cleanUp() {
        saved.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        work.deleteRecursively()
    }

    @Test fun srtLandsNextToTheVideos() = runBlocking {
        val srt = File(work, "t.srt").apply {
            writeText(SubtitleConverter.toSrt(listOf(Cue(500, 2000, "Grüße ♪"), Cue(2000, 3000, "second"))), Charsets.UTF_8)
        }
        val result = MediaStoreAudioSink(context).save(
            srt, "Media Keep subtitle test.en.srt", AudioDownloadPipeline.SRT_MIME, metadata, null, MediaKind.SUBTITLE,
        )
        saved += Uri.parse(result.uri)
        val expected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStoreAudioSink.VIDEO_RELATIVE_PATH
        } else {
            MediaStoreAudioSink.SUBTITLE_FALLBACK_PATH
        }
        assertEquals("API ${Build.VERSION.SDK_INT}: where the .srt landed", expected, result.location)
        assertEquals("Media Keep subtitle test.en.srt", result.displayName)
        assertEquals(srt.length(), result.sizeBytes)
        val back = context.contentResolver.openInputStream(Uri.parse(result.uri))!!.use { it.readBytes() }
        assertEquals(srt.readText(Charsets.UTF_8), back.toString(Charsets.UTF_8))
    }

    @Test fun lrcLandsNextToTheSongs() = runBlocking {
        val lrc = File(work, "t.lrc").apply {
            writeText(SubtitleConverter.toLrc(listOf(Cue(500, 2000, "Grüße ♪"), Cue(2000, 3000, "second")), "Subtitle Test", null), Charsets.UTF_8)
        }
        val result = MediaStoreAudioSink(context).save(
            lrc, "Media Keep lyrics test.lrc", AudioDownloadPipeline.LRC_MIME, metadata, "Lyrics Album", MediaKind.LYRICS,
        )
        saved += Uri.parse(result.uri)
        val expected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStoreAudioSink.RELATIVE_PATH + "/Lyrics Album"
        } else {
            MediaStoreAudioSink.SUBTITLE_FALLBACK_PATH
        }
        assertEquals("API ${Build.VERSION.SDK_INT}: where the .lrc landed", expected, result.location)
        assertEquals("Media Keep lyrics test.lrc", result.displayName)
        val back = context.contentResolver.openInputStream(Uri.parse(result.uri))!!.use { it.readBytes() }
        assertEquals(lrc.readText(Charsets.UTF_8), back.toString(Charsets.UTF_8))
    }
}
