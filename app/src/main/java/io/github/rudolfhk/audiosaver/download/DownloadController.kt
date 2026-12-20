package io.github.rudolfhk.audiosaver.download

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import io.github.rudolfhk.audiosaver.core.engine.ExtractionEngine
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.history.HistoryLog
import io.github.rudolfhk.audiosaver.core.history.HistoryRecorder
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.AudioDownloadPipeline
import io.github.rudolfhk.audiosaver.core.pipeline.BatchDownloader
import io.github.rudolfhk.audiosaver.core.pipeline.BatchItemState
import io.github.rudolfhk.audiosaver.core.pipeline.BatchRequest
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadOptions
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.ItemStatus
import io.github.rudolfhk.audiosaver.core.pipeline.WorkQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One thing for the download service to do. */
sealed interface Work {
    /** One video; [title] is what the queue shows until the video is resolved (null: its link). */
    data class Single(val videoId: VideoId, val options: DownloadOptions, val title: String? = null) : Work

    /** Ticked songs of a mix/album/playlist, one after another. */
    data class Batch(val request: BatchRequest, val options: DownloadOptions) : Work
}

/**
 * Process-wide owner of the downloads: the one running now ([state] for a single video, [batch]
 * for a mix/album) and the single videos [waiting] behind it. The UI and the share sheet add work
 * here; [DownloadService] takes it one piece at a time and reports progress back.
 */
class DownloadController(
    val engine: ExtractionEngine,
    val pipeline: AudioDownloadPipeline,
    val batchDownloader: BatchDownloader,
    val history: HistoryLog,
    /** Pending "edit tags before saving" dialogs. */
    val reviews: TagReviewQueue,
    /** Outlives screens and the service: history writes must finish even if both go away. */
    private val appScope: CoroutineScope,
) {
    private val recorder = HistoryRecorder()
    private var batchRun = 0L
    private val queue = WorkQueue<Work> { work -> (work as? Work.Single)?.videoId ?: work }

    /** Single videos waiting behind the current download, in order. */
    val waiting: StateFlow<List<Work>> = queue.waiting

    /** What the last single download asked for, so "Retry" repeats exactly that. */
    @Volatile var lastOptions: DownloadOptions = DownloadOptions.AUDIO_ONLY
        private set

    /** What the running single download asked for; the history records it. */
    @Volatile private var runningOptions: DownloadOptions = DownloadOptions.AUDIO_ONLY

    /** What the last batch asked for, so "Retry failed" repeats it. */
    @Volatile var lastBatchOptions: DownloadOptions = DownloadOptions.AUDIO_ONLY
        private set

    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    private val _batch = MutableStateFlow<BatchState?>(null)
    val batch: StateFlow<BatchState?> = _batch.asStateFlow()

    @Volatile private var job: Job? = null

    val isBusy: Boolean get() = queue.isBusy

    /**
     * Downloads [videoId] now, or after what's running. [title] is only for the queue's list.
     * Returns where it went (started, waiting at position n, or already there).
     */
    fun enqueue(context: Context, videoId: VideoId, options: DownloadOptions, title: String? = null): WorkQueue.Added {
        val added = queue.add(Work.Single(videoId, options, title))
        if (added == WorkQueue.Added.StartNow) {
            // Flip the state before the service spins up so the UI reacts on the same frame.
            _state.value = DownloadState.Resolving(videoId)
            launchService(context)
        }
        return added
    }

    /** A whole mix/album: only when nothing else runs (its progress replaces the song list). */
    fun startBatch(context: Context, request: BatchRequest, options: DownloadOptions = DownloadOptions.AUDIO_ONLY): Boolean {
        if (request.entries.isEmpty()) return false
        val batchOptions = options.copy(processing = BatchDownloader.forBatch(options.processing))
        if (!queue.startIfIdle(Work.Batch(request, batchOptions))) return false
        _state.value = DownloadState.Idle
        _batch.value = BatchState(
            request.title,
            request.kind,
            request.entries.map { BatchItemState(it, ItemStatus.Queued) },
            finished = false,
            options = batchOptions,
        )
        launchService(context)
        return true
    }

    fun removeFromQueue(videoId: VideoId) = queue.remove(videoId)

    fun clearQueue() = queue.clear()

    /** Cancels what's running now; the queue carries on with the next one. */
    fun cancel() {
        job?.cancel()
    }

    /** Clears a finished single-song result, e.g. when the user starts editing a new link. */
    fun dismissResult() {
        synchronized(this) {
            if (!_state.value.isActive) _state.value = DownloadState.Idle
        }
    }

    /** Clears a finished batch summary ("back to the list"). */
    fun dismissBatch() {
        synchronized(this) {
            if (_batch.value?.isActive != true) _batch.value = null
        }
    }

    private fun launchService(context: Context) {
        try {
            ContextCompat.startForegroundService(context, DownloadService.runIntent(context))
        } catch (e: IllegalStateException) {
            // e.g. ForegroundServiceStartNotAllowedException if somehow started from the background
            val message = "Couldn't start the download service: ${e.message}"
            queue.abort().forEach { work -> fail(work, message) }
        }
    }

    private fun fail(work: Work, message: String) {
        when (work) {
            is Work.Single -> publish(DownloadState.Failed(work.videoId, FailureReason.UNKNOWN, message))
            is Work.Batch -> _batch.value = _batch.value?.let { batch ->
                batch.copy(
                    items = batch.items.map { it.copy(status = ItemStatus.Failed(FailureReason.UNKNOWN, message)) },
                    finished = true,
                )
            }
        }
    }

    /** For the service: the next piece of work, or null when the run is over. */
    internal fun takeNext(): Work? {
        val work = queue.next() ?: return null
        when (work) {
            is Work.Single -> {
                lastOptions = work.options
                runningOptions = work.options
                _state.value = DownloadState.Resolving(work.videoId)
            }
            is Work.Batch -> {
                batchRun++
                lastBatchOptions = work.options
            }
        }
        return work
    }

    /** For the service when Android stops it: what was waiting can't run any more. Returns how many. */
    internal fun abandonQueue(): Int = queue.abort().size

    internal fun attach(job: Job) {
        this.job = job
    }

    internal fun publish(state: DownloadState) {
        _state.value = state
        if (!state.isActive) job = null
        state.videoId?.let { id -> recorder.onSingleState(id, runningOptions, state) }?.let(::remember)
    }

    internal fun publishBatch(state: BatchState) {
        _batch.value = state
        if (state.finished) job = null
        recorder.onBatchState(batchRun, state).forEach(::remember)
    }

    private fun remember(entry: HistoryEntry) {
        appScope.launch { history.add(entry) }
    }

    private val DownloadState.videoId: VideoId?
        get() = when (this) {
            DownloadState.Idle -> null
            is DownloadState.Resolving -> videoId
            is DownloadState.Downloading -> videoId
            is DownloadState.Saving -> videoId
            is DownloadState.Merging -> videoId
            is DownloadState.Processing -> videoId
            is DownloadState.Done -> videoId
            is DownloadState.Failed -> videoId
            is DownloadState.Cancelled -> videoId
        }
}
