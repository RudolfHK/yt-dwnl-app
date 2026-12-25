package io.github.rudolfhk.audiosaver.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import io.github.rudolfhk.audiosaver.audioSaverApp
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.ItemStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Foreground service (type dataSync) that works through the [DownloadController]'s queue: one
 * single video or one mix/album batch at a time, then the next, until nothing is left. Being in the
 * foreground keeps multi-minute downloads alive when the user leaves the app or the screen turns
 * off; the notification mirrors the progress and offers Cancel (for the current download only).
 *
 * The service stays in the foreground between queued downloads: Android 12+ wouldn't let it be
 * started again from the background.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null
    private var lastStartId = 0
    @Volatile private var timedOut = false
    private lateinit var notifications: DownloadNotifications

    override fun onCreate() {
        super.onCreate()
        notifications = DownloadNotifications(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val controller = audioSaverApp.controller
        when (intent?.action) {
            ACTION_CANCEL -> if (loop?.isActive == true) controller.cancel() else stopSelf(startId)
            ACTION_RUN -> {
                // Every startForegroundService() must be answered by startForeground() within seconds,
                // even when the loop below is already running and will simply pick the new work up.
                ServiceCompat.startForeground(
                    this,
                    DownloadNotifications.PROGRESS_ID,
                    currentNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
                if (loop?.isActive != true) {
                    timedOut = false
                    loop = scope.launch { runQueue() }
                }
            }
            else -> stopSelf(startId)
        }
        // If the OS kills us anyway, don't restart with a null intent: the user can just retry.
        return START_NOT_STICKY
    }

    private fun currentNotification() = with(audioSaverApp.controller) {
        val waitingCount = waiting.value.size
        val batch = batch.value
        if (batch?.isActive == true) {
            notifications.batchProgress(batch, waitingCount)
        } else {
            notifications.progress(state.value.takeIf { it.isActive }, waitingCount)
        }
    }

    private suspend fun runQueue() {
        val controller = audioSaverApp.controller
        try {
            while (true) {
                val work = controller.takeNext() ?: break
                notifications.update(currentNotification())
                // A child job per download: Cancel stops this one, the loop goes on with the next.
                supervisorScope {
                    val job = launch {
                        when (work) {
                            is Work.Single -> runSingle(work)
                            is Work.Batch -> runBatch(work)
                        }
                    }
                    controller.attach(job)
                    job.join()
                }
                when (work) {
                    is Work.Single -> notifications.result(controller.state.value)
                    is Work.Batch -> controller.batch.value?.let(notifications::batchResult)
                }
            }
        } finally {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            // Only if no newer start arrived meanwhile (work added just as the queue ran dry): that
            // start is then delivered to this instance and begins a new loop.
            stopSelf(lastStartId)
        }
    }

    private suspend fun runSingle(work: Work.Single) {
        val controller = audioSaverApp.controller
        controller.pipeline.run(work.videoId, options = work.options) { reported ->
            val state = if (reported is DownloadState.Cancelled && timedOut) {
                DownloadState.Failed(work.videoId, FailureReason.DOWNLOAD_FAILED, TIME_LIMIT_MESSAGE)
            } else {
                reported
            }
            controller.publish(state)
            if (state.isActive && shouldNotify((state as? DownloadState.Processing)?.step ?: state::class)) {
                notifications.updateProgress(state, controller.waiting.value.size)
            }
        }
    }

    private suspend fun runBatch(work: Work.Batch) {
        val controller = audioSaverApp.controller
        controller.batchDownloader.run(work.request, work.options) { reported ->
            val state = if (reported.finished && timedOut) withTimeLimitReason(reported) else reported
            controller.publishBatch(state)
            val active = (state.items.getOrNull(state.activeIndex)?.status as? ItemStatus.Active)?.progress
            if (!state.finished && shouldNotify(state.activeIndex to active?.let { it::class })) {
                notifications.updateBatchProgress(state, controller.waiting.value.size)
            }
        }
    }

    private var lastNotifiedAt = 0L
    private var lastNotifiedPhase: Any? = null

    /**
     * Android drops notification updates beyond a few per second (and the last one can be the one
     * lost), so progress is shown at most twice a second - a new phase always right away.
     * Progress arrives from download threads, hence the lock.
     */
    @Synchronized
    private fun shouldNotify(phase: Any): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (phase == lastNotifiedPhase && now - lastNotifiedAt < NOTIFY_INTERVAL_MS) return false
        lastNotifiedAt = now
        lastNotifiedPhase = phase
        return true
    }

    /** Songs the OS cut off are failures with a reason, not something the user cancelled. */
    private fun withTimeLimitReason(state: BatchState): BatchState = state.copy(
        items = state.items.map {
            if (it.status is ItemStatus.Cancelled) {
                it.copy(status = ItemStatus.Failed(FailureReason.DOWNLOAD_FAILED, TIME_LIMIT_MESSAGE))
            } else {
                it
            }
        },
    )

    /** Android 15+: dataSync services get ~6 h/day. Stop the current download and drop the queue. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut = true
        val controller = audioSaverApp.controller
        val dropped = controller.abandonQueue()
        if (dropped > 0) notifications.queueDropped(dropped)
        controller.cancel()
        // Android ends the app unless the service stops within a few seconds. Usually the loop stops
        // it right away. A step that is still busy with a big file must not hold it up.
        scope.launch {
            withTimeoutOrNull(STOP_WITHIN_MS) { loop?.join() }
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFY_INTERVAL_MS = 500L
        private const val STOP_WITHIN_MS = 2_000L
        private const val ACTION_RUN = "io.github.rudolfhk.audiosaver.RUN"
        private const val TIME_LIMIT_MESSAGE =
            "Android stopped the background download (foreground-service time limit reached)."
        const val ACTION_CANCEL = "io.github.rudolfhk.audiosaver.CANCEL"

        /** Starts working through the controller's queue (or does nothing new if already at it). */
        fun runIntent(context: Context): Intent = Intent(context, DownloadService::class.java).setAction(ACTION_RUN)

        fun cancelIntent(context: Context): Intent =
            Intent(context, DownloadService::class.java).setAction(ACTION_CANCEL)
    }
}
