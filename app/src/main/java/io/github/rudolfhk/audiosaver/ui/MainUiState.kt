package io.github.rudolfhk.audiosaver.ui

import io.github.rudolfhk.audiosaver.core.collection.CollectionListing
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.link.CollectionRef
import io.github.rudolfhk.audiosaver.core.link.LinkParseResult
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.AudioFormat
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.update.BackgroundUpdate
import io.github.rudolfhk.audiosaver.core.update.Release
import io.github.rudolfhk.audiosaver.core.update.UpdateAdvice
import io.github.rudolfhk.audiosaver.core.update.UpdateStatus
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import io.github.rudolfhk.audiosaver.update.InstallState

/** What the current link will download. */
sealed interface Target {
    data object None : Target
    data class Single(val videoId: VideoId) : Target
    data class Collection(val ref: CollectionRef) : Target
}

/** "This video was saved before": the earlier downloads (newest first) the question lists. */
data class DuplicatePrompt(val videoId: VideoId, val previous: List<HistoryEntry>)

/** The pick-your-songs list for a mix/album/playlist link. */
sealed interface CollectionUi {
    data object Hidden : CollectionUi
    data class Loading(val ref: CollectionRef) : CollectionUi
    data class Loaded(val listing: CollectionListing, val loadingMore: Boolean = false, val loadMoreError: String? = null) : CollectionUi
    data class Failed(val ref: CollectionRef, val reason: FailureReason, val detail: String) : CollectionUi
}

/** Everything the screen shows, gathered so the composable has one input instead of ten. */
data class MainUiState(
    val input: String,
    val parsed: LinkParseResult,
    val target: Target,
    val justThisSong: Boolean,
    val download: DownloadState,
    val collection: CollectionUi,
    val batch: BatchState?,
    val saveVideo: Boolean = false,
    val videoQuality: VideoQuality = VideoQuality.BEST,
    val saveAudio: Boolean = true,
    /** This video is already in the history as saved: a hint, never a block. */
    val alreadySaved: HistoryEntry? = null,
    val audioFormat: AudioFormat = AudioFormat.OPUS,
    /** "Cut start and end" is on: show the start/end fields for single links. */
    val trimEnabled: Boolean = false,
    val trimStart: String = "",
    val trimEnd: String = "",
    /** Newer app/extractor found by the update check; null = nothing (or dismissed). */
    val update: UpdateStatus? = null,
    val updateSummary: String? = null,
    /** This build's extractor is out of date: shown next to errors it may cause. */
    val advice: UpdateAdvice? = null,
    /** "Install updates automatically" is on. */
    val autoUpdates: Boolean = false,
    /** The latest version of the app when this isn't it, also when the card was dismissed. */
    val newVersion: Release? = null,
    /** What automatic updates tried already. */
    val handled: BackgroundUpdate.Handled? = null,
    /** "Download and install" of [update]'s app release. */
    val install: InstallState = InstallState.Idle,
    /** This build's version name, for the About dialog. */
    val appVersion: String = "",
    /** Newest saved download per video id: "already downloaded" labels in song lists. */
    val savedByVideo: Map<String, HistoryEntry> = emptyMap(),
    /** Single videos waiting behind the current download. */
    val waiting: List<QueuedItem> = emptyList(),
) {
    val anyFormat: Boolean get() = saveAudio || saveVideo
    /** Something runs or waits: a new single link joins the queue instead of starting. */
    val busy: Boolean get() = download.isActive || batch?.isActive == true || waiting.isNotEmpty()

    /** A mix/album is downloading: its progress replaces the song list, so the link can't change. */
    val batchRunning: Boolean get() = batch?.isActive == true
    val trimError: String? get() = if (trimEnabled && saveAudio) trimError(trimStart, trimEnd) else null
}

interface MainActions {
    fun onInputChanged(text: String)
    fun onDownload()
    fun onCancel()
    fun onRetry(videoId: VideoId)
    fun onPlay(saved: SavedAudio)
    fun onShare(saved: SavedAudio)
    fun onOpenFolder(saved: SavedAudio)
    fun onJustThisSong(value: Boolean)
    fun onToggle(videoId: VideoId)
    fun onSelectAll(all: Boolean)
    fun onLoadMore()
    fun onReloadCollection()
    fun onRetryFailed()
    fun onDismissBatch()
    fun onSaveAudio(value: Boolean)
    fun onSaveVideo(value: Boolean)
    fun onVideoQuality(quality: VideoQuality)
    fun onRetryVideo(videoId: VideoId)
    fun onTrimStart(text: String) = Unit
    fun onTrimEnd(text: String) = Unit
    fun onOpenUpdate(url: String) = Unit
    fun onDismissUpdate(status: UpdateStatus) = Unit
    fun onInstallUpdate(release: Release) = Unit
    fun onCancelInstall() = Unit
    fun onAllowInstalls() = Unit
    fun onTurnOnAutoUpdates() = Unit
    fun onRemoveFromQueue(videoId: VideoId) = Unit
    fun onClearQueue() = Unit
}

/** A single video in the download queue; [title] null = not known yet (shown as its link). */
data class QueuedItem(val videoId: VideoId, val title: String?, val audio: Boolean, val video: VideoQuality?)
