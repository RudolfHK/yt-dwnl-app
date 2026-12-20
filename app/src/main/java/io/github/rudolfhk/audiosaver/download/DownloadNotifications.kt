package io.github.rudolfhk.audiosaver.download

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.rudolfhk.audiosaver.MainActivity
import io.github.rudolfhk.audiosaver.R
import io.github.rudolfhk.audiosaver.core.engine.explain
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.ItemStatus
import io.github.rudolfhk.audiosaver.core.pipeline.ProcessingStep
import io.github.rudolfhk.audiosaver.core.pipeline.VideoResult
import io.github.rudolfhk.audiosaver.ui.formatBytes
import io.github.rudolfhk.audiosaver.ui.label
import io.github.rudolfhk.audiosaver.ui.stepProgressText
import io.github.rudolfhk.audiosaver.ui.transferText

internal class DownloadNotifications(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    init {
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.notification_channel))
                .setDescription(context.getString(R.string.notification_channel_description))
                .build(),
        )
    }

    /** [waiting]: single videos queued behind this one, shown next to the app name. */
    fun progress(state: DownloadState?, waiting: Int = 0): Notification {
        val builder = base()
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, context.getString(R.string.cancel), cancelIntent())
        when (state) {
            is DownloadState.Downloading -> {
                builder.setContentTitle(state.title)
                val fraction = state.fraction
                val text = if (fraction != null && state.totalBytes != null) {
                    builder.setProgress(1000, (fraction * 1000).toInt(), false)
                    context.getString(
                        R.string.progress_known,
                        (fraction * 100).toInt(),
                        formatBytes(state.bytesDownloaded),
                        formatBytes(state.totalBytes!!),
                    )
                } else {
                    builder.setProgress(0, 0, true)
                    context.getString(R.string.progress_unknown, formatBytes(state.bytesDownloaded))
                }
                val withSpeed = listOfNotNull(text, transferText(context, state.bytesPerSecond, state.secondsLeft)).joinToString(" · ")
                // Parallel chunks in use: say so where the app name is ("3 connections").
                val connections = state.connections?.takeIf { it.connections > 1 }?.let { context.getString(R.string.notification_connections, it.connections) }
                listOfNotNull(connections, waitingText(waiting)).joinToString(" · ").ifEmpty { null }?.let(builder::setSubText)
                builder.setContentText(
                    when {
                        state.videoOnly -> context.getString(R.string.video_only_prefix, withSpeed)
                        state.withVideo -> context.getString(R.string.with_video_prefix, withSpeed)
                        else -> withSpeed
                    },
                )
            }
            is DownloadState.Saving -> builder.setContentTitle(state.title)
                .setContentText(context.getString(R.string.phase_saving))
                .setProgress(0, 0, true)
            is DownloadState.Merging -> builder.setContentTitle(state.title)
                .setContentText(context.getString(R.string.phase_merging))
                .setProgress(0, 0, true)
            is DownloadState.Processing -> {
                val fraction = state.fraction
                // From the share sheet the app isn't open: the notification is the way to the tag dialog.
                val step = if (state.step == ProcessingStep.WAITING_FOR_TAGS) R.string.notification_confirm_tags else state.step.label
                builder.setContentTitle(state.title)
                    .setContentText(listOfNotNull(context.getString(step), stepProgressText(context, fraction, state.secondsLeft)).joinToString(" "))
                if (fraction != null) builder.setProgress(1000, (fraction * 1000).toInt(), false) else builder.setProgress(0, 0, true)
            }
            else -> builder.setContentTitle(context.getString(R.string.phase_resolving)).setProgress(0, 0, true)
        }
        if (state !is DownloadState.Downloading) waitingText(waiting)?.let(builder::setSubText)
        return builder.build()
    }

    private fun waitingText(waiting: Int): String? =
        waiting.takeIf { it > 0 }?.let { context.resources.getQuantityString(R.plurals.notification_waiting, it, it) }

    fun updateProgress(state: DownloadState, waiting: Int = 0) = notify(PROGRESS_ID, progress(state, waiting))

    fun update(notification: Notification) = notify(PROGRESS_ID, notification)

    /** Android's time limit stopped the downloads: say what happened to the ones still waiting. */
    fun queueDropped(count: Int) = notify(
        QUEUE_DROPPED_ID,
        base()
            .setContentTitle(context.resources.getQuantityString(R.plurals.notification_queue_dropped_title, count, count))
            .setContentText(context.getString(R.string.notification_queue_dropped_text))
            .setAutoCancel(true)
            .build(),
    )

    fun result(state: DownloadState) {
        val notification = when (state) {
            is DownloadState.Done -> {
                val video = state.video
                val lines = listOfNotNull(
                    state.saved?.let { context.getString(R.string.notification_done, it.location) },
                    when (video) {
                        is VideoResult.Saved -> context.getString(R.string.notification_video_done, video.height, video.saved.location)
                        is VideoResult.Failed -> context.getString(R.string.notification_video_failed, video.reason.explain(video.detail).title)
                        null -> null
                    },
                )
                base()
                    .setContentTitle(state.saved?.displayName ?: (video as? VideoResult.Saved)?.saved?.displayName ?: context.getString(R.string.notification_failed))
                    .setContentText(lines.joinToString(" · "))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
                    .setAutoCancel(true)
                    .build()
            }
            is DownloadState.Failed -> {
                // Plain words first (what happened, what to do); the raw message stays in the app.
                val e = state.reason.explain(state.detail)
                base()
                    .setContentTitle(context.getString(R.string.notification_failed_title, e.title))
                    .setContentText(e.action)
                    .setStyle(NotificationCompat.BigTextStyle().bigText("${e.explanation}\n${e.action}"))
                    .setAutoCancel(true)
                    .build()
            }
            else -> return // cancelled by the user, or nothing happened: no need to tell them
        }
        // One result per video: queued downloads finishing one after another don't replace each other.
        val videoId = (state as? DownloadState.Done)?.videoId ?: (state as DownloadState.Failed).videoId
        notify(RESULT_ID_BASE + (videoId.value.hashCode() and 0xFFFF), notification)
    }

    /** "Song 3 of 12": overall bar = finished songs plus the current song's fraction. */
    fun batchProgress(state: BatchState?, waiting: Int = 0): Notification {
        val builder = base()
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, context.getString(R.string.cancel_all), cancelIntent())
        if (state == null || state.total == 0) {
            return builder.setContentTitle(context.getString(R.string.phase_resolving)).setProgress(0, 0, true).build()
        }
        val active = state.items.getOrNull(state.activeIndex)
        val current = (active?.status as? ItemStatus.Active)?.progress
        val currentFraction = (current as? DownloadState.Downloading)?.fraction ?: 0f
        val overall = ((state.processedCount + currentFraction) / state.total * 1000).toInt()
        val position = (state.activeIndex.takeIf { it >= 0 } ?: state.processedCount) + 1
        return builder
            .setContentTitle(context.getString(R.string.batch_progress, position.coerceAtMost(state.total), state.total))
            .setContentText(listOfNotNull(active?.entry?.item?.title ?: state.title, current?.let(::shortPhase)).joinToString(" · "))
            .setSubText(listOfNotNull(state.title, waitingText(waiting)).joinToString(" · "))
            .setProgress(1000, overall, false)
            .build()
    }

    /** "45% · 1.2 MB/s · 5 s left" for the song a batch is on; null when there's nothing useful to add. */
    private fun shortPhase(state: DownloadState): String? = when (state) {
        is DownloadState.Downloading -> listOfNotNull(
            state.fraction?.let { context.getString(R.string.percent, (it * 100).toInt()) },
            transferText(context, state.bytesPerSecond, state.secondsLeft),
        ).joinToString(" · ").ifEmpty { null }
        is DownloadState.Processing -> listOfNotNull(context.getString(state.step.label), stepProgressText(context, state.fraction, state.secondsLeft)).joinToString(" ")
        else -> null
    }

    fun updateBatchProgress(state: BatchState, waiting: Int = 0) = notify(PROGRESS_ID, batchProgress(state, waiting))

    fun batchResult(state: BatchState) {
        if (state.savedCount == 0 && state.failedCount == 0) return // cancelled before anything happened
        val summary: String = context.getString(R.string.batch_summary, state.savedCount, state.failedCount)
        notify(
            BATCH_RESULT_ID,
            base()
                .setContentTitle(state.title)
                .setContentText(summary)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun base() = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(ContextCompat.getColor(context, R.color.brand_orange))
        .setContentIntent(openAppIntent())

    @SuppressLint("MissingPermission") // checked right here
    private fun notify(id: Int, notification: Notification) {
        // A declined permission only hides the notification; the download itself continues.
        // (Before API 33 the permission doesn't exist and checkSelfPermission would report "denied".)
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (allowed) manager.notify(id, notification)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun cancelIntent(): PendingIntent = PendingIntent.getService(
        context,
        1,
        DownloadService.cancelIntent(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL_ID = "downloads"
        const val PROGRESS_ID = 1
        private const val BATCH_RESULT_ID = 2
        private const val QUEUE_DROPPED_ID = 3
        private const val RESULT_ID_BASE = 0x10000
    }
}
