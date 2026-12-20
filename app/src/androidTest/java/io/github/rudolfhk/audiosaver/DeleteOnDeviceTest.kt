package io.github.rudolfhk.audiosaver

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.core.pipeline.AudioDownloadPipeline
import io.github.rudolfhk.audiosaver.core.pipeline.MediaKind
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import io.github.rudolfhk.audiosaver.download.MediaStoreAudioSink
import io.github.rudolfhk.audiosaver.media.DeleteResult
import io.github.rudolfhk.audiosaver.media.MediaFiles
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** "Delete the files too" in the history, on a real system: files the app saved go without a question, .lrc and .srt included. */
@RunWith(AndroidJUnit4::class)
class DeleteOnDeviceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val work = File(context.cacheDir, "delete-test").apply { deleteRecursively(); mkdirs() }
    private val left = mutableListOf<Uri>()

    @After fun cleanUp() {
        left.forEach { runCatching { resolver.delete(it, null, null) } }
        work.deleteRecursively()
    }

    private fun save(name: String, mime: String, kind: MediaKind): Uri = runBlocking {
        val file = File(work, name).apply { writeBytes(ByteArray(4096) { it.toByte() }) }
        Uri.parse(MediaStoreAudioSink(context).save(file, name, mime, TrackMetadata("Delete test", null, null, null), null, kind).uri)
            .also { left += it }
    }

    private fun exists(uri: Uri): Boolean = resolver.query(uri, null, null, null, null)?.use { it.count > 0 } ?: false

    @Test fun ownFilesAreDeletedWithoutAQuestion() {
        val audio = save("Media Keep delete test.m4a", "audio/mp4", MediaKind.AUDIO)
        val video = save("Media Keep delete test.mp4", "video/mp4", MediaKind.VIDEO)
        // The .lrc and .srt live in the Files or Downloads collection, not with the media.
        val lyrics = save("Media Keep delete test.lrc", AudioDownloadPipeline.LRC_MIME, MediaKind.LYRICS)
        val subtitles = save("Media Keep delete test.en.srt", AudioDownloadPipeline.SRT_MIME, MediaKind.SUBTITLE)
        val result = MediaFiles.delete(resolver, listOf(audio, video, lyrics, subtitles))
        assertEquals(DeleteResult.Done(goneAlready = 0), result)
        listOf(audio, video, lyrics, subtitles).forEach { assertEquals("$it still there", false, exists(it)) }
        assertNull(runCatching { resolver.openFileDescriptor(audio, "r") }.getOrNull())
    }

    /** Deleted in another app first: no system question, no error, just counted. */
    @Test fun aFileThatIsGoneAlreadyCountsAsDeleted() {
        val audio = save("Media Keep gone test.m4a", "audio/mp4", MediaKind.AUDIO)
        resolver.delete(audio, null, null)
        assertEquals(DeleteResult.Done(goneAlready = 1), MediaFiles.delete(resolver, listOf(audio)))
    }

    @Test fun aGoneFileDoesNotStopTheOthers() {
        val gone = save("Media Keep gone first.m4a", "audio/mp4", MediaKind.AUDIO)
        resolver.delete(gone, null, null)
        val video = save("Media Keep still here.mp4", "video/mp4", MediaKind.VIDEO)
        assertEquals(DeleteResult.Done(goneAlready = 1), MediaFiles.delete(resolver, listOf(gone, video)))
        assertEquals(false, exists(video))
    }
}
