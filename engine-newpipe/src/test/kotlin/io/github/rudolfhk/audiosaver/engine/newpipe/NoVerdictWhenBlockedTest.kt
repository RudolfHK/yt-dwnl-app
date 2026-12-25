package io.github.rudolfhk.audiosaver.engine.newpipe

import io.github.rudolfhk.audiosaver.core.engine.AudioSaveException
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.engine.newpipe.NoVerdictWhenBlocked.Companion.final
import org.junit.AssumptionViolatedException
import org.junit.runner.Description
import org.junit.runners.model.Statement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NoVerdictWhenBlockedTest {

    private fun run(error: Throwable) = NoVerdictWhenBlocked()
        .apply(object : Statement() { override fun evaluate() = throw error }, Description.EMPTY)
        .evaluate()

    @Test fun `a bot check is no verdict`() {
        val skipped = assertFailsWith<AssumptionViolatedException> { run(AudioSaveException(FailureReason.BOT_CHECK, "Sign in to confirm")) }
        assertTrue(skipped.message!!.startsWith("No verdict"), skipped.message)
    }

    @Test fun `a rate limit deep inside another error is no verdict`() {
        assertFailsWith<AssumptionViolatedException> {
            run(IllegalStateException("wrapped", AudioSaveException(FailureReason.RATE_LIMITED, "429")))
        }
    }

    @Test fun `real failures stay failures`() {
        val broken = AudioSaveException(FailureReason.EXTRACTOR_BROKEN, "signature")
        assertSame(broken, assertFailsWith<AudioSaveException> { run(broken) })
        val wrong = AssertionError("expected m4a")
        assertSame(wrong, assertFailsWith<AssertionError> { run(wrong) })
    }

    @Test fun `a blocked pipeline run is no verdict, other endings pass through`() {
        val id = VideoId.of("aqz-KE-bpKQ")
        assertFailsWith<AssumptionViolatedException> { listOf(DownloadState.Failed(id, FailureReason.BOT_CHECK, "bot")).final() }
        val unavailable = DownloadState.Failed(id, FailureReason.UNAVAILABLE, "gone")
        assertEquals(unavailable, listOf(unavailable).final())
    }
}
