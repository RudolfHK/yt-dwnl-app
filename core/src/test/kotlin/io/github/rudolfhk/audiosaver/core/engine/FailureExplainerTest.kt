package io.github.rudolfhk.audiosaver.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FailureExplainerTest {

    private fun title(reason: FailureReason, detail: String) = FailureExplainer.explain(reason, detail).title

    @Test fun `every reason has a complete explanation that agrees on retrying`() {
        for (reason in FailureReason.entries) {
            val e = FailureExplainer.explain(reason, "whatever the library said")
            assertTrue(e.title.isNotBlank() && e.explanation.isNotBlank() && e.action.isNotBlank(), "$reason: $e")
            assertEquals(reason.retryable, e.retryable, "$reason")
            assertTrue(e.title.length <= 45, "titles stay short: ${e.title}")
        }
    }

    @Test fun `network problems are told apart by the actual exception text`() {
        // As HttpAudioDownloader reports them ("Class: message") and as NewPipe does (message only).
        assertEquals("No internet connection", title(FailureReason.NETWORK, "UnknownHostException: Unable to resolve host \"rr3---sn-4g5e6nzz.googlevideo.com\": No address associated with hostname"))
        assertEquals("No internet connection", title(FailureReason.NETWORK, "Unable to resolve host \"www.youtube.com\""))
        assertEquals("The connection timed out", title(FailureReason.NETWORK, "SocketTimeoutException: timeout"))
        assertEquals("The connection timed out", title(FailureReason.NETWORK, "SocketTimeoutException: Read timed out"))
        assertEquals("Couldn't open a secure connection", title(FailureReason.NETWORK, "SSLHandshakeException: Chain validation failed"))
        assertEquals("The connection was interrupted", title(FailureReason.NETWORK, "SocketException: Connection reset"))
    }

    @Test fun `download failures by http status and by what went wrong`() {
        assertEquals(
            "YouTube refused the download",
            title(FailureReason.DOWNLOAD_FAILED, "Stream host answered HTTP 403 - the stream URL was refused (expired, or YouTube blocked this client). Retrying re-resolves it. (tried: player, header)"),
        )
        assertEquals("The file is gone from YouTube's servers", title(FailureReason.DOWNLOAD_FAILED, "Stream host answered HTTP 404 - the stream no longer exists."))
        assertEquals("YouTube's server had a problem", title(FailureReason.DOWNLOAD_FAILED, "Stream host answered HTTP 503"))
        assertEquals("Couldn't combine picture and sound", title(FailureReason.DOWNLOAD_FAILED, "Couldn't merge video and audio: The video stream has no sample description"))
        assertEquals("The download stopped before it was complete", title(FailureReason.DOWNLOAD_FAILED, "Received 1048576 of 4194304 bytes"))
        assertEquals("The download stopped before it was complete", title(FailureReason.DOWNLOAD_FAILED, "Stream host ignored the range parameter"))
        assertEquals("Android stopped the download", title(FailureReason.DOWNLOAD_FAILED, "Android stopped the background download (foreground-service time limit reached)."))
        assertEquals("The download failed", title(FailureReason.DOWNLOAD_FAILED, "Invalid URL: not a url"))
    }

    @Test fun `storage problems`() {
        assertEquals("Your phone's storage is full", title(FailureReason.STORAGE, "write failed: ENOSPC (No space left on device)"))
        assertEquals("Your phone's storage is full", title(FailureReason.STORAGE, "Not enough free space for the 1080p video: it needs about 900 MB while working, 120 MB are free."))
        assertEquals("Android didn't allow saving the file", title(FailureReason.STORAGE, "Permission denied"))
        assertEquals("Couldn't save the file", title(FailureReason.STORAGE, "MediaStore refused to create \"x.mp3\" in Music/MediaKeep"))
    }

    @Test fun `the http status shown is the real one`() {
        assertTrue(FailureExplainer.explain(FailureReason.DOWNLOAD_FAILED, "Stream host answered HTTP 502").explanation.contains("HTTP 502"))
    }

    @Test fun `things that can't be fixed by retrying say so`() {
        for (reason in listOf(FailureReason.PRIVATE, FailureReason.AGE_RESTRICTED, FailureReason.PAID_OR_MEMBERS_ONLY, FailureReason.REGION_LOCKED)) {
            val e = reason.explain("")
            assertTrue(!e.retryable && "can't be downloaded" in e.action + e.explanation, "$reason: $e")
        }
    }
}
