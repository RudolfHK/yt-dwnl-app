package io.github.rudolfhk.audiosaver.media

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** How deleting saved files went. */
sealed interface DeleteResult {
    /**
     * Every file the app can reach is gone. [goneAlready] counts the files Android no longer shows
     * to the app, usually because they were deleted in another app.
     */
    data class Done(val goneAlready: Int = 0) : DeleteResult

    /**
     * Android wants the user to agree first. Show [request]. On OK, Android 11+ has deleted the
     * files itself, Android 10 has only allowed one file: call [MediaFiles.delete] again.
     */
    class NeedsConsent(val request: IntentSender) : DeleteResult {
        override fun toString() = "NeedsConsent"
    }

    data class Failed(val message: String) : DeleteResult
}

/** Deletes files the app saved through MediaStore. No storage permission involved. */
object MediaFiles {

    fun delete(resolver: ContentResolver, uris: List<Uri>): DeleteResult {
        val refused = mutableListOf<Uri>()
        var goneAlready = 0
        for (uri in uris) {
            try {
                if (resolver.delete(uri, null, null) == 0) goneAlready++
            } catch (e: RecoverableSecurityException) {
                // Android shows the file to the app but it isn't the app's any more.
                // Android 10: one file at a time, through the system's own question.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    return DeleteResult.NeedsConsent(e.userAction.actionIntent.intentSender)
                }
                refused += uri
            } catch (_: SecurityException) {
                // MediaStore answers this for rows the app can't see. Without a storage permission
                // that means the file is gone already: deleted in another app or by a rescan.
                goneAlready++
            } catch (e: IllegalArgumentException) {
                // Not a MediaStore address (e.g. from a test build): nothing this app can delete.
                return DeleteResult.Failed(e.message ?: "Unknown file $uri")
            }
        }
        if (refused.isEmpty()) return DeleteResult.Done(goneAlready)
        // Android 11+: one question for all the files the app doesn't own any more.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return try {
                DeleteResult.NeedsConsent(MediaStore.createDeleteRequest(resolver, refused).intentSender)
            } catch (e: IllegalArgumentException) {
                // Android only asks about audio, video, image and subtitle rows.
                DeleteResult.Failed(e.message ?: "Android didn't allow deleting ${refused.size} file(s).")
            }
        }
        return DeleteResult.Failed("Android didn't allow deleting ${refused.size} file(s).")
    }
}
