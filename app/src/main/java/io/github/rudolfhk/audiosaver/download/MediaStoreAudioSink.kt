package io.github.rudolfhk.audiosaver.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import io.github.rudolfhk.audiosaver.core.pipeline.AudioSink
import io.github.rudolfhk.audiosaver.core.pipeline.MediaKind
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Saves into the shared Music collection (Music/MediaKeep, or Music/MediaKeep/<Album>), with the
 * song's .lrc, or, for the optional MP4 and its .srt, Movies/MediaKeep, via MediaStore. No storage permission
 * needed on API 29+. The entry is created with IS_PENDING=1 so other apps never see a half-written
 * file, and on any failure or cancel the entry is deleted again.
 */
class MediaStoreAudioSink(context: Context) : AudioSink {

    private val resolver = context.applicationContext.contentResolver

    override suspend fun save(
        file: File,
        displayName: String,
        mimeType: String,
        metadata: TrackMetadata,
        subfolder: String?,
        kind: MediaKind,
    ): SavedAudio =
        withContext(Dispatchers.IO) {
            // subfolder is already sanitised by the pipeline (album names can contain anything)
            val base = if (kind == MediaKind.AUDIO || kind == MediaKind.LYRICS) RELATIVE_PATH else VIDEO_RELATIVE_PATH
            val relativePath = subfolder?.let { "$base/$it" } ?: base
            val pending = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = when (kind) {
                MediaKind.AUDIO -> resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), pending)
                // Videos go to the Video collection (Movies/), so galleries list them; still no permission needed.
                MediaKind.VIDEO -> resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), pending)
                MediaKind.SUBTITLE, MediaKind.LYRICS -> insertSubtitle(pending)
            } ?: throw IOException("MediaStore refused to create \"$displayName\" in $relativePath")
            try {
                copyInto(uri, file)
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                readBack(uri, mimeType)
            } catch (e: Throwable) {
                withContext(NonCancellable) { runCatching { resolver.delete(uri, null, null) } }
                throw e
            }
        }

    /**
     * A .srt belongs next to its video (Movies/MediaKeep), a .lrc next to its song (Music/MediaKeep),
     * where players look for them. Android 11+ accepts both there through the Files collection.
     * Android 10 only takes non-media files in Download/ and Documents/, so there they go to
     * Download/MediaKeep (checked by SubtitleOnDeviceTest on API 29 and 35). A phone that refuses
     * Movies/ or Music/ gets the same fallback.
     */
    private fun insertSubtitle(pending: ContentValues): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val nextToVideo = try {
                resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), pending)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (nextToVideo != null) return nextToVideo
        }
        pending.put(MediaStore.MediaColumns.RELATIVE_PATH, SUBTITLE_FALLBACK_PATH)
        return resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), pending)
    }

    private suspend fun copyInto(uri: Uri, file: File) {
        val out = resolver.openOutputStream(uri, "w") ?: throw IOException("Couldn't open $uri for writing")
        out.use { sink ->
            file.inputStream().use { source ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = source.read(buffer)
                    if (n < 0) break
                    sink.write(buffer, 0, n)
                }
            }
        }
    }

    /** Report what actually landed: MediaStore may have renamed the file to avoid a clash. */
    private fun readBack(uri: Uri, mimeType: String): SavedAudio {
        // Size straight from the stored file, not from the (lazily updated) SIZE column.
        val size = resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
            ?: throw IOException("Saved file can't be opened: $uri")
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
        resolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return SavedAudio(
                    displayName = cursor.getString(0),
                    location = cursor.getString(1)?.trimEnd('/') ?: RELATIVE_PATH,
                    uri = uri.toString(),
                    mimeType = mimeType,
                    sizeBytes = size,
                )
            }
        }
        throw IOException("Saved file is missing from MediaStore: $uri")
    }

    companion object {
        /**
         * The app's folder in Music/ and Movies/, named after the app ("Media Keep", without the
         * space so paths stay simple). Files saved under earlier names stay where they are:
         * "AudioSaver" (until Dec 2026), then "ReelTune".
         */
        const val FOLDER = "MediaKeep"
        val RELATIVE_PATH: String = "${Environment.DIRECTORY_MUSIC}/$FOLDER"
        val VIDEO_RELATIVE_PATH: String = "${Environment.DIRECTORY_MOVIES}/$FOLDER"
        val SUBTITLE_FALLBACK_PATH: String = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER"
    }
}
