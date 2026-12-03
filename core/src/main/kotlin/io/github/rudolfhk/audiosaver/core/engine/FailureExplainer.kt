package io.github.rudolfhk.audiosaver.core.engine

/**
 * A failure in words a user can act on: what happened ([title], [explanation]) and what to do
 * ([action]). The raw technical message is not part of it - the UI keeps showing that separately
 * ("Technical details"), because it's what a bug report needs.
 */
data class FailureExplanation(
    val title: String,
    val explanation: String,
    val action: String,
    /** False when retrying can't help (private, age-restricted, ...). */
    val retryable: Boolean,
)

/**
 * Turns a [FailureReason] plus the library's own message into a [FailureExplanation]. The reason
 * picks the general story; well-known message patterns (HTTP status, no network, timeouts, full
 * storage) make it specific. Unknown messages fall back to the reason's story, never to nothing.
 */
object FailureExplainer {

    fun explain(reason: FailureReason, detail: String): FailureExplanation {
        val text = detail.lowercase()
        return when (reason) {
            FailureReason.NETWORK -> network(text)
            FailureReason.DOWNLOAD_FAILED -> downloadFailed(text)
            FailureReason.STORAGE -> storage(text)
            FailureReason.RATE_LIMITED -> FailureExplanation(
                "YouTube is limiting downloads for now",
                "Your network made a lot of requests in a short time, so YouTube is slowing them down.",
                "Wait 15-30 minutes, or switch between Wi-Fi and mobile data, then tap Retry.",
                retryable = true,
            )
            FailureReason.BOT_CHECK -> FailureExplanation(
                "YouTube wants to check you're not a bot",
                "YouTube is suspicious of your network - VPNs, public Wi-Fi and many downloads in a row often cause this.",
                "Turn off any VPN, switch networks or wait a while, then tap Retry.",
                retryable = true,
            )
            FailureReason.AGE_RESTRICTED -> FailureExplanation(
                "This video is age-restricted",
                "YouTube only shows it to signed-in adults, and this app never signs in to an account.",
                "It can't be downloaded with this app.",
                retryable = false,
            )
            FailureReason.PRIVATE -> FailureExplanation(
                "This video is private",
                "Only people the uploader invited can watch it.",
                "It can't be downloaded. Check that you copied the right link.",
                retryable = false,
            )
            FailureReason.REGION_LOCKED -> FailureExplanation(
                "Not available in your country",
                "The uploader or YouTube blocked this video in your region.",
                "It can't be downloaded from where you are.",
                retryable = false,
            )
            FailureReason.UNAVAILABLE -> FailureExplanation(
                "This video isn't available",
                "It was removed, made private, or the link is incomplete.",
                "Open the link in the YouTube app to check it still plays.",
                retryable = false,
            )
            FailureReason.PAID_OR_MEMBERS_ONLY -> FailureExplanation(
                "Paid or members-only video",
                "It needs a purchase, YouTube Premium or a channel membership.",
                "This app doesn't sign in or get around paywalls, so it can't be downloaded.",
                retryable = false,
            )
            FailureReason.LIVE_STREAM -> FailureExplanation(
                "Live streams can't be saved",
                "This video is live right now; there's no finished file yet.",
                "Try again once the stream has ended and YouTube offers the recording.",
                retryable = false,
            )
            FailureReason.NO_AUDIO_STREAM -> FailureExplanation(
                "YouTube offered no audio to download",
                "This is usually temporary, or YouTube changed something the app doesn't understand yet.",
                "Tap Retry later. If it keeps happening, install the next app update.",
                retryable = true,
            )
            FailureReason.NO_VIDEO_STREAM -> FailureExplanation(
                "No MP4 version of this video",
                "YouTube didn't offer this video in the H.264/MP4 format the app needs for an MP4 file.",
                "Try another video quality, or save just the audio.",
                retryable = true,
            )
            FailureReason.EXTRACTOR_BROKEN -> FailureExplanation(
                "YouTube changed something",
                "The part of the app that reads YouTube pages doesn't understand YouTube's latest change yet.",
                "Tap Retry later, and install the next app update when it's available.",
                retryable = true,
            )
            FailureReason.UNKNOWN -> FailureExplanation(
                "Something unexpected went wrong",
                "The app hit a problem it didn't expect.",
                "Tap Retry. If it keeps happening, copy the technical details into a bug report.",
                retryable = true,
            )
        }
    }

    private fun network(text: String): FailureExplanation = when {
        "unable to resolve host" in text || "unknownhost" in text || "no address associated" in text -> FailureExplanation(
            "No internet connection",
            "Your phone couldn't reach YouTube at all.",
            "Check Wi-Fi or mobile data (and airplane mode), then tap Retry.",
            retryable = true,
        )
        "timeout" in text || "timed out" in text -> FailureExplanation(
            "The connection timed out",
            "YouTube didn't answer in time - usually a weak or overloaded connection.",
            "Tap Retry, ideally on a stronger connection or Wi-Fi.",
            retryable = true,
        )
        "ssl" in text || "certificate" in text || "trust anchor" in text || "handshake" in text -> FailureExplanation(
            "Couldn't open a secure connection",
            "Something between your phone and YouTube interfered - often a public Wi-Fi login page or a filtering network.",
            "If you're on public Wi-Fi, open a browser and log in first; otherwise switch networks and tap Retry.",
            retryable = true,
        )
        else -> FailureExplanation(
            "The connection was interrupted",
            "The connection to YouTube dropped during the download.",
            "Check your connection and tap Retry - it starts over cleanly.",
            retryable = true,
        )
    }

    private fun downloadFailed(text: String): FailureExplanation {
        val status = Regex("""http (\d{3})""").find(text)?.groupValues?.get(1)?.toInt()
        return when {
            status == 403 -> FailureExplanation(
                "YouTube refused the download",
                "The download link expired or YouTube blocked this request.",
                "Tap Retry - it asks YouTube for a fresh link. If it keeps happening, wait a while or switch networks.",
                retryable = true,
            )
            status == 404 || status == 410 -> FailureExplanation(
                "The file is gone from YouTube's servers",
                "The download link pointed to a file YouTube no longer serves.",
                "Tap Retry - it asks YouTube for a fresh link.",
                retryable = true,
            )
            status != null && status >= 500 -> FailureExplanation(
                "YouTube's server had a problem",
                "YouTube answered with an error on its side (HTTP $status).",
                "Wait a minute and tap Retry.",
                retryable = true,
            )
            "merge" in text -> FailureExplanation(
                "Couldn't combine picture and sound",
                "The video and its sound were downloaded, but couldn't be joined into one MP4.",
                "Tap Retry, or pick another video quality.",
                retryable = true,
            )
            "time limit" in text -> FailureExplanation(
                "Android stopped the download",
                "Android limits how long apps may download in the background, and that limit was reached.",
                "Open the app and tap Retry; keeping it open helps.",
                retryable = true,
            )
            ("received" in text && " of " in text) || "range" in text -> FailureExplanation(
                "The download stopped before it was complete",
                "YouTube's server ended the transfer early or answered in an unexpected way.",
                "Tap Retry - it starts over cleanly.",
                retryable = true,
            )
            else -> FailureExplanation(
                "The download failed",
                "YouTube's server didn't deliver the file.",
                "Tap Retry. If it keeps happening, wait a while or switch networks.",
                retryable = true,
            )
        }
    }

    private fun storage(text: String): FailureExplanation = when {
        "enospc" in text || "no space" in text || "not enough free space" in text -> FailureExplanation(
            "Your phone's storage is full",
            "There wasn't enough free space to save the file.",
            "Free up some space (old videos and downloads are the biggest), then tap Retry.",
            retryable = true,
        )
        "permission" in text || "eacces" in text || "not allowed" in text -> FailureExplanation(
            "Android didn't allow saving the file",
            "The phone refused to let the app write to its Music or Movies folder.",
            "Tap Retry. If it keeps happening, restart the phone and try again.",
            retryable = true,
        )
        else -> FailureExplanation(
            "Couldn't save the file",
            "The download worked, but writing the file to the phone's storage failed.",
            "Make sure there's free space, then tap Retry.",
            retryable = true,
        )
    }
}

/** Shorthand for [FailureExplainer.explain]. */
fun FailureReason.explain(detail: String): FailureExplanation = FailureExplainer.explain(this, detail)
