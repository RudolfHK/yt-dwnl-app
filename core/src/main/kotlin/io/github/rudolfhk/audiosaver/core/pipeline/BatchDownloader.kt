package io.github.rudolfhk.audiosaver.core.pipeline

import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import io.github.rudolfhk.audiosaver.core.engine.CollectionItem
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.link.CollectionKind
import io.github.rudolfhk.audiosaver.core.link.VideoId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** One song of a batch and the [TrackContext] (album/track number) it is saved with. */
data class BatchEntry(val item: CollectionItem, val context: TrackContext)

data class BatchRequest(val title: String, val kind: CollectionKind, val entries: List<BatchEntry>) {
    companion object {
        /**
         * Builds the batch for the songs the user ticked. For albums the track number is the song's
         * position in the *whole* album (not in the selection), so tagging 3 of 10 songs still gives
         * "track 7/10"; everything lands in a folder named after the album.
         */
        fun forSelection(
            title: String,
            kind: CollectionKind,
            uploader: String?,
            allItems: List<CollectionItem>,
            selected: Set<VideoId>,
            albumTotal: Int? = null,
        ): BatchRequest {
            val albumArtist = if (kind == CollectionKind.ALBUM) albumArtistOf(uploader, allItems) else null
            val total = albumTotal ?: allItems.size
            val entries = allItems.mapIndexedNotNull { index, item ->
                if (item.videoId !in selected || !item.available) return@mapIndexedNotNull null
                val context = if (kind == CollectionKind.ALBUM) {
                    TrackContext(
                        album = title,
                        albumArtist = albumArtist,
                        trackNumber = index + 1,
                        trackTotal = total,
                        subfolder = title,
                    )
                } else {
                    TrackContext.NONE
                }
                BatchEntry(item, context)
            }
            return BatchRequest(title, kind, entries)
        }

        /** The playlist's channel if it has a real name, otherwise the artist most of its songs are by. */
        private fun albumArtistOf(uploader: String?, items: List<CollectionItem>): String? =
            uploader?.removeSuffix(" - Topic")?.trim()?.takeIf { it.isNotEmpty() }
                ?: items.mapNotNull { it.uploader?.removeSuffix(" - Topic")?.trim()?.takeIf(String::isNotEmpty) }
                    .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }
}

sealed interface ItemStatus {
    data object Queued : ItemStatus
    data class Active(val progress: DownloadState) : ItemStatus
    /**
     * [saved] is the song's main file: the audio when audio was asked for, else the video. With
     * both, [video] says how the video went - a failed video doesn't cost the saved audio.
     */
    data class Saved(
        val saved: SavedAudio,
        val warning: String?,
        val video: VideoResult? = null,
        /** The .srt and .lrc saved along with it. */
        val sideFiles: List<SavedAudio> = emptyList(),
    ) : ItemStatus
    data class Failed(val reason: FailureReason, val detail: String) : ItemStatus
    data object Cancelled : ItemStatus
}

data class BatchItemState(val entry: BatchEntry, val status: ItemStatus)

data class BatchState(
    val title: String,
    val kind: CollectionKind,
    val items: List<BatchItemState>,
    val finished: Boolean,
    /** What each song is saved as (audio, video or both). */
    val options: DownloadOptions = DownloadOptions.AUDIO_ONLY,
) {
    val total: Int get() = items.size
    val savedCount: Int get() = items.count { it.status is ItemStatus.Saved }
    val failedCount: Int get() = items.count { it.status is ItemStatus.Failed }
    val cancelledCount: Int get() = items.count { it.status is ItemStatus.Cancelled }
    val activeIndex: Int get() = items.indexOfFirst { it.status is ItemStatus.Active }
    val isActive: Boolean get() = !finished

    /** Number of songs no longer waiting, for the "3 of 12" counter. */
    val processedCount: Int get() = items.count { it.status !is ItemStatus.Queued && it.status !is ItemStatus.Active }

    val failedEntries: List<BatchEntry> get() = items.filter { it.status is ItemStatus.Failed }.map { it.entry }
}

/**
 * Downloads a batch one song at a time through the normal single-song pipeline (so every file is
 * resolved, tagged and verified exactly like a single download). A failing song doesn't stop the
 * batch - except when YouTube starts rate-limiting or bot-checking, where carrying on would only
 * fail every remaining song and make the block worse.
 */
class BatchDownloader(
    private val pipeline: AudioDownloadPipeline,
    private val pauseBetweenItemsMs: Long = 1_000,
) {

    /**
     * [requested] applies to every song: audio, video or both, and the processing (format, cover,
     * titles, loudness, silence trim). The manual cut and the tag dialog are per-song decisions,
     * so batches never use them.
     */
    suspend fun run(request: BatchRequest, requested: DownloadOptions = DownloadOptions.AUDIO_ONLY, onState: (BatchState) -> Unit) {
        val options = requested.copy(processing = forBatch(requested.processing))
        val items = request.entries.map { BatchItemState(it, ItemStatus.Queued) }.toMutableList()
        fun emit(finished: Boolean = false) = onState(BatchState(request.title, request.kind, items.toList(), finished, options))

        emit()
        var stopReason: Pair<FailureReason, String>? = null
        try {
            for (index in items.indices) {
                stopReason?.let { (reason, detail) ->
                    items[index] = items[index].copy(status = ItemStatus.Failed(reason, "$NOT_ATTEMPTED $detail"))
                    emit()
                    continue
                }
                if (index > 0) delay(pauseBetweenItemsMs)

                val entry = items[index].entry
                var last: DownloadState = DownloadState.Idle
                pipeline.run(entry.item.videoId, entry.context, options) { state ->
                    last = state
                    items[index] = items[index].copy(status = ItemStatus.Active(state))
                    emit()
                }
                items[index] = items[index].copy(status = finalStatus(last))
                // Rate limiting or a bot check stops the batch - also when only the video part hit it.
                val blocked = (last as? DownloadState.Failed)?.reason
                    ?: ((last as? DownloadState.Done)?.video as? VideoResult.Failed)?.reason
                if (blocked != null && blocked in STOP_BATCH_REASONS) {
                    stopReason = blocked to "${blocked.userTitle}, so the rest of the batch was stopped."
                }
                emit()
            }
            emit(finished = true)
        } catch (e: CancellationException) {
            for (i in items.indices) {
                val status = items[i].status
                if (status is ItemStatus.Queued || status is ItemStatus.Active) {
                    items[i] = items[i].copy(status = ItemStatus.Cancelled)
                }
            }
            emit(finished = true)
            throw e
        }
    }

    private fun finalStatus(state: DownloadState): ItemStatus = when (state) {
        is DownloadState.Done -> {
            val video = state.video
            val main = state.saved ?: (video as? VideoResult.Saved)?.saved
            if (main == null) {
                (video as? VideoResult.Failed)?.let { ItemStatus.Failed(it.reason, it.detail) }
                    ?: ItemStatus.Failed(FailureReason.UNKNOWN, "Finished without saving a file")
            } else {
                val videoProblem = (video as? VideoResult.Failed)?.let { "Video failed: ${it.reason.userTitle}. ${it.detail}" }
                val warning = listOfNotNull(state.taggingWarning, (video as? VideoResult.Saved)?.warning, videoProblem)
                    .joinToString("\n").ifEmpty { null }
                ItemStatus.Saved(main, warning, video, state.sideFiles)
            }
        }
        is DownloadState.Failed -> ItemStatus.Failed(state.reason, state.detail)
        is DownloadState.Cancelled -> ItemStatus.Cancelled
        else -> ItemStatus.Failed(FailureReason.UNKNOWN, "Download ended without a result (last state: $state)")
    }

    companion object {
        fun forBatch(processing: Processing) = processing.copy(trim = TimeRange.ALL, reviewTags = false)

        /** Prefix of the detail for songs skipped after the batch stopped (rate limit / bot check). */
        const val NOT_ATTEMPTED = "Not attempted:"

        val STOP_BATCH_REASONS = setOf(FailureReason.RATE_LIMITED, FailureReason.BOT_CHECK)
    }
}
