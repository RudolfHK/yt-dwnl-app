package io.github.rudolfhk.audiosaver.core.update

import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.ItemStatus
import io.github.rudolfhk.audiosaver.core.pipeline.VideoResult
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** This build reads YouTube with an old extractor, so an update is worth it. */
data class UpdateAdvice(
    /** The newer app version, when it is out already. */
    val release: Release?,
    /** GitHub has something newer. False: only the extractor's age says so. */
    val certain: Boolean,
)

/**
 * When the app offers automatic updates next to a failed download: the error looks like YouTube
 * changed something, and this build's extractor is out of date. With a current extractor there is no
 * fix to update to, so nothing is offered.
 */
object OldExtractor {

    /** Without an answer from GitHub (checks are off, or it was never reached), older than this is old. */
    const val MAX_AGE_DAYS = 60L

    /** [status]: the last answer from GitHub, null without one. Null result: the extractor is current. */
    fun advice(status: UpdateStatus?, build: BuildInfo, today: LocalDate): UpdateAdvice? = when {
        status == null ->
            if (ChronoUnit.DAYS.between(build.extractorDate, today) > MAX_AGE_DAYS) UpdateAdvice(release = null, certain = false) else null
        status.anything -> UpdateAdvice(status.appUpdate, certain = true)
        else -> null
    }

    /** Errors an old extractor causes, as opposed to the network, the storage or the video itself. */
    fun mayCause(reason: FailureReason, detail: String): Boolean = when (reason) {
        FailureReason.EXTRACTOR_BROKEN, FailureReason.NO_AUDIO_STREAM -> true
        // Links to the files that an old extractor puts together, refused in every request style.
        FailureReason.DOWNLOAD_FAILED -> "HTTP 403" in detail
        else -> false
    }

    /** The download failed that way, or the video next to a saved song did. */
    fun mayCause(state: DownloadState): Boolean = when (state) {
        is DownloadState.Failed -> mayCause(state.reason, state.detail)
        is DownloadState.Done -> mayCause(state.video)
        else -> false
    }

    /** At least one song of a finished list failed that way. */
    fun mayCause(batch: BatchState): Boolean = batch.finished && batch.items.any { item ->
        when (val status = item.status) {
            is ItemStatus.Failed -> mayCause(status.reason, status.detail)
            is ItemStatus.Saved -> mayCause(status.video)
            else -> false
        }
    }

    private fun mayCause(video: VideoResult?): Boolean = video is VideoResult.Failed && mayCause(video.reason, video.detail)
}
