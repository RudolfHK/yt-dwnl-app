package io.github.rudolfhk.audiosaver.core.update

import io.github.rudolfhk.audiosaver.core.engine.CollectionItem
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.link.CollectionKind
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.BatchEntry
import io.github.rudolfhk.audiosaver.core.pipeline.BatchItemState
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.ItemStatus
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.pipeline.TrackContext
import io.github.rudolfhk.audiosaver.core.pipeline.VideoResult
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OldExtractorTest {

    private val id = VideoId.of("aqz-KE-bpKQ")
    private val built = LocalDate.of(2026, 12, 19)
    private val build = BuildInfo("1.0.0", "0123456 (2026-12-15)", built)
    private val app = Release("v1.0.1", "Media Keep 1.0.1", "https://github.com/x", Instant.EPOCH)
    private val extractor = Release("v0.28.0", "v0.28.0", "https://github.com/y", Instant.EPOCH)
    private val refused = "Stream host answered HTTP 403 - the stream URL was refused (tried: GET)"
    private val song = SavedAudio("Song.opus", "Music/MediaKeep", "content://1", "audio/ogg", 1)

    // ---------------------------------------------------------------- is it old?

    @Test fun `a newer app or extractor on GitHub makes this one old`() {
        assertEquals(UpdateAdvice(app, certain = true), OldExtractor.advice(UpdateStatus(app, extractor), build, built))
        assertEquals(UpdateAdvice(app, certain = true), OldExtractor.advice(UpdateStatus(app, null), build, built))
        assertEquals(UpdateAdvice(null, certain = true), OldExtractor.advice(UpdateStatus(null, extractor), build, built), "no app version with it yet")
    }

    @Test fun `nothing newer means nobody has a fix, however old it is`() {
        assertNull(OldExtractor.advice(UpdateStatus(null, null), build, built.plusYears(1)))
    }

    @Test fun `without an answer from GitHub its age decides`() {
        assertNull(OldExtractor.advice(null, build, built))
        assertNull(OldExtractor.advice(null, build, built.plusDays(60)))
        assertEquals(UpdateAdvice(null, certain = false), OldExtractor.advice(null, build, built.plusDays(61)))
        assertNull(OldExtractor.advice(null, build, built.minusYears(1)), "a phone with a wrong clock")
    }

    // ---------------------------------------------------------------- did it cause the error?

    @Test fun `only errors that an old extractor causes`() {
        val causes = FailureReason.entries.filter { OldExtractor.mayCause(it, "some detail") }
        assertEquals(listOf(FailureReason.NO_AUDIO_STREAM, FailureReason.EXTRACTOR_BROKEN), causes)
        assertTrue(OldExtractor.mayCause(FailureReason.DOWNLOAD_FAILED, refused))
        assertFalse(OldExtractor.mayCause(FailureReason.DOWNLOAD_FAILED, "Stream host answered HTTP 500"))
        assertFalse(OldExtractor.mayCause(FailureReason.STORAGE, "4403 HTTP 403 bytes"), "the reason decides first")
    }

    @Test fun `a single download, also when only its video failed`() {
        assertTrue(OldExtractor.mayCause(DownloadState.Failed(id, FailureReason.EXTRACTOR_BROKEN, "x")))
        assertFalse(OldExtractor.mayCause(DownloadState.Failed(id, FailureReason.NETWORK, "x")))
        assertTrue(OldExtractor.mayCause(DownloadState.Done(id, song, null, VideoResult.Failed(FailureReason.DOWNLOAD_FAILED, refused))))
        assertFalse(OldExtractor.mayCause(DownloadState.Done(id, song, null, VideoResult.Failed(FailureReason.STORAGE, "x"))))
        assertFalse(OldExtractor.mayCause(DownloadState.Done(id, song, null)))
        assertFalse(OldExtractor.mayCause(DownloadState.Resolving(id)))
    }

    @Test fun `a list, once it is finished`() {
        fun batch(finished: Boolean, vararg status: ItemStatus) = BatchState(
            "Mix", CollectionKind.MIX,
            status.map { BatchItemState(BatchEntry(CollectionItem(id, "Song", null, null), TrackContext.NONE), it) }, finished,
        )
        val broken = ItemStatus.Failed(FailureReason.EXTRACTOR_BROKEN, "x")
        val saved = ItemStatus.Saved(song, null)
        assertTrue(OldExtractor.mayCause(batch(true, saved, broken)))
        assertFalse(OldExtractor.mayCause(batch(false, saved, broken, ItemStatus.Queued)), "still running")
        assertFalse(OldExtractor.mayCause(batch(true, saved, ItemStatus.Failed(FailureReason.NETWORK, "x"), ItemStatus.Cancelled)))
        assertTrue(OldExtractor.mayCause(batch(true, ItemStatus.Saved(song, null, VideoResult.Failed(FailureReason.DOWNLOAD_FAILED, refused)))))
    }
}
