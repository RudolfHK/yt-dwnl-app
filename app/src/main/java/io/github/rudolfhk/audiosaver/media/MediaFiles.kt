package io.github.rudolfhk.audiosaver.media

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** How deleting saved files went. */
sealed interface DeleteResult {
    /** Every file is gone (a file deleted earlier in another app counts as gone). */
    data object Done : DeleteResult

    /**
     * Android wants the user to agree first, e.g. for files saved before the app was reinstalled.
     * Show [request]; on OK, call [MediaFiles.delete] again with the same files.
     */
    class NeedsConsent(val request: IntentSender) : DeleteResult

    class Failed(val message: String) : DeleteResult
}

/** Deletes files the app saved through MediaStore. No storage permission involved. */
object MediaFiles {

    fun delete(resolver: ContentResolver, uris: List<Uri>): DeleteResult {
        val refused = mutableListOf<Uri>()
        for (uri in uris) {
            try {
                // 0 rows means it is gone already: that is what the user wants, too.
                resolver.delete(uri, null, null)
            } catch (e: SecurityException) {
                // Android 10: one file at a time, through the system's own question.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && e is RecoverableSecurityException) {
                    return DeleteResult.NeedsConsent(e.userAction.actionIntent.intentSender)
                }
                refused += uri
            } catch (e: IllegalArgumentException) {
                // Not a MediaStore address (e.g. from a test build): nothing this app can delete.
                return DeleteResult.Failed(e.message ?: "Unknown file $uri")
            }
        }
        if (refused.isEmpty()) return DeleteResult.Done
        // Android 11+: one question for all the files the app doesn't own any more.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return DeleteResult.NeedsConsent(MediaStore.createDeleteRequest(resolver, refused).intentSender)
        }
        return DeleteResult.Failed("Android didn't allow deleting ${refused.size} file(s).")
    }
}
