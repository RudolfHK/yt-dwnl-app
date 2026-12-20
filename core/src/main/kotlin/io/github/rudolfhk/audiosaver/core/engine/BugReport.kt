package io.github.rudolfhk.audiosaver.core.engine

/** Facts about this install for a bug report. Nothing about the user: no account, no history. */
data class DeviceInfo(
    val appVersion: String,
    val buildDate: String,
    val extractorVersion: String,
    val androidRelease: String,
    val sdk: Int,
    val device: String,
)

/**
 * The text "Copy for a bug report" puts on the clipboard. It only goes where the user pastes it:
 * the app sends nothing anywhere. Addresses that YouTube puts into stream links (`ip=`) are hidden,
 * because bug reports are usually public.
 */
object BugReport {

    private const val MAX_DETAIL = 4000
    private val IP_PARAMETER = Regex("""([?&]ip=)[^&\s]+""")
    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

    fun text(info: DeviceInfo, reason: FailureReason, detail: String, videoId: String?): String = buildString {
        appendLine("Media Keep bug report")
        appendLine("App: ${info.appVersion} (built ${info.buildDate})")
        appendLine("NewPipeExtractor: ${info.extractorVersion}")
        appendLine("Android: ${info.androidRelease} (API ${info.sdk})")
        appendLine("Device: ${info.device}")
        videoId?.let { appendLine("Video: https://youtu.be/$it") }
        appendLine("Failure: ${reason.userTitle} (${reason.name})")
        appendLine("Detail:")
        val cleaned = redact(detail.trim())
        append(if (cleaned.length > MAX_DETAIL) cleaned.take(MAX_DETAIL) + "\n[cut after $MAX_DETAIL characters]" else cleaned)
    }

    fun redact(text: String): String =
        IPV4.replace(IP_PARAMETER.replace(text) { it.groupValues[1] + "hidden" }, "x.x.x.x")
}
