package io.github.rudolfhk.audiosaver.core.history

import io.github.rudolfhk.audiosaver.core.engine.CollectionItem
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.link.CollectionKind
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.BatchEntry
import io.github.rudolfhk.audiosaver.core.pipeline.BatchItemState
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadOptions
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.ItemStatus
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.pipeline.TrackContext
import io.github.rudolfhk.audiosaver.core.pipeline.VideoResult
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HistoryTest {

    @get:Rule val tmp = TemporaryFolder()

    private val id = VideoId.of("aqz-KE-bpKQ")
    private var now = 1_000L
    private val recorder = HistoryRecorder { now++ }
    private val audioFile = SavedAudio("Blender - Big Buck Bunny.m4a", "Music/MediaKeep", "content://media/1", "audio/mp4", 3_000_000)
    private val videoFile = SavedAudio("Blender - Big Buck Bunny.mp4", "Movies/MediaKeep", "content://media/2", "video/mp4", 30_000_000)

    private fun progress(options: DownloadOptions) = listOf(
        DownloadState.Resolving(id),
        DownloadState.Downloading(id, "Big Buck Bunny", 0, 100, uploader = "Blender"),
        DownloadState.Downloading(id, "Big Buck Bunny", 50, 100, uploader = "Blender"),
        DownloadState.Saving(id, "Big Buck Bunny"),
    ).map { recorder.onSingleState(id, options, it) }

    // ---------------------------------------------------------------- recorder: singles

    @Test fun `progress is never recorded, the finished download is recorded once with title and artist`() {
        val options = DownloadOptions.AUDIO_ONLY
        assertTrue(progress(options).all { it == null })
        val entry = assertNotNull(recorder.onSingleState(id, options, DownloadState.Done(id, audioFile, null)))
        assertEquals("Big Buck Bunny", entry.title)
        assertEquals("Blender", entry.artist)
        assertEquals(HistoryStatus.SAVED, entry.status)
        assertEquals("Blender - Big Buck Bunny.m4a", entry.audio?.saved?.name)
        assertNull(entry.video, "video wasn't requested")
    }

    @Test fun `audio plus failed video is a partial success`() {
        val options = DownloadOptions(video = VideoQuality.P720)
        progress(options)
        val entry = recorder.onSingleState(
            id, options, DownloadState.Done(id, audioFile, null, VideoResult.Failed(FailureReason.STORAGE, "Not enough free space")),
        )!!
        assertEquals(HistoryStatus.PARTIAL, entry.status)
        assertEquals(FailureReason.STORAGE, entry.video?.reason)
        assertEquals("P720", entry.videoQuality)
        assertEquals(VideoQuality.P720, entry.requestedQuality)
    }

    @Test fun `video only saved`() {
        val options = DownloadOptions.videoOnly(VideoQuality.BEST)
        progress(options)
        val entry = recorder.onSingleState(id, options, DownloadState.Done(id, null, null, VideoResult.Saved(videoFile, 1920, 1080, 30)))!!
        assertEquals(HistoryStatus.SAVED, entry.status)
        assertNull(entry.audio)
        assertEquals("1080p", entry.video?.saved?.quality)
    }

    @Test fun `failures keep the reason for every requested format, even before a title was known`() {
        val options = DownloadOptions(video = VideoQuality.BEST)
        recorder.onSingleState(id, options, DownloadState.Resolving(id))
        val entry = recorder.onSingleState(id, options, DownloadState.Failed(id, FailureReason.UNAVAILABLE, "Video unavailable"))!!
        assertEquals(HistoryStatus.FAILED, entry.status)
        assertEquals("Video aqz-KE-bpKQ", entry.title)
        assertEquals(FailureReason.UNAVAILABLE, entry.audio?.reason)
        assertEquals("Video unavailable", entry.video?.failureDetail)
    }

    @Test fun `a cancelled download is not history`() {
        progress(DownloadOptions.AUDIO_ONLY)
        assertNull(recorder.onSingleState(id, DownloadOptions.AUDIO_ONLY, DownloadState.Cancelled(id)))
    }

    // ---------------------------------------------------------------- recorder: batches

    private fun batch(vararg statuses: ItemStatus, finished: Boolean = false, options: DownloadOptions = DownloadOptions.AUDIO_ONLY) = BatchState(
        "Mix - Blender", CollectionKind.MIX,
        statuses.mapIndexed { i, status ->
            BatchItemState(BatchEntry(CollectionItem(VideoId.of("v" + "$i".padStart(10, '0')), "Song $i", "Artist $i", 60), TrackContext.NONE), status)
        },
        finished,
        options,
    )

    @Test fun `batch songs with video record both files, and retry asks only for what failed`() {
        val video = SavedAudio("Blender - Big Buck Bunny.mp4", "Movies/MediaKeep", "content://media/2", "video/mp4", 9_000_000)
        val both = DownloadOptions(video = VideoQuality.P720)
        val entries = recorder.onBatchState(
            7,
            batch(
                ItemStatus.Saved(audioFile, null, VideoResult.Saved(video, 1280, 720, 30)),
                ItemStatus.Saved(audioFile, "Video failed: ...", VideoResult.Failed(FailureReason.NETWORK, "timeout")),
                ItemStatus.Failed(FailureReason.UNAVAILABLE, "gone"),
                finished = true,
                options = both,
            ),
        )
        assertEquals(listOf(HistoryStatus.SAVED, HistoryStatus.PARTIAL, HistoryStatus.FAILED), entries.map { it.status })
        assertEquals("720p", entries[0].video?.saved?.quality)
        assertEquals(DownloadOptions.videoOnly(VideoQuality.P720), entries[1].retryOptions(), "partial: only the video again")
        val videoOnly = recorder.onBatchState(8, batch(ItemStatus.Saved(video, null, VideoResult.Saved(video, 1280, 720, 30)), options = DownloadOptions.videoOnly(VideoQuality.P720)))
        assertNull(videoOnly.single().audio)
        assertEquals("Blender - Big Buck Bunny.mp4", videoOnly.single().video?.saved?.name)
    }

    @Test fun `lyrics and subtitles are kept with the entry, so deleting takes them too`() {
        val lrc = SavedAudio("Blender - Big Buck Bunny.lrc", "Music/MediaKeep", "content://media/3", "application/lrc", 300)
        val srt = SavedAudio("Blender - Big Buck Bunny.de.srt", "Movies/MediaKeep", "content://media/4", "application/x-subrip", 400)
        val both = DownloadOptions(video = VideoQuality.P720)
        val single = recorder.onSingleState(
            id, both,
            DownloadState.Done(id, audioFile, null, VideoResult.Saved(videoFile, 1280, 720, 30, subtitles = srt), lyrics = lrc),
        )!!
        assertEquals(listOf("Blender - Big Buck Bunny.m4a", "Blender - Big Buck Bunny.mp4"), single.savedFiles.map { it.name }, "play and summary: the main files")
        assertEquals(
            listOf("Blender - Big Buck Bunny.m4a", "Blender - Big Buck Bunny.mp4", "Blender - Big Buck Bunny.lrc", "Blender - Big Buck Bunny.de.srt"),
            single.allFiles.map { it.name },
        )
        assertEquals("M4A + Video 720p", single.savedSummary)
        val song = recorder.onBatchState(9, batch(ItemStatus.Saved(audioFile, null, sideFiles = listOf(lrc)), finished = true)).single()
        assertEquals(listOf("content://media/1", "content://media/3"), song.allFiles.map { it.uri })
        assertEquals(emptyList(), entry(1).sideFiles, "entries from older versions have none")
    }

    @Test fun `each batch song is recorded once, when it finishes`() {
        val saved = ItemStatus.Saved(audioFile, null)
        val failed = ItemStatus.Failed(FailureReason.UNAVAILABLE, "Video unavailable")
        val active = ItemStatus.Active(DownloadState.Downloading(VideoId.of("v0000000001"), "Song 1", 1, 2))
        assertEquals(emptyList(), recorder.onBatchState(1, batch(ItemStatus.Queued, ItemStatus.Queued)))
        val first = recorder.onBatchState(1, batch(saved, active))
        assertEquals(listOf("Song 0"), first.map { it.title })
        assertEquals("Mix - Blender", first.single().collection)
        assertEquals(emptyList(), recorder.onBatchState(1, batch(saved, active)), "repeated progress updates add nothing")
        val second = recorder.onBatchState(1, batch(saved, failed, finished = true))
        assertEquals(listOf(HistoryStatus.FAILED), second.map { it.status })
    }

    @Test fun `cancelled batch songs are not recorded, a retry run records again`() {
        val saved = ItemStatus.Saved(audioFile, null)
        assertEquals(1, recorder.onBatchState(1, batch(saved, ItemStatus.Cancelled, ItemStatus.Cancelled, finished = true)).size)
        assertEquals(1, recorder.onBatchState(2, batch(saved)).size, "new run id: same index is a new download")
    }

    // ---------------------------------------------------------------- log

    private fun entry(n: Int, status: HistoryStatus = HistoryStatus.SAVED) = HistoryEntry(
        timeMillis = n.toLong(),
        videoId = "v" + "$n".padStart(10, '0'),
        title = "Song $n",
        audio = if (status == HistoryStatus.SAVED) FileOutcome.saved(audioFile) else FileOutcome.failed(FailureReason.NETWORK, "timeout"),
    )

    @Test fun `survives a restart, newest first`() = runBlocking {
        val file = File(tmp.root, "history.jsonl")
        HistoryLog(file).apply { load(); add(entry(1)); add(entry(2, HistoryStatus.FAILED)) }
        val reloaded = HistoryLog(file).apply { load() }
        assertEquals(listOf("Song 2", "Song 1"), reloaded.entries.value.map { it.title })
        assertEquals(FailureReason.NETWORK, reloaded.entries.value.first().audio?.reason)
        assertEquals("Blender - Big Buck Bunny.m4a", reloaded.entries.value.last().audio?.saved?.name)
    }

    @Test fun `a corrupt or half-written line is skipped, not fatal`() = runBlocking {
        val file = File(tmp.root, "history.jsonl")
        HistoryLog(file).apply { load(); add(entry(1)) }
        file.appendText("{\"timeMillis\":2,\"videoId\":\"x\",\"tit")
        file.appendText("\nnot json at all\n")
        val reloaded = HistoryLog(file).apply { load(); add(entry(3)) }
        assertEquals(listOf("Song 3", "Song 1"), reloaded.entries.value.map { it.title })
        assertEquals(listOf("Song 3", "Song 1"), HistoryLog(file).apply { load() }.entries.value.map { it.title })
    }

    @Test fun `a half-written last line doesn't take the next entry with it`() = runBlocking {
        val file = File(tmp.root, "history.jsonl")
        HistoryLog(file).apply { load(); add(entry(1)) }
        // The process was killed, or the disk ran full, in the middle of a line: no line break follows.
        file.appendText("{\"timeMillis\":2,\"videoId\":\"x\",\"tit")
        HistoryLog(file).apply { load(); add(entry(3)) }
        assertEquals(listOf("Song 3", "Song 1"), HistoryLog(file).apply { load() }.entries.value.map { it.title })
    }

    @Test fun `a history that can't be written costs the entry, never the app`() = runBlocking {
        // The path leads through a regular file, so every write fails, as it does on a full disk.
        val log = HistoryLog(File(tmp.newFile("not-a-folder"), "history.jsonl"), maxEntries = 10)
        log.load()
        repeat(15) { log.add(entry(it)) } // past the size where the file is compacted
        assertEquals("Song 14", log.entries.value.first().title, "shown until the app is closed")
        assertTrue(log.remove(log.entries.value.first()))
        assertEquals("Song 13", log.entries.value.first().title)
        log.clear()
        assertTrue(log.entries.value.isEmpty())
    }

    @Test fun `old entries beyond the cap are dropped and the file is compacted`() = runBlocking {
        val file = File(tmp.root, "history.jsonl")
        val log = HistoryLog(file, maxEntries = 10).apply { load() }
        repeat(25) { log.add(entry(it)) }
        assertEquals(10, log.entries.value.size)
        assertEquals("Song 24", log.entries.value.first().title)
        assertTrue(file.readLines().size <= 12, "file not compacted: ${file.readLines().size} lines")
        assertEquals(log.entries.value, HistoryLog(file, maxEntries = 10).apply { load() }.entries.value)
    }

    @Test fun `clear empties memory and disk`() = runBlocking {
        val file = File(tmp.root, "history.jsonl")
        val log = HistoryLog(file).apply { load(); add(entry(1)) }
        log.clear()
        assertTrue(log.entries.value.isEmpty())
        assertTrue(HistoryLog(file).apply { load() }.entries.value.isEmpty())
    }

    @Test fun `one entry can be removed, on disk too`() = runBlocking {
        val file = File(tmp.root, "history.jsonl")
        val log = HistoryLog(file).apply { load(); add(entry(1)); add(entry(2)); add(entry(3)) }
        assertTrue(log.remove(entry(2)))
        assertEquals(listOf("Song 3", "Song 1"), log.entries.value.map { it.title })
        assertEquals(listOf("Song 3", "Song 1"), HistoryLog(file).apply { load() }.entries.value.map { it.title }, "after a restart")
        assertTrue(!log.remove(entry(2)), "already gone")
        assertEquals("Song 3", log.lastTitle(entry(3).videoId))
        assertNull(log.lastTitle("nothing"))
    }

    @Test fun `already saved lookup ignores failures`() = runBlocking {
        val log = HistoryLog(File(tmp.root, "h.jsonl")).apply { load(); add(entry(1)); add(entry(2, HistoryStatus.FAILED)) }
        assertEquals("Song 1", log.lastSaved(entry(1).videoId)?.title)
        assertNull(log.lastSaved(entry(2).videoId))
        assertNull(log.lastSaved("nothing"))
    }

    @Test fun `only-new-songs lookup counts saved audio, not failures or video-only saves`() = runBlocking {
        val videoOnly = entry(3).copy(audio = null, video = FileOutcome.saved(audioFile))
        val failedThenSaved = listOf(entry(4, HistoryStatus.FAILED), entry(4))
        val log = HistoryLog(File(tmp.root, "h.jsonl")).apply {
            load(); add(entry(1)); add(entry(2, HistoryStatus.FAILED)); add(videoOnly); failedThenSaved.forEach { add(it) }
        }
        assertEquals(setOf(entry(1).videoId, entry(4).videoId), log.savedAudioIds())
    }

    @Test fun `what was saved, for the already-downloaded question`() = runBlocking {
        val mp3 = SavedAudio("A - Song.mp3", "Music/MediaKeep", "content://media/3", "audio/mpeg", 4_000_000)
        val opus = SavedAudio("A - Song.opus", "Music/MediaKeep", "content://media/4", "audio/ogg", 4_000_000)
        val video = SavedAudio("A - Song.mp4", "Movies/MediaKeep", "content://media/5", "video/mp4", 9_000_000)
        val id = "dQw4w9WgXcQ"
        val log = HistoryLog(File(tmp.root, "h.jsonl")).apply {
            load()
            add(HistoryEntry(1, id, "Song", audio = FileOutcome.saved(audioFile)))
            add(HistoryEntry(2, id, "Song", audio = FileOutcome.failed(FailureReason.NETWORK, "timeout")))
            add(HistoryEntry(3, id, "Song", audio = FileOutcome.saved(mp3), video = FileOutcome.saved(video, "720p"), videoQuality = "P720"))
            add(HistoryEntry(4, "other000000", "Other", audio = FileOutcome.saved(opus)))
            add(HistoryEntry(5, id, "Song", audio = FileOutcome.failed(FailureReason.NETWORK, "x"), video = FileOutcome.saved(video, "480p")))
        }
        val saved = log.savedEntries(id)
        assertEquals(listOf(5L, 3L, 1L), saved.map { it.timeMillis }, "newest first, failures left out")
        assertEquals(listOf("Video 480p", "MP3 + Video 720p", "M4A"), saved.map { it.savedSummary })
        assertEquals("Opus", latestSaved(log.entries.value)["other000000"]?.savedSummary)
        assertEquals(5L, latestSaved(log.entries.value)[id]?.timeMillis)
        assertNull(HistoryEntry(6, id, "x", audio = FileOutcome.failed(FailureReason.NETWORK, "x")).savedSummary)
        assertEquals("WebM audio", SavedFile("a.webm", "Music", "u", "audio/webm", 1).typeLabel)
    }

    @Test fun `search ignores case, accents and word order`() {
        val file = SavedFile("Beyoncé - Halo.opus", "Music/MediaKeep", "content://x/1", "audio/ogg", 1)
        val halo = HistoryEntry(3, "bnVUHWCynig", "Halo", "Beyoncé", audio = FileOutcome(saved = file))
        val mix = HistoryEntry(2, "dQw4w9WgXcQ", "Never Gonna Give You Up", "Rick Astley", collection = "Mix - Rick Astley")
        val failed = HistoryEntry(1, "aaaaaaaaaaa", "Video aaaaaaaaaaa", audio = FileOutcome.failed(FailureReason.UNAVAILABLE, "gone"))
        val all = listOf(halo, mix, failed)
        assertEquals(all, all.search(""))
        assertEquals(all, all.search("   "))
        assertEquals(listOf(halo), all.search("beyonce"))
        assertEquals(listOf(halo), all.search("HALO  beyoncé"))
        assertEquals(listOf(halo), all.search(".opus"), "file names count")
        assertEquals(listOf(mix), all.search("mix astley"), "the list name counts")
        assertEquals(listOf(failed), all.search("aaaaaaa"), "the video id counts")
        assertEquals(emptyList(), all.search("halo astley"), "every word must match")
    }

    @Test fun `one prepared search answers every keystroke the same as a fresh one`() {
        val entries = (0 until 50).map { i ->
            HistoryEntry(i.toLong(), "id%09d".format(java.util.Locale.ROOT, i), if (i % 2 == 0) "Beyoncé live $i" else "Song $i", "Artist ${i % 5}")
        }
        val prepared = HistorySearch(entries)
        for (query in listOf("", "b", "be", "beyonce", "beyonce live 4", "artist 3", "song", "SONG 1", "nothing")) {
            assertEquals(entries.search(query), prepared.find(query), query)
        }
        assertEquals(25, prepared.find("beyonce").size)
    }

    @Test fun `unknown failure reasons from older versions read back as UNKNOWN`() {
        assertEquals(FailureReason.UNKNOWN, FileOutcome(failureReason = "REASON_FROM_THE_FUTURE").reason)
    }

    // ---------------------------------------------------------------- retry

    private val failedAudio = FileOutcome.failed(FailureReason.NETWORK, "timeout")
    private val failedVideo = FileOutcome.failed(FailureReason.STORAGE, "full")
    private fun h(audio: FileOutcome?, video: FileOutcome?, quality: String? = "P480") =
        HistoryEntry(1, id.value, "t", audio = audio, video = video, videoQuality = quality.takeIf { video != null })

    @Test fun `retry asks again only for what failed`() {
        assertEquals(DownloadOptions.videoOnly(VideoQuality.P480), h(FileOutcome.saved(audioFile), failedVideo).retryOptions(), "partial: never a second audio copy")
        assertEquals(DownloadOptions(saveAudio = true, video = VideoQuality.P480), h(failedAudio, failedVideo).retryOptions())
        assertEquals(DownloadOptions.AUDIO_ONLY, h(failedAudio, null).retryOptions())
        assertEquals(DownloadOptions.videoOnly(VideoQuality.BEST), h(null, failedVideo, quality = null).retryOptions())
    }
}
