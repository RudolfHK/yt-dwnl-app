package io.github.rudolfhk.audiosaver

import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.core.download.HttpAudioDownloader
import io.github.rudolfhk.audiosaver.core.engine.AudioContainer
import io.github.rudolfhk.audiosaver.core.engine.AudioStreamSource
import io.github.rudolfhk.audiosaver.core.engine.ExtractionEngine
import io.github.rudolfhk.audiosaver.core.engine.PageToken
import io.github.rudolfhk.audiosaver.core.engine.ResolvedAudio
import io.github.rudolfhk.audiosaver.core.engine.Thumbnail
import io.github.rudolfhk.audiosaver.core.engine.VideoStreamSource
import io.github.rudolfhk.audiosaver.core.link.CollectionRef
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.AudioDownloadPipeline
import io.github.rudolfhk.audiosaver.core.pipeline.AudioFormat
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadOptions
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.Processing
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.pipeline.Toolkit
import io.github.rudolfhk.audiosaver.core.pipeline.VideoResult
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import io.github.rudolfhk.audiosaver.download.MediaStoreAudioSink
import io.github.rudolfhk.audiosaver.media.BitmapCoverCropper
import io.github.rudolfhk.audiosaver.media.MediaCodecPcmDecoder
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.File
import kotlin.math.abs

/**
 * The whole download pipeline on a real Android system, as the app runs it: real MediaCodec
 * decoder, Bitmap cover cropper and MediaStore - only YouTube is replaced, by an interceptor that
 * serves the test assets (with Range support) like YouTube's stream servers. Every saved file is
 * then read back through its content:// URI, the way a music player or gallery opens it.
 */
@RunWith(AndroidJUnit4::class)
class PipelineOnDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
    private val savedUris = mutableListOf<Uri>()
    private val work = File(context.cacheDir, "pipeline-test").apply { deleteRecursively(); mkdirs() }

    @After fun cleanUp() {
        savedUris.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        work.deleteRecursively()
    }

    private fun asset(name: String): ByteArray = testAssets.open(name).use { it.readBytes() }

    /** "http://fixtures/<asset>" answered from the test assets; honours "Range: bytes=a-b". */
    private val fixtures = Interceptor { chain ->
        val request = chain.request()
        val bytes = asset(request.url.encodedPath.trimStart('/'))
        val range = request.header("Range")?.removePrefix("bytes=")?.split('-')?.map { it.toLong() }
        val (code, body) = if (range != null) {
            val end = minOf(range[1], bytes.size - 1L)
            206 to bytes.copyOfRange(range[0].toInt(), end.toInt() + 1)
        } else {
            200 to bytes
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("OK")
            .body(body.toResponseBody("application/octet-stream".toMediaType())).build()
    }

    private fun url(name: String) = "http://fixtures/$name"

    private val engine = object : ExtractionEngine {
        override val description = "device fixtures"
        override suspend fun resolve(videoId: VideoId) = ResolvedAudio(
            videoId, "Audio Saver - Device Test (Official Video)", "Audio Saver", 2026, 6,
            AudioStreamSource(url("padded_audio.m4a"), AudioContainer.M4A, "mp4a.40.2", 96_000, asset("padded_audio.m4a").size.toLong()),
            videoStreams = listOf(VideoStreamSource(url("dash_video.mp4"), 320, 240, 25, "avc1.4d401e", 200_000, asset("dash_video.mp4").size.toLong())),
            opusStream = AudioStreamSource(url("padded_audio.webm"), AudioContainer.WEBM_OPUS, "opus", 96_000, asset("padded_audio.webm").size.toLong()),
            channel = "Audio Saver",
            thumbnails = listOf(Thumbnail(url("letterboxed_thumb.jpg"), 480, 360)),
        )

        override suspend fun listCollection(ref: CollectionRef, page: PageToken?) = error("not used")
    }

    private fun download(options: DownloadOptions): DownloadState.Done {
        val pipeline = AudioDownloadPipeline(
            engine,
            HttpAudioDownloader(OkHttpClient.Builder().addInterceptor(fixtures).build()),
            MediaStoreAudioSink(context),
            work,
            Toolkit(MediaCodecPcmDecoder(), BitmapCoverCropper()),
        )
        val states = mutableListOf<DownloadState>()
        runBlocking { pipeline.run(VideoId.of("aqz-KE-bpKQ"), options = options) { states += it } }
        val last = states.last()
        assertTrue("ended in $last", last is DownloadState.Done)
        val done = last as DownloadState.Done
        done.saved?.let { savedUris += Uri.parse(it.uri) }
        (done.video as? VideoResult.Saved)?.let { savedUris += Uri.parse(it.saved.uri) }
        return done
    }

    private class Read(val durationMs: Long, val title: String?, val artist: String?, val hasCover: Boolean, val width: String?)

    /** What a player / gallery sees, opening the file through MediaStore. */
    private fun read(saved: SavedAudio): Read {
        val uri = Uri.parse(saved.uri)
        val r = MediaMetadataRetriever()
        val read = try {
            r.setDataSource(context, uri)
            Read(
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong(),
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                r.embeddedPicture != null,
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH),
            )
        } finally {
            r.release()
        }
        val player = MediaPlayer()
        try {
            player.setDataSource(context, uri)
            player.prepare()
            assertTrue("MediaPlayer duration ${player.duration} vs ${read.durationMs}", abs(player.duration - read.durationMs) < 300)
        } finally {
            player.release()
        }
        return read
    }

    /** Top-level MP4 boxes of a saved file. */
    private fun boxes(saved: SavedAudio): List<String> {
        val out = mutableListOf<String>()
        context.contentResolver.openInputStream(Uri.parse(saved.uri))!!.use { raw ->
            val input = DataInputStream(raw.buffered())
            while (true) {
                val size = try { input.readInt().toLong() and 0xFFFFFFFFL } catch (e: java.io.EOFException) { break }
                val type = ByteArray(4).also { input.readFully(it) }.toString(Charsets.ISO_8859_1)
                out += type
                var skip = when (size) {
                    1L -> input.readLong() - 16
                    0L -> break
                    else -> size - 8
                }
                while (skip > 0) skip -= input.skip(skip).also { if (it <= 0) return out }
            }
        }
        return out
    }

    @Test fun mp3DefaultIsPlayableWithTagsAndCover() {
        val done = download(DownloadOptions(processing = Processing(audioFormat = AudioFormat.MP3)))
        val saved = done.saved!!
        assertEquals("Audio Saver - Device Test.mp3", saved.displayName)
        assertEquals("audio/mpeg", saved.mimeType)
        val read = read(saved)
        assertTrue("duration ${read.durationMs}", abs(read.durationMs - 6_000) < 250)
        assertEquals("Device Test", read.title)
        assertEquals("Audio Saver", read.artist)
        assertTrue("cover", read.hasCover)
    }

    @Test fun m4aIsARegularPlayableFile() {
        val done = download(DownloadOptions(processing = Processing(audioFormat = AudioFormat.M4A)))
        val saved = done.saved!!
        assertEquals("Audio Saver - Device Test.m4a", saved.displayName)
        assertNull(done.taggingWarning)
        val boxes = boxes(saved)
        assertFalse("still YouTube's fragmented layout: $boxes", "moof" in boxes)
        assertTrue("moov before mdat: $boxes", boxes.indexOf("moov") in 0 until boxes.indexOf("mdat"))
        val read = read(saved)
        assertTrue("duration ${read.durationMs}", abs(read.durationMs - 6_000) < 100)
        assertEquals("Device Test", read.title)
        assertTrue("cover", read.hasCover)
    }

    @Test fun opusIsPlayable() {
        val done = download(DownloadOptions(processing = Processing(audioFormat = AudioFormat.OPUS)))
        assertEquals("Audio Saver - Device Test.opus", done.saved!!.displayName)
        val read = read(done.saved!!)
        assertTrue("duration ${read.durationMs}", abs(read.durationMs - 6_000) < 150)
        assertEquals("Device Test", read.title)
    }

    @Test fun audioAndVideoBothPlayable() {
        val done = download(DownloadOptions(video = VideoQuality.P360, processing = Processing(audioFormat = AudioFormat.MP3)))
        assertTrue(done.saved!!.displayName.endsWith(".mp3"))
        val video = done.video as VideoResult.Saved
        assertTrue(video.saved.displayName.endsWith(".mp4"))
        val read = read(video.saved)
        assertEquals("320", read.width)
        assertNotNull(read.title)
    }
}
