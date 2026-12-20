package io.github.rudolfhk.audiosaver.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BugReportTest {

    private val info = DeviceInfo("1.4", "2026-12-20", "v0.26.5", "15", 35, "Google Pixel 8")

    @Test fun `everything a maintainer needs, in a fixed order`() {
        val text = BugReport.text(info, FailureReason.UNAVAILABLE, "Got error ERROR: \"Video unavailable\"", "dQw4w9WgXcQ")
        assertEquals(
            """
            Media Keep bug report
            App: 1.4 (built 2026-12-20)
            NewPipeExtractor: v0.26.5
            Android: 15 (API 35)
            Device: Google Pixel 8
            Video: https://youtu.be/dQw4w9WgXcQ
            Failure: ${FailureReason.UNAVAILABLE.userTitle} (UNAVAILABLE)
            Detail:
            Got error ERROR: "Video unavailable"
            """.trimIndent(),
            text,
        )
    }

    @Test fun `no video line for failures without a video`() {
        val text = BugReport.text(info, FailureReason.NETWORK, "timeout", null)
        assertTrue("Video:" !in text, text)
    }

    @Test fun `addresses in stream links are hidden`() {
        val detail = "HTTP 403 for https://rr1.googlevideo.com/videoplayback?expire=1&ip=2a02:810d:1234::1&id=o-A&itag=140 " +
            "via 192.168.1.20, other ip=203.0.113.7 stays a word"
        val redacted = BugReport.redact(detail)
        assertTrue("2a02:810d" !in redacted && "&ip=hidden&id=o-A" in redacted, redacted)
        assertTrue("192.168.1.20" !in redacted && "via x.x.x.x," in redacted, redacted)
        assertTrue("203.0.113.7" !in redacted, redacted)
    }

    @Test fun `very long details are cut`() {
        val text = BugReport.text(info, FailureReason.UNKNOWN, "a".repeat(10_000), null)
        assertTrue(text.endsWith("[cut after 4000 characters]"), text.takeLast(80))
        assertTrue(text.length < 4300)
    }
}
