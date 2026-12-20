package io.github.rudolfhk.audiosaver

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import io.github.rudolfhk.audiosaver.core.link.LinkParseResult
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.link.YouTubeLinkParser
import io.github.rudolfhk.audiosaver.core.pipeline.WorkQueue
import io.github.rudolfhk.audiosaver.ui.AudioSaverTheme
import io.github.rudolfhk.audiosaver.ui.ShareSheet

/**
 * "Share" from YouTube lands here: a small sheet over the app the user came from. Pick audio or
 * video, tap Download, and the sheet is gone while the download runs in the notification. Mixes,
 * playlists and anything that isn't a plain video link open the full app instead, as does
 * everything when "Quick save when sharing" is off.
 */
class ShareActivity : ComponentActivity() {

    private var pending: VideoId? = null

    /** Asked once per share at most, and only until the user has answered it. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { pending?.let(::enqueue) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val text = sharedText(intent)
        val parsed = text?.let(YouTubeLinkParser::parse)
        val app = audioSaverApp
        if (parsed !is LinkParseResult.Valid || !app.settings.current.quickShare) {
            openFullApp(text)
            return
        }
        val videoId = parsed.videoId
        setContent {
            AudioSaverTheme {
                ShareSheet(
                    videoId = videoId,
                    formats = app.formats,
                    audioFormat = app.settings.current.audioFormat,
                    history = app.controller.history,
                    busy = app.controller.isBusy,
                    onDownload = { download(videoId) },
                    onOpenApp = { openFullApp(text) },
                    onDismiss = ::finish,
                )
            }
        }
    }

    private fun download(videoId: VideoId) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (needsPermission && pending == null) {
            pending = videoId
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            enqueue(videoId)
        }
    }

    private fun enqueue(videoId: VideoId) {
        val app = audioSaverApp
        val settings = app.settings.current
        val options = app.formats.options(settings.processing()) ?: return
        val added = app.controller.enqueue(this, videoId, options, app.controller.history.lastTitle(videoId.value))
        val message = when (added) {
            WorkQueue.Added.StartNow -> getString(if (settings.reviewTags) R.string.share_started_review else R.string.share_started)
            is WorkQueue.Added.Waiting -> getString(R.string.queue_added, added.position)
            WorkQueue.Added.Duplicate -> getString(R.string.queue_duplicate)
        }
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    /** The whole app, with the link in its field: for lists, bad links, or when asked for. */
    private fun openFullApp(text: String?) {
        val open = Intent(this, MainActivity::class.java)
        if (text != null) open.setAction(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(open)
        finish()
    }

    companion object {
        fun sharedText(intent: Intent?): String? {
            if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true) return null
            return intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
        }
    }
}
