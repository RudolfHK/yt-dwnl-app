package io.github.rudolfhk.audiosaver.core.pipeline

import io.github.rudolfhk.audiosaver.core.audio.FfmpegPcmDecoder
import io.github.rudolfhk.audiosaver.core.audio.FfmpegTools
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
import io.github.rudolfhk.audiosaver.core.tag.CoverArt
import io.github.rudolfhk.audiosaver.core.tag.CoverGeometry
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The download pipeline with the advanced processing options, end to end with real media files. */
class ProcessingPipelineTest {

    @get:Rule val tmp = TemporaryFolder()

    companion object {
        private lateinit var fixtures: File

        @BeforeClass @JvmStatic fun makeFixtures() {
            if (!FfmpegTools.available) return
            fixtures = kotlin.io.path.createTempDirectory("pp").toFile().apply { deleteOnExit() }
            val dash = arrayOf("-movflags", "+dash+global_sidx", "-frag_duration", "1000000", "-brand", "dash")
            // 1.5 s silence, 4 s of noise, 1.5 s silence - like a music video's intro/outro.
            val padded = arrayOf(
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo:d=1.5",
                "-f", "lavfi", "-i", "anoisesrc=color=pink:duration=4:sample_rate=48000:amplitude=0.3",
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo:d=1.5",
                "-filter_complex", "[1]aformat=channel_layouts=stereo[s];[0][s][2]concat=n=3:v=0:a=1",
            )
            FfmpegTools.make(File(fixtures, "a.m4a"), *padded, "-c:a", "aac", "-b:a", "128k", "-f", "mp4", *dash)
            // Already a regular MP4 (not DASH): must be saved as it is.
            FfmpegTools.make(File(fixtures, "plain.m4a"), *padded, "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "-f", "mp4")
            FfmpegTools.make(File(fixtures, "a.webm"), *padded, "-c:a", "libopus", "-b:a", "128k", "-f", "webm")
            FfmpegTools.make(File(fixtures, "v.mp4"), "-f", "lavfi", "-i", "testsrc=size=320x240:rate=25", "-t", "7", "-c:v", "libx264", "-g", "25", "-pix_fmt", "yuv420p", "-an", "-f", "mp4", *dash)
            FfmpegTools.make(File(fixtures, "thumb.jpg"), "-f", "lavfi", "-i", "testsrc=size=1280x720", "-frames:v", "1")
        }
    }

    private val server = MockWebServer()
    private val requested = Collections.synchronizedList(mutableListOf<String>())
    private val states = Collections.synchronizedList(mutableListOf<DownloadState>())
    private var thumbStatus = 200
    private var smallThumbStatus = 200
    @Volatile private var slowAudio = false
    @Volatile private var audioThrottleBytes = 1638L // per 100 ms
    private val videoId = VideoId.of("aqz-KE-bpKQ")

    @Before fun start() {
        assumeTrue("ffmpeg not installed", FfmpegTools.available)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requested += path
                if (path == "/thumb" && thumbStatus != 200) return MockResponse.Builder().code(thumbStatus).build()
                if (path == "/thumb-small" && smallThumbStatus != 200) return MockResponse.Builder().code(smallThumbStatus).build()
                val file = File(fixtures, mapOf("/m4a" to "a.m4a", "/plain" to "plain.m4a", "/thumb-small" to "thumb.jpg", "/opus" to "a.webm", "/video" to "v.mp4", "/thumb" to "thumb.jpg").getValue(path))
                return MockResponse.Builder().body(Buffer().write(file.readBytes()))
                    .apply { if (slowAudio && path == "/m4a") throttleBody(audioThrottleBytes, 100, java.util.concurrent.TimeUnit.MILLISECONDS) }
                    .build()
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun engine(withOpus: Boolean = true, m4a: String = "/m4a") = object : ExtractionEngine {
        override val description = "fake"
        override suspend fun resolve(videoId: VideoId) = ResolvedAudio(
            videoId, "Blender - Big Buck Bunny (Official Video) [HD]", "Blender Foundation", 2008, 7,
            AudioStreamSource(server.url(m4a).toString(), AudioContainer.M4A, "mp4a.40.2", 128_000, File(fixtures, if (m4a == "/m4a") "a.m4a" else "plain.m4a").length()),
            videoStreams = listOf(VideoStreamSource(server.url("/video").toString(), 320, 240, 25, "avc1.4d401e", 300_000, File(fixtures, "v.mp4").length())),
            opusStream = if (withOpus) AudioStreamSource(server.url("/opus").toString(), AudioContainer.WEBM_OPUS, "opus", 128_000, File(fixtures, "a.webm").length()) else null,
            channel = "Blender Foundation",
            thumbnails = listOf(
                Thumbnail(server.url("/thumb").toString(), 1280, 720),
                Thumbnail(server.url("/thumb-small").toString(), 480, 360),
                Thumbnail("not a url", 120, 90),
            ),
        )

        override suspend fun listCollection(ref: CollectionRef, page: PageToken?) = error("not used")
    }

    /** JVM stand-in for the app's Bitmap cropper. */
    private val cropper = object : ImageCropper {
        private fun jpeg(image: java.awt.image.BufferedImage, x: Int, y: Int, w: Int, h: Int, outW: Int, outH: Int): CoverArt {
            val out = java.awt.image.BufferedImage(outW, outH, java.awt.image.BufferedImage.TYPE_INT_RGB)
            out.createGraphics().drawImage(image, 0, 0, outW, outH, x, y, x + w, y + h, null)
            return CoverArt(ByteArrayOutputStream().also { ImageIO.write(out, "jpg", it) }.toByteArray(), outW, outH)
        }

        override fun cropSquare(image: ByteArray, maxSize: Int) = ImageIO.read(image.inputStream())?.let { img ->
            val rect = CoverGeometry.squareCrop(img.width, img.height) { false }
            val size = minOf(rect.size, maxSize)
            jpeg(img, rect.left, rect.top, rect.size, rect.size, size, size)
        }

        override fun cropPicture(image: ByteArray, maxWidth: Int) = ImageIO.read(image.inputStream())?.let { img ->
            val area = CoverGeometry.pictureArea(img.width, img.height) { false }
            val w = minOf(area.width, maxWidth)
            jpeg(img, area.left, area.top, area.width, area.height, w, area.height * w / area.width)
        }
    }

    private val out get() = File(tmp.root, "out")

    private fun run(
        processing: Processing,
        video: VideoQuality? = null,
        engine: ExtractionEngine = engine(),
        toolkit: Toolkit = Toolkit(FfmpegPcmDecoder(), cropper),
    ): DownloadState {
        val pipeline = AudioDownloadPipeline(engine, HttpAudioDownloader(OkHttpClient()), DirectoryAudioSink(out), File(tmp.root, "work"), toolkit)
        runBlocking { pipeline.run(videoId, options = DownloadOptions(video = video, processing = processing)) { states += it } }
        return states.last()
    }

    private fun savedFile(done: DownloadState.Done) = File(out, done.saved!!.displayName)

    /** Top-level MP4 boxes in file order. */
    private fun topLevelBoxes(file: File): List<String> {
        val out = mutableListOf<String>()
        java.io.RandomAccessFile(file, "r").use { f ->
            var pos = 0L
            while (pos + 8 <= f.length()) {
                f.seek(pos)
                var size = f.readInt().toLong() and 0xFFFFFFFFL
                val type = ByteArray(4).also { f.readFully(it) }.toString(Charsets.ISO_8859_1)
                if (size == 1L) size = f.readLong()
                if (size == 0L) size = f.length() - pos
                out += type
                pos += size
            }
        }
        return out
    }

    @Test fun `m4a is saved as a regular mp4 that every player understands`() {
        val done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.M4A)))
        val file = savedFile(done)
        assertTrue(file.name.endsWith(".m4a"))
        assertNull(done.taggingWarning)
        val boxes = topLevelBoxes(file)
        assertTrue("moof" !in boxes && "sidx" !in boxes, "still fragmented DASH: $boxes")
        assertTrue(boxes.indexOf("moov") in 0 until boxes.indexOf("mdat"), "moov must come first: $boxes")
        assertEquals("M4A ", file.readBytes().copyOfRange(8, 12).toString(Charsets.ISO_8859_1), "major brand")
        assertTrue(abs(FfmpegTools.durationSeconds(file) - 7.0) < 0.05, "duration ${FfmpegTools.durationSeconds(file)}")
        assertEquals("", FfmpegTools.decodeErrors(file))
        assertTrue(FfmpegTools.decodedPcm(File(fixtures, "a.m4a")).contentEquals(FfmpegTools.decodedPcm(file)), "audio must be YouTube's, untouched")
        assertEquals("Big Buck Bunny", FfmpegTools.probeTags(file, "format_tags")["title"])
        assertTrue("mjpeg" in FfmpegTools.probe(file, "stream=codec_name"), "cover")
    }

    @Test fun `an m4a that is already regular is kept as it is`() {
        val done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.M4A), engine = engine(m4a = "/plain")))
        assertNull(done.taggingWarning)
        val file = savedFile(done)
        assertTrue("moof" !in topLevelBoxes(file))
        assertTrue(FfmpegTools.decodedPcm(File(fixtures, "plain.m4a")).contentEquals(FfmpegTools.decodedPcm(file)))
        // ...but it can't be cut, and says so.
        states.clear()
        val cut = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.M4A, trim = io.github.rudolfhk.audiosaver.core.audio.TimeRange(1_000, 3_000)), engine = engine(m4a = "/plain")))
        assertTrue(cut.taggingWarning!!.contains("Couldn't cut"), cut.taggingWarning)
    }

    @Test fun `opus with smart title, cover and replaygain`() {
        val done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.OPUS, replayGain = true)))
        assertEquals("Blender - Big Buck Bunny.opus", done.saved!!.displayName, "smart title: noise stripped, artist from the title")
        assertNull(done.taggingWarning)
        val file = savedFile(done)
        val tags = FfmpegTools.probeTags(file, "stream_tags")
        assertEquals("Big Buck Bunny", tags["title"])
        assertEquals("Blender", tags["artist"])
        assertNotNull(tags["r128_track_gain"], "$tags")
        assertTrue(FfmpegTools.probe(file, "stream=codec_name").containsAll(listOf("opus", "mjpeg")))
        assertTrue(requested.containsAll(listOf("/opus", "/thumb")) && "/m4a" !in requested, "$requested")
        assertTrue(states.any { it is DownloadState.Processing && it.step == ProcessingStep.REMUXING_OPUS })
    }

    @Test fun `mp3 with replaygain matching the measured loudness`() {
        val done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.MP3, replayGain = true)))
        val file = savedFile(done)
        assertTrue(file.name.endsWith(".mp3"))
        assertEquals("audio/mpeg", done.saved!!.mimeType)
        val tags = FfmpegTools.probeTags(file, "format_tags")
        val gain = tags["replaygain_track_gain"]!!.removeSuffix(" dB").toDouble()
        val expected = -18.0 - FfmpegTools.integratedLoudness(File(fixtures, "a.m4a"))
        assertTrue(abs(gain - expected) < 0.5, "gain $gain vs expected $expected")
        val encoding = states.filterIsInstance<DownloadState.Processing>().filter { it.step == ProcessingStep.ENCODING_MP3 }
        assertTrue(encoding.isNotEmpty())
        assertEquals(0f, encoding.first().fraction, "the track length is known, so the step shows a percentage")
        assertTrue(encoding.all { (it.fraction ?: 0f) < 1f }, "never 100 % before it's done")
    }

    @Test fun `silence trimming removes the intro and outro without re-encoding`() {
        val done = assertIs<DownloadState.Done>(run(Processing(trimSilence = true)))
        val file = savedFile(done)
        assertTrue(file.name.endsWith(".m4a"))
        val d = FfmpegTools.durationSeconds(file)
        assertTrue(d in 4.0..4.6, "7 s with 1.5 s silence each side should become ~4.3 s, was $d")
        assertEquals("", FfmpegTools.decodeErrors(file))
    }

    @Test fun `manual trim for opus`() {
        val done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.OPUS, trim = io.github.rudolfhk.audiosaver.core.audio.TimeRange(1_000, 5_000))))
        val d = FfmpegTools.decodedSeconds(savedFile(done))
        assertTrue(abs(d - 4.0) < 0.03, "decoded $d")
    }

    @Test fun `edited tags are the ones written`() {
        val reviewer = TagReviewer { proposal -> proposal.metadata.copy(title = "My Title", album = "My Album") }
        val done = assertIs<DownloadState.Done>(run(Processing(reviewTags = true), toolkit = Toolkit(FfmpegPcmDecoder(), cropper, reviewer)))
        assertEquals("Blender - My Title.m4a", done.saved!!.displayName)
        val tags = FfmpegTools.probeTags(savedFile(done), "format_tags")
        assertEquals("My Title", tags["title"])
        assertEquals("My Album", tags["album"])
    }

    @Test fun `cancelling the tag dialog cancels the download and saves nothing`() {
        val reviewer = TagReviewer { null }
        assertFailsWith<CancellationException> { run(Processing(reviewTags = true), toolkit = Toolkit(FfmpegPcmDecoder(), cropper, reviewer)) }
        assertIs<DownloadState.Cancelled>(states.last())
        assertTrue(out.listFiles().orEmpty().isEmpty())
        assertTrue(File(tmp.root, "work").listFiles().orEmpty().isEmpty(), "temp files left")
    }

    @Test fun `cancelling the tag dialog stops a running download at once`() {
        slowAudio = true // ~5 s for the audio at this rate
        val reviewer = TagReviewer { kotlinx.coroutines.delay(300); null }
        val started = System.nanoTime()
        assertFailsWith<CancellationException> { run(Processing(reviewTags = true), toolkit = Toolkit(FfmpegPcmDecoder(), cropper, reviewer)) }
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue(seconds < 2.5, "took $seconds s - the download ran on after the user cancelled")
        assertIs<DownloadState.Cancelled>(states.last())
        assertTrue(out.listFiles().orEmpty().isEmpty())
    }

    @Test fun `download reports speed and time left once it has a second of data`() {
        slowAudio = true
        audioThrottleBytes = 4_096 // ~40 kB/s, so the 69 kB audio takes about 1.7 s
        assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.M4A, coverArt = false)))
        val downloading = states.filterIsInstance<DownloadState.Downloading>()
        assertNull(downloading.first().bytesPerSecond, "nothing to say at the start")
        val measured = downloading.filter { it.bytesPerSecond != null }
        assertTrue(measured.isNotEmpty(), "no speed reported: $downloading")
        assertTrue(measured.all { it.bytesPerSecond!! in 20_000L..80_000L }, measured.map { it.bytesPerSecond }.toString())
        assertTrue(measured.any { it.secondsLeft != null && it.secondsLeft!! <= 2 }, measured.map { it.secondsLeft }.toString())
    }

    @Test fun `a mix with audio and video saves both files for every song`() {
        val pipeline = AudioDownloadPipeline(engine(), HttpAudioDownloader(OkHttpClient()), DirectoryAudioSink(out), File(tmp.root, "work"), Toolkit(FfmpegPcmDecoder(), cropper))
        val ref = io.github.rudolfhk.audiosaver.core.link.CollectionRef("RDaqz-KE-bpKQ", io.github.rudolfhk.audiosaver.core.link.CollectionKind.MIX, videoId)
        val items = listOf("aqz-KE-bpKQ", "YE7VzlLtp-4").map { io.github.rudolfhk.audiosaver.core.engine.CollectionItem(VideoId.of(it), "Song $it", "Blender", 7) }
        val request = BatchRequest.forSelection("Mix - Blender", ref.kind, null, items, items.map { it.videoId }.toSet())
        val batchStates = mutableListOf<BatchState>()
        runBlocking { BatchDownloader(pipeline, pauseBetweenItemsMs = 0).run(request, DownloadOptions(video = VideoQuality.P360, processing = Processing(audioFormat = AudioFormat.M4A))) { batchStates += it } }
        val final = batchStates.last()
        assertEquals(2, final.savedCount)
        final.items.forEach { item ->
            val saved = assertIs<ItemStatus.Saved>(item.status)
            assertTrue(saved.saved.displayName.endsWith(".m4a"))
            val video = assertIs<VideoResult.Saved>(saved.video)
            assertEquals(listOf("h264", "aac", "mjpeg"), FfmpegTools.probe(File(File(out, "video"), video.saved.displayName), "stream=codec_name"))
        }
    }

    @Test fun `parallel chunks report back through the pipeline`() {
        val done = assertIs<DownloadState.Done>(run(Processing(parallelChunks = true), video = VideoQuality.BEST))
        val video = assertIs<VideoResult.Saved>(done.video)
        // The test video is far smaller than two 2 MB chunks: nothing to split, and it says so.
        assertEquals(io.github.rudolfhk.audiosaver.core.download.ConnectionReport.Note.TOO_SMALL, video.connections?.note)
        assertTrue(states.filterIsInstance<DownloadState.Downloading>().any { it.connections != null }, "the live progress carries the report")
        // Off: no report at all.
        states.clear()
        val plain = assertIs<VideoResult.Saved>(assertIs<DownloadState.Done>(run(Processing(), video = VideoQuality.BEST)).video)
        assertNull(plain.connections)
    }

    @Test fun `fallbacks never cost the song`() {
        // No Opus stream -> M4A
        var done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.OPUS), engine = engine(withOpus = false)))
        assertTrue(done.saved!!.displayName.endsWith(".m4a"))
        assertTrue(done.taggingWarning!!.contains("no Opus stream"))
        // No decoder -> MP3 not possible, saved as M4A
        states.clear()
        done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.MP3, replayGain = true), toolkit = Toolkit(null, cropper)))
        assertTrue(done.saved!!.displayName.endsWith(".m4a"))
        assertTrue(done.taggingWarning!!.contains("decoder"), done.taggingWarning)
        // Largest thumbnail missing (YouTube's "maxres" often is) -> the next one becomes the cover
        states.clear()
        thumbStatus = 404
        done = assertIs<DownloadState.Done>(run(Processing()))
        assertNull(done.taggingWarning)
        assertTrue("/thumb-small" in requested)
        assertTrue(FfmpegTools.probe(savedFile(done), "stream=codec_name").contains("mjpeg"))
        // Every thumbnail fails (one isn't even a valid URL) -> no cover, still saved
        states.clear()
        smallThumbStatus = 404
        done = assertIs<DownloadState.Done>(run(Processing()))
        assertTrue(done.taggingWarning!!.startsWith("No cover art"), done.taggingWarning)
        assertTrue(FfmpegTools.probe(savedFile(done), "stream=codec_name").none { it == "mjpeg" })
    }

    @Test fun `smart titles can be switched off`() {
        val done = assertIs<DownloadState.Done>(run(Processing(smartTitles = false, coverArt = false)))
        assertEquals("Blender Foundation - Blender - Big Buck Bunny (Official Video) [HD].m4a", done.saved!!.displayName)
        assertTrue("/thumb" !in requested, "no cover requested when it's off")
    }

    @Test fun `opus audio plus video downloads the AAC stream for the mp4 as well`() {
        val done = assertIs<DownloadState.Done>(run(Processing(audioFormat = AudioFormat.OPUS), video = VideoQuality.BEST))
        assertTrue(done.saved!!.displayName.endsWith(".opus"))
        val video = assertIs<VideoResult.Saved>(done.video)
        val mp4 = File(File(out, "video"), video.saved.displayName)
        assertEquals(listOf("h264", "aac", "mjpeg"), FfmpegTools.probe(mp4, "stream=codec_name"), "video with AAC sound and the cover")
        // The video's cover keeps the thumbnail's 16:9 shape; the song's is square.
        assertEquals(listOf("1280", "720"), FfmpegTools.probe(mp4, "stream=width,height").takeLast(2), "video cover")
        assertEquals(listOf("720", "720"), FfmpegTools.probe(File(out, done.saved!!.displayName), "stream=width,height").takeLast(2), "song cover")
        assertTrue(requested.containsAll(listOf("/opus", "/m4a", "/video")), "$requested")
        val downloading = states.filterIsInstance<DownloadState.Downloading>()
        val total = listOf("a.webm", "a.m4a", "v.mp4").sumOf { File(fixtures, it).length() }
        assertTrue(downloading.all { it.totalBytes == total }, "one bar over all three downloads")
        assertEquals(total, downloading.last().bytesDownloaded)
    }
}
