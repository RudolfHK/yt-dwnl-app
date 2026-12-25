package io.github.rudolfhk.audiosaver.core.pipeline

import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import io.github.rudolfhk.audiosaver.core.download.HttpAudioDownloader
import io.github.rudolfhk.audiosaver.core.engine.AudioContainer
import io.github.rudolfhk.audiosaver.core.engine.AudioStreamSource
import io.github.rudolfhk.audiosaver.core.engine.ExtractionEngine
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.PageToken
import io.github.rudolfhk.audiosaver.core.engine.ResolvedAudio
import io.github.rudolfhk.audiosaver.core.engine.VideoStreamSource
import io.github.rudolfhk.audiosaver.core.link.CollectionRef
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.subtitle.SubtitleFormat
import io.github.rudolfhk.audiosaver.core.subtitle.SubtitleTrack
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoPipelineTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val videoId = VideoId.of("aqz-KE-bpKQ")
    private val states: MutableList<DownloadState> = CopyOnWriteArrayList()
    private val requested: MutableList<String> = CopyOnWriteArrayList()
    private var stallVideo = false
    private var videoStatus = 200
    private var subtitleStatus = 200

    companion object {
        private var ffmpeg = false
        private lateinit var fixtures: File

        @BeforeClass @JvmStatic fun makeFixtures() {
            ffmpeg = runCatching { run("ffmpeg", "-version").first == 0 }.getOrDefault(false)
            if (!ffmpeg) return
            fixtures = kotlin.io.path.createTempDirectory("vp").toFile().apply { deleteOnExit() }
            fun make(name: String, vararg args: String) =
                check(run("ffmpeg", "-v", "error", "-y", *args, File(fixtures, name).absolutePath).first == 0) { name }
            val dash = arrayOf("-f", "mp4", "-movflags", "+dash+global_sidx", "-frag_duration", "1000000", "-brand", "dash")
            make("v.mp4", "-f", "lavfi", "-i", "testsrc=size=320x240:rate=25", "-t", "4", "-c:v", "libx264", "-g", "25", "-pix_fmt", "yuv420p", "-an", *dash)
            make("a.m4a", "-f", "lavfi", "-i", "sine=frequency=440:duration=4", "-c:a", "aac", "-b:a", "64k", *dash)
        }

        private fun run(vararg cmd: String): Pair<Int, String> {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(60, TimeUnit.SECONDS)
            return p.exitValue() to out
        }
    }

    private val audioBytes by lazy { File(fixtures, "a.m4a").readBytes() }
    private val videoBytes by lazy { File(fixtures, "v.mp4").readBytes() }

    @Before fun start() {
        assumeTrue("ffmpeg not installed", ffmpeg)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requested += path
                if (path.startsWith("/subs")) {
                    return MockResponse.Builder().code(subtitleStatus)
                        .body("<transcript><text start=\"0.5\" dur=\"1.5\">Hallo &amp;amp; willkommen</text></transcript>").build()
                }
                val bytes = if (path.startsWith("/video")) videoBytes else audioBytes
                if (path.startsWith("/video") && videoStatus != 200) return MockResponse.Builder().code(videoStatus).build()
                val range = request.headers["Range"]?.removePrefix("bytes=")?.split('-')?.map(String::toLong)
                val (from, to) = range?.let { it[0].toInt() to minOf(it[1].toInt(), bytes.size - 1) } ?: (0 to bytes.size - 1)
                return MockResponse.Builder()
                    .code(if (range != null) 206 else 200)
                    .body(Buffer().write(bytes, from, to - from + 1))
                    .apply { if (stallVideo && path.startsWith("/video")) onResponseBody(SocketEffect.Stall) }
                    .build()
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun engine(
        container: AudioContainer = AudioContainer.M4A,
        videoStreams: List<VideoStreamSource>? = null,
        subtitles: List<SubtitleTrack> = emptyList(),
    ) = object : ExtractionEngine {
        override val description = "fake"
        override suspend fun resolve(videoId: VideoId) = ResolvedAudio(
            videoId, "Big Buck Bunny", "Blender", 2008, 4,
            AudioStreamSource(server.url("/audio").toString(), container, "mp4a.40.2", 64_000, audioBytes.size.toLong()),
            videoStreams ?: listOf(
                VideoStreamSource(server.url("/video-1080").toString(), 1920, 1080, 25, "vp9", 2_000_000, videoBytes.size.toLong()),
                VideoStreamSource(server.url("/video-240").toString(), 320, 240, 25, "avc1.64000d", 300_000, videoBytes.size.toLong()),
            ),
            subtitles = subtitles,
        )

        override suspend fun listCollection(ref: CollectionRef, page: PageToken?) = error("not used")
    }

    private val out get() = File(tmp.root, "out")
    private fun pipeline(engine: ExtractionEngine) =
        AudioDownloadPipeline(engine, HttpAudioDownloader(OkHttpClient()), DirectoryAudioSink(out), File(tmp.root, "work"))

    private fun run(engine: ExtractionEngine = engine(), options: DownloadOptions = DownloadOptions(video = VideoQuality.BEST)) =
        runBlocking { pipeline(engine).run(videoId, options = options) { states += it } }

    private fun probe(file: File, entries: String) =
        run("ffprobe", "-v", "error", "-show_entries", entries, "-of", "default=noprint_wrappers=1:nokey=1", file.absolutePath)
            .second.lines().map(String::trim).filter(String::isNotEmpty)

    private fun workLeftovers() = File(tmp.root, "work").listFiles().orEmpty().map { it.name }

    private fun subtitleTrack(code: String, auto: Boolean = false) =
        SubtitleTrack(server.url("/subs-$code").toString(), code, null, auto, SubtitleFormat.SRV1)

    private val withSubtitles = DownloadOptions(saveAudio = false, video = VideoQuality.BEST, processing = Processing(subtitles = true, subtitleLanguages = listOf("de-DE")))

    @Test fun `subtitles are saved next to the video with the same name`() {
        run(engine(subtitles = listOf(subtitleTrack("en"), subtitleTrack("de", auto = true), subtitleTrack("de"))), withSubtitles)
        val video = assertIs<VideoResult.Saved>(assertIs<DownloadState.Done>(states.last()).video)
        val subtitles = assertNotNull(video.subtitles, video.subtitleNote)
        assertEquals("Blender - Big Buck Bunny.de.srt", subtitles.displayName)
        assertEquals(File(out, "video").path, subtitles.location, "next to the MP4")
        assertTrue(requested.contains("/subs-de"), "$requested")
        val text = File(out, "video/Blender - Big Buck Bunny.de.srt").readText(Charsets.UTF_8).removePrefix("\uFEFF")
        assertEquals("1\n00:00:00,500 --> 00:00:02,000\nHallo & willkommen\n\n", text)
        assertNull(video.subtitleNote)
        assertTrue(workLeftovers().isEmpty(), "${workLeftovers()}")
    }

    @Test fun `no subtitles or a failing caption server never cost the video`() {
        run(engine(), withSubtitles)
        var video = assertIs<VideoResult.Saved>(assertIs<DownloadState.Done>(states.last()).video)
        assertNull(video.subtitles)
        assertEquals("This video has no subtitles.", video.subtitleNote)

        states.clear()
        subtitleStatus = 404
        run(engine(subtitles = listOf(subtitleTrack("en"))), withSubtitles)
        video = assertIs<VideoResult.Saved>(assertIs<DownloadState.Done>(states.last()).video)
        assertNull(video.subtitles)
        assertTrue(video.subtitleNote!!.startsWith("Subtitles not saved: "), video.subtitleNote)
    }

    @Test fun `subtitles are only fetched when asked for`() {
        run(engine(subtitles = listOf(subtitleTrack("en"))))
        val video = assertIs<VideoResult.Saved>(assertIs<DownloadState.Done>(states.last()).video)
        assertNull(video.subtitles)
        assertNull(video.subtitleNote)
        assertFalse(requested.any { it.startsWith("/subs") })
    }

    private val withLyrics = DownloadOptions(processing = Processing(lyrics = true, subtitleLanguages = listOf("de-DE")))

    @Test fun `lyrics are saved as an lrc with the song's name, in the song's folder`() {
        run(engine(subtitles = listOf(subtitleTrack("en"), subtitleTrack("de"))), withLyrics)
        val done = assertIs<DownloadState.Done>(states.last())
        assertEquals("Blender - Big Buck Bunny.m4a", done.saved!!.displayName)
        val lyrics = assertNotNull(done.lyrics, done.lyricsNote)
        assertNull(done.lyricsNote)
        assertEquals("Blender - Big Buck Bunny.lrc", lyrics.displayName, "players look for exactly the song's name")
        assertEquals(out.path, lyrics.location, "next to the song, not in video/")
        assertEquals(AudioDownloadPipeline.LRC_MIME, lyrics.mimeType)
        assertEquals(
            "[ti:Big Buck Bunny]\n[ar:Blender]\n[00:00.50]Hallo & willkommen\n[00:02.00]\n",
            File(out, lyrics.displayName).readText(),
        )
        assertEquals(listOf(lyrics), done.sideFiles)
        assertEquals(listOf("/audio", "/subs-de"), requested.distinct())
        assertTrue(workLeftovers().isEmpty(), "temp files left: ${workLeftovers()}")
    }

    @Test fun `lyrics of an album song go into the album folder`() {
        runBlocking {
            pipeline(engine(subtitles = listOf(subtitleTrack("en")))).run(videoId, TrackContext(subfolder = "Big Album"), withLyrics) { states += it }
        }
        val done = assertIs<DownloadState.Done>(states.last())
        assertEquals(File(out, "Big Album").path, done.saved!!.location)
        assertEquals(done.saved.location, done.lyrics!!.location) // saved is known non-null since the line above
        assertTrue(File(File(out, "Big Album"), "Blender - Big Buck Bunny.lrc").isFile)
    }

    @Test fun `lyrics follow a trimmed start`() {
        val trimmed = withLyrics.copy(processing = withLyrics.processing.copy(trim = TimeRange(1000, 3000)))
        run(engine(subtitles = listOf(subtitleTrack("de"))), trimmed)
        val done = assertIs<DownloadState.Done>(states.last())
        assertNull(done.taggingWarning, "the fixture can be cut")
        assertEquals("[ti:Big Buck Bunny]\n[ar:Blender]\n[00:00.00]Hallo & willkommen\n[00:01.00]\n", File(out, done.lyrics!!.displayName).readText())
    }

    @Test fun `no captions or a failing caption server never cost the song`() {
        run(engine(), withLyrics)
        var done = assertIs<DownloadState.Done>(states.last())
        assertNotNull(done.saved)
        assertNull(done.lyrics)
        assertEquals("No lyrics. This video has no subtitles.", done.lyricsNote)

        subtitleStatus = 404
        run(engine(subtitles = listOf(subtitleTrack("en"))), withLyrics)
        done = assertIs<DownloadState.Done>(states.last())
        assertNotNull(done.saved)
        assertNull(done.lyrics)
        assertTrue(done.lyricsNote!!.startsWith("Lyrics not saved: "), done.lyricsNote)
    }

    @Test fun `subtitles and lyrics together fetch the captions once`() {
        val both = DownloadOptions(video = VideoQuality.BEST, processing = Processing(subtitles = true, lyrics = true))
        run(engine(subtitles = listOf(subtitleTrack("en"))), both)
        val done = assertIs<DownloadState.Done>(states.last())
        val video = assertIs<VideoResult.Saved>(done.video)
        assertEquals(listOf("Blender - Big Buck Bunny.lrc", "Blender - Big Buck Bunny.en.srt"), done.sideFiles.map { it.displayName })
        assertEquals(video.subtitles, done.sideFiles.last())
        assertEquals(1, requested.count { it.startsWith("/subs") })
    }

    @Test fun `audio and video are both saved, video merged, tagged and playable`() {
        run()
        val done = assertIs<DownloadState.Done>(states.last())
        assertEquals("Blender - Big Buck Bunny.m4a", done.saved!!.displayName)
        val video = assertIs<VideoResult.Saved>(done.video)
        assertEquals(240, video.height, "the only H.264 stream (VP9 1080p must be ignored)")
        assertEquals("Blender - Big Buck Bunny.mp4", video.saved.displayName)
        assertEquals(PipelineMime.VIDEO, video.saved.mimeType)

        val mp4 = File(File(out, "video"), video.saved.displayName)
        assertEquals(listOf("h264", "aac"), probe(mp4, "stream=codec_name"))
        assertEquals(listOf("Big Buck Bunny", "Blender"), probe(mp4, "format_tags=title,artist"))
        assertEquals("", run("ffmpeg", "-v", "error", "-i", mp4.absolutePath, "-f", "null", "-").second.trim())
        assertEquals(listOf("/audio", "/video-240"), requested.distinct())
        assertTrue(workLeftovers().isEmpty(), "temp files left: ${workLeftovers()}")
    }

    @Test fun `one progress bar spans both downloads and the phases are reported in order`() {
        run()
        val downloading = states.filterIsInstance<DownloadState.Downloading>()
        val total = (audioBytes.size + videoBytes.size).toLong()
        assertTrue(downloading.all { it.withVideo && it.totalBytes == total }, "every update covers audio + video")
        assertEquals(downloading.map { it.bytesDownloaded }.sorted(), downloading.map { it.bytesDownloaded }, "never goes backwards")
        assertEquals(total, downloading.last().bytesDownloaded)
        val kinds = states.map { it::class.simpleName }.distinct()
        assertEquals(listOf("Resolving", "Downloading", "Saving", "Merging", "Done"), kinds)
    }

    @Test fun `a failing video keeps the audio and says why`() {
        videoStatus = 403
        run()
        val done = assertIs<DownloadState.Done>(states.last())
        assertNotNull(done.saved)
        assertTrue(File(out, done.saved.displayName).exists())
        val failed = assertIs<VideoResult.Failed>(done.video)
        assertEquals(FailureReason.DOWNLOAD_FAILED, failed.reason)
        assertTrue(failed.detail.contains("403"), failed.detail)
        assertTrue(workLeftovers().isEmpty())
    }

    @Test fun `video only saves just the mp4`() {
        run(options = DownloadOptions.videoOnly(VideoQuality.BEST))
        val done = assertIs<DownloadState.Done>(states.last())
        assertNull(done.saved)
        assertIs<VideoResult.Saved>(done.video)
        assertFalse(states.any { it is DownloadState.Saving }, "no audio save phase")
        assertTrue(states.filterIsInstance<DownloadState.Downloading>().all { it.videoOnly && it.withVideo })
        assertEquals(emptyList(), out.listFiles()!!.filter { it.isFile }.map { it.name }, "no audio file written")
        assertEquals(1, File(out, "video").list()!!.size)
    }

    @Test fun `a failing video-only download is a real failure, not a half success`() {
        videoStatus = 403
        run(options = DownloadOptions.videoOnly(VideoQuality.BEST))
        val failed = assertIs<DownloadState.Failed>(states.last())
        assertEquals(FailureReason.DOWNLOAD_FAILED, failed.reason)
        assertTrue(failed.detail.contains("403"), failed.detail)
        assertEquals(emptyList(), out.listFiles().orEmpty().filter { it.isFile }.map { it.name })
        assertTrue(workLeftovers().isEmpty())
    }

    @Test fun `no h264 stream fails the video before downloading it`() {
        run(engine(videoStreams = listOf(VideoStreamSource(server.url("/video-av1").toString(), 1920, 1080, 30, "av01.0.08M.08", 1, 1))))
        val done = assertIs<DownloadState.Done>(states.last())
        assertNotNull(done.saved)
        assertEquals(FailureReason.NO_VIDEO_STREAM, assertIs<VideoResult.Failed>(done.video).reason)
        assertEquals(listOf("/audio"), requested.distinct())
    }

    @Test fun `not enough space is reported up front and the audio is still saved`() {
        val huge = VideoStreamSource(server.url("/video-big").toString(), 1920, 1080, 30, "avc1.640028", 1, Long.MAX_VALUE / 8)
        run(engine(videoStreams = listOf(huge)))
        val done = assertIs<DownloadState.Done>(states.last())
        assertNotNull(done.saved)
        val failed = assertIs<VideoResult.Failed>(done.video)
        assertEquals(FailureReason.STORAGE, failed.reason)
        assertTrue(failed.detail.startsWith("Not enough free space"), failed.detail)
        assertEquals(listOf("/audio"), requested.distinct(), "the video must not be fetched")
        assertTrue(states.filterIsInstance<DownloadState.Downloading>().none { it.withVideo })
    }

    @Test fun `not enough space for a video only download doesn't promise a saved song`() {
        val huge = VideoStreamSource(server.url("/video-big").toString(), 1920, 1080, 30, "avc1.640028", 1, Long.MAX_VALUE / 8)
        run(engine(videoStreams = listOf(huge)), DownloadOptions.videoOnly(VideoQuality.BEST))
        val failed = assertIs<DownloadState.Failed>(states.last())
        assertEquals(FailureReason.STORAGE, failed.reason)
        assertFalse("still saved" in failed.detail, failed.detail)
        assertTrue(requested.isEmpty())
    }

    @Test fun `a merged video that can't be written is a storage problem`() {
        // A folder where the merged file should go: writing it fails, as on a full disk.
        val blocked = File(File(tmp.root, "work"), "$videoId.merged.mp4").apply { mkdirs() }
        run(engine())
        val done = assertIs<DownloadState.Done>(states.last())
        assertNotNull(done.saved)
        assertEquals(FailureReason.STORAGE, assertIs<VideoResult.Failed>(done.video).reason)
        assertFalse(blocked.exists(), "cleaned up")
    }

    @Test fun `video only with no usable stream fails without downloading anything`() {
        run(engine(container = AudioContainer.WEBM_OPUS), DownloadOptions.videoOnly(VideoQuality.BEST))
        assertEquals(FailureReason.NO_VIDEO_STREAM, assertIs<DownloadState.Failed>(states.last()).reason, "there is audio, just none for an MP4")
        assertTrue(requested.isEmpty())
        states.clear()
        run(engine(videoStreams = emptyList()), DownloadOptions.videoOnly(VideoQuality.P720))
        assertEquals(FailureReason.NO_VIDEO_STREAM, assertIs<DownloadState.Failed>(states.last()).reason)
        assertTrue(requested.isEmpty())
    }

    @Test fun `cancel during the video download cancels the job and leaves no temp files`() {
        stallVideo = true
        val p = pipeline(engine())
        runBlocking {
            val job = async(Dispatchers.IO) { p.run(videoId, options = DownloadOptions(video = VideoQuality.BEST)) { states += it } }
            while (requested.none { it.startsWith("/video") }) delay(10)
            delay(300)
            job.cancel()
            assertFailsWith<CancellationException> { job.await() }
        }
        assertIs<DownloadState.Cancelled>(states.last())
        assertTrue(workLeftovers().isEmpty(), "temp files left: ${workLeftovers()}")
        assertFalse(File(out, "video").exists(), "no partial video saved")
    }
}

private object PipelineMime {
    const val VIDEO = AudioDownloadPipeline.VIDEO_MIME
}
