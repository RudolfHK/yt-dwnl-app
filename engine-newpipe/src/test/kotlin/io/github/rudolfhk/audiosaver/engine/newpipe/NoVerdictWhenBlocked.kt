package io.github.rudolfhk.audiosaver.engine.newpipe

import io.github.rudolfhk.audiosaver.core.engine.AudioSaveException
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.VideoResult
import org.junit.AssumptionViolatedException
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * YouTube often answers servers in data centres (GitHub's runners) with "confirm you're not a bot"
 * or a rate limit. That says nothing about the app, so such a test ends as skipped, "no verdict",
 * instead of failed. Every other failure stays a failure.
 */
class NoVerdictWhenBlocked : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            try {
                base.evaluate()
            } catch (e: Throwable) {
                val blocked = generateSequence(e) { it.cause }.take(10).filterIsInstance<AudioSaveException>().firstOrNull { it.reason in BLOCKED }
                if (blocked != null) throw noVerdict(blocked.reason, blocked.detail)
                throw e
            }
        }
    }

    companion object {
        val BLOCKED = setOf(FailureReason.BOT_CHECK, FailureReason.RATE_LIMITED)

        fun noVerdict(reason: FailureReason, detail: String) =
            AssumptionViolatedException("No verdict: YouTube blocked this network ($reason: $detail)")

        /** The last state, unless YouTube blocked the download: then the test has no verdict. */
        fun List<DownloadState>.final(): DownloadState {
            val last = last()
            if (last is DownloadState.Failed && last.reason in BLOCKED) throw noVerdict(last.reason, last.detail)
            val video = (last as? DownloadState.Done)?.video
            if (video is VideoResult.Failed && video.reason in BLOCKED) throw noVerdict(video.reason, video.detail)
            return last
        }
    }
}
