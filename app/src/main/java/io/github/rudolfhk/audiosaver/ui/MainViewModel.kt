package io.github.rudolfhk.audiosaver.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.rudolfhk.audiosaver.core.audio.TimeCodes
import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.history.latestSaved
import io.github.rudolfhk.audiosaver.core.history.retryOptions
import io.github.rudolfhk.audiosaver.core.link.LinkParseResult
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.link.YouTubeLinkParser
import io.github.rudolfhk.audiosaver.core.pipeline.BatchRequest
import io.github.rudolfhk.audiosaver.core.pipeline.BatchState
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadOptions
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.WorkQueue
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import io.github.rudolfhk.audiosaver.core.update.BackgroundUpdate
import io.github.rudolfhk.audiosaver.core.update.OldExtractor
import io.github.rudolfhk.audiosaver.core.update.Release
import io.github.rudolfhk.audiosaver.core.update.UpdateAdvice
import io.github.rudolfhk.audiosaver.core.update.UpdateStatus
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import io.github.rudolfhk.audiosaver.download.DownloadController
import io.github.rudolfhk.audiosaver.download.PendingReview
import io.github.rudolfhk.audiosaver.download.Work
import io.github.rudolfhk.audiosaver.settings.AdvancedSettings
import io.github.rudolfhk.audiosaver.settings.Settings
import io.github.rudolfhk.audiosaver.update.AppUpdater
import io.github.rudolfhk.audiosaver.update.CheckInfo
import io.github.rudolfhk.audiosaver.update.InstallState
import io.github.rudolfhk.audiosaver.update.UpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

class MainViewModel(
    private val controller: DownloadController,
    val formats: FormatChoice,
    private val advanced: AdvancedSettings,
    private val updates: UpdateManager,
    private val updater: AppUpdater,
    /** The release automatic updates are done with (AutoUpdates.handled). */
    private val handled: StateFlow<BackgroundUpdate.Handled?>,
) : ViewModel() {

    // ---------------------------------------------------------------- settings

    val settings: StateFlow<Settings> = advanced.settings

    fun changeSettings(change: (Settings) -> Settings) {
        val before = advanced.current
        advanced.update(change)
        val after = advanced.current
        if (before.updateCheck && !after.updateCheck) updates.clear()
        // Whoever turns updates on wants to know now, not at the next regular check.
        val turnedOn = !before.updateCheck || !before.autoInstall && after.autoInstall
        if (after.updateCheck && turnedOn) updates.checkNow()
    }

    fun resetSettings() = changeSettings { Settings() }

    // ---------------------------------------------------------------- link

    private val _input = MutableStateFlow("")

    /** Validated locally on every change - instant feedback, no network. */
    private val parsed: StateFlow<LinkParseResult> = _input
        .map(YouTubeLinkParser::parse)
        .stateIn(viewModelScope, SharingStarted.Eagerly, YouTubeLinkParser.parse(""))

    /** For a video link inside a mix/album: the user chose "just this song" instead of the list. */
    private val _justThisSong = MutableStateFlow(false)

    val target: StateFlow<Target> = combine(parsed, _justThisSong) { result, single ->
        when (result) {
            is LinkParseResult.Valid -> Target.Single(result.videoId)
            is LinkParseResult.Collection ->
                result.ref.seedVideoId?.takeIf { single }?.let { Target.Single(it) } ?: Target.Collection(result.ref)
            is LinkParseResult.Invalid -> Target.None
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, Target.None)

    fun onInputChanged(text: String) {
        if (text == _input.value) return
        _input.value = text
        _justThisSong.value = false
        controller.dismissResult()
        if (controller.batch.value?.isActive != true) controller.dismissBatch()
        // A cut belongs to one video.
        _trimStart.value = ""
        _trimEnd.value = ""
    }

    fun setJustThisSong(value: Boolean) {
        _justThisSong.value = value
    }

    // ---------------------------------------------------------------- cut fields (single links)

    private val _trimStart = MutableStateFlow("")
    private val _trimEnd = MutableStateFlow("")

    fun setTrimStart(text: String) { _trimStart.value = text }
    fun setTrimEnd(text: String) { _trimEnd.value = text }

    // ---------------------------------------------------------------- song list (mixes, albums, playlists)

    private val list = CollectionListModel(viewModelScope, controller.engine, controller.history) { advanced.current.onlyNewSongs }

    init {
        // Fetch the song list as soon as a mix/album link is pasted.
        viewModelScope.launch {
            target.collect { target ->
                val ref = (target as? Target.Collection)?.ref
                if (ref == null) {
                    // "Just this song" keeps the list around for switching back; any other link drops it.
                    if (parsed.value !is LinkParseResult.Collection) list.hide()
                    return@collect
                }
                if (list.currentRef != ref) list.load(ref, debounceMs = 400)
            }
        }
    }

    fun reloadCollection() {
        (target.value as? Target.Collection)?.let { list.load(it.ref, debounceMs = 0) }
    }

    fun loadMore() = list.loadMore()
    fun toggle(id: VideoId) = list.toggle(id)
    fun selectAll(all: Boolean) = list.selectAll(all)

    // ---------------------------------------------------------------- update check

    /** Shown as a card unless dismissed; null when there's nothing new. */
    private val update: StateFlow<UpdateStatus?> = combine(updates.status, updates.dismissedKey, advanced.settings) { status, dismissed, s ->
        status?.takeIf { s.updateCheck && it.anything && UpdateManager.keyOf(it) != dismissed }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Set while this build's extractor is out of date. Shown next to errors it may cause, also when the card was dismissed. */
    private val advice: StateFlow<UpdateAdvice?> = combine(updates.status, advanced.settings) { status, s ->
        OldExtractor.advice(status.takeIf { s.updateCheck }, updates.build, LocalDate.now())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The error on screen (a download, a list or loading one) looks like YouTube changed something. */
    private val extractorTrouble = combine(controller.state, controller.batch, list.state) { download, batch, collection ->
        OldExtractor.mayCause(download) || batch?.let(OldExtractor::mayCause) == true ||
            collection is CollectionUi.Failed && OldExtractor.mayCause(collection.reason, collection.detail)
    }.distinctUntilChanged()

    init {
        // Such an error is the moment to know whether there is a fix, not only every few hours.
        viewModelScope.launch {
            extractorTrouble.filter { it }.collect { updates.checkIfDue(advanced.current.updateCheck, soon = true) }
        }
    }

    /** From the advice next to an error. The regular check is part of it: without it nothing is found. */
    fun turnOnAutoUpdates() = changeSettings { it.copy(updateCheck = true, autoInstall = true) }

    fun dismissUpdate(status: UpdateStatus) {
        updater.cancel()
        updates.dismiss(status)
    }

    fun installUpdate(release: Release) {
        updates.showAgain()
        updater.start(release)
    }

    fun cancelInstall() = updater.cancel()

    /** Called when the screen is shown. Does nothing when GitHub answered in the last few hours. */
    fun checkForUpdates() = updates.checkIfDue(advanced.current.updateCheck)

    /** "Check now" in the settings, and what it says there. */
    fun checkNow() = updates.checkNow()
    val updateCheck: StateFlow<CheckInfo> = updates.check

    val appVersion: String get() = updates.build.appVersion

    val buildDescription: String get() = "${updates.build.appVersion} · NewPipeExtractor ${updates.build.extractorVersion}"

    // ---------------------------------------------------------------- history

    val history: StateFlow<List<HistoryEntry>> = controller.history.entries

    /** The pasted video was already saved before: shown as a hint, never blocks a new download. */
    private val alreadySaved: StateFlow<HistoryEntry?> =
        combine(target, history) { t, _ -> (t as? Target.Single)?.let { controller.history.lastSaved(it.videoId.value) } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Newest saved download per video id, for the "already downloaded" labels in song lists. */
    private val savedByVideo: StateFlow<Map<String, HistoryEntry>> =
        history.map(::latestSaved).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun clearHistory() {
        viewModelScope.launch { controller.history.clear() }
    }

    fun removeFromHistory(entry: HistoryEntry) {
        viewModelScope.launch { controller.history.remove(entry) }
    }

    /** Waiting for Android's "allow deleting?" answer; kept here so a rotation doesn't lose it. */
    var pendingDelete: HistoryEntry? = null

    // ---------------------------------------------------------------- tag review, duplicates

    val pendingReview: StateFlow<PendingReview?> = controller.reviews.pending

    fun answerReview(review: PendingReview, metadata: TrackMetadata?) {
        controller.reviews.answer(review, metadata)
    }

    private val _duplicate = MutableStateFlow<DuplicatePrompt?>(null)

    /** Set while the "already downloaded - download again?" question is open. */
    val duplicate: StateFlow<DuplicatePrompt?> = _duplicate.asStateFlow()

    /**
     * Called before a download starts. For a single link that the history has saved before, it opens
     * the question instead and returns false; mixes/albums/playlists go ahead (their list already
     * leaves saved songs unticked and labels them).
     */
    fun checkBeforeDownload(): Boolean {
        val single = target.value as? Target.Single ?: return true
        val previous = controller.history.savedEntries(single.videoId.value)
        if (previous.isEmpty()) return true
        _duplicate.value = DuplicatePrompt(single.videoId, previous)
        return false
    }

    fun dismissDuplicate() {
        _duplicate.value = null
    }

    // ---------------------------------------------------------------- the screen

    private data class LinkPart(val input: String, val parsed: LinkParseResult, val target: Target, val justThisSong: Boolean)
    private data class ChoicePart(val audio: Boolean, val video: Boolean, val quality: VideoQuality, val settings: Settings)
    private data class ExtrasPart(
        val trimStart: String,
        val trimEnd: String,
        val alreadySaved: HistoryEntry?,
        val savedByVideo: Map<String, HistoryEntry>,
    )
    private data class WorkPart(val download: DownloadState, val collection: CollectionUi, val batch: BatchState?, val waiting: List<QueuedItem>)

    /**
     * Single videos waiting behind the current download. Built only when the queue or the history
     * changes: rebuilt in [build], every progress tick would hand the queue rows a new list.
     */
    private val queued: StateFlow<List<QueuedItem>> =
        combine(controller.waiting, history) { waiting, _ -> queuedItems(waiting) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, queuedItems(controller.waiting.value))

    private fun queuedItems(waiting: List<Work>): List<QueuedItem> = waiting.filterIsInstance<Work.Single>().map { w ->
        QueuedItem(w.videoId, w.title ?: controller.history.lastTitle(w.videoId.value), w.options.saveAudio, w.options.video)
    }

    private val linkPart = combine(_input, parsed, target, _justThisSong, ::LinkPart)
    private val choicePart = combine(formats.audio, formats.video, formats.quality, advanced.settings, ::ChoicePart)
    private val extrasPart = combine(_trimStart, _trimEnd, alreadySaved, savedByVideo, ::ExtrasPart)
    private data class UpdatePart(
        val card: UpdateStatus?,
        val advice: UpdateAdvice?,
        val install: InstallState,
        val known: UpdateStatus?,
        val handled: BackgroundUpdate.Handled?,
    )
    private val updatePart = combine(update, advice, updater.state, updates.status, handled, ::UpdatePart)
    private val workPart = combine(controller.state, list.state, controller.batch, queued, ::WorkPart)

    /** Everything the main screen shows, in one value. */
    val uiState: StateFlow<MainUiState> = combine(linkPart, choicePart, extrasPart, updatePart, workPart) { link, choice, extras, upd, work ->
        build(link, choice, extras, upd, work)
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        build(
            LinkPart(_input.value, parsed.value, target.value, _justThisSong.value),
            ChoicePart(formats.audio.value, formats.video.value, formats.quality.value, advanced.current),
            ExtrasPart(_trimStart.value, _trimEnd.value, null, emptyMap()),
            UpdatePart(null, null, updater.state.value, null, handled.value),
            WorkPart(controller.state.value, list.state.value, controller.batch.value, queued.value),
        ),
    )

    private fun build(link: LinkPart, choice: ChoicePart, extras: ExtrasPart, upd: UpdatePart, work: WorkPart) = MainUiState(
        input = link.input,
        parsed = link.parsed,
        target = link.target,
        justThisSong = link.justThisSong,
        download = work.download,
        collection = work.collection,
        batch = work.batch,
        saveVideo = choice.video,
        videoQuality = choice.quality,
        saveAudio = choice.audio,
        alreadySaved = extras.alreadySaved,
        audioFormat = choice.settings.audioFormat,
        trimEnabled = choice.settings.manualTrim,
        trimStart = extras.trimStart,
        trimEnd = extras.trimEnd,
        update = upd.card,
        updateSummary = upd.card?.summary(updates.build),
        advice = upd.advice,
        autoUpdates = choice.settings.installsAutomatically,
        newVersion = upd.known?.appUpdate?.takeIf { choice.settings.updateCheck },
        handled = upd.handled,
        install = upd.install,
        appVersion = updates.build.appVersion,
        savedByVideo = extras.savedByVideo,
        waiting = work.waiting,
    )

    // ---------------------------------------------------------------- downloads

    /** Null when neither format is selected or the cut is invalid - the download button is disabled then. */
    private fun singleOptions(): DownloadOptions? {
        val s = advanced.current
        // The cut fields are only shown (and only matter) when the audio file is saved; a leftover
        // invalid value must not block a video-only download.
        val trim = if (s.manualTrim && formats.audio.value) {
            try {
                TimeCodes.range(_trimStart.value, _trimEnd.value)
            } catch (_: IllegalArgumentException) {
                return null
            }
        } else {
            TimeRange.ALL
        }
        return formats.options(s.processing(trim))
    }

    /** For retries that don't repeat a specific earlier request: today's settings, no cut, no dialog. */
    private fun currentProcessing() = advanced.current.processing().copy(trim = TimeRange.ALL, reviewTags = false)

    /**
     * Single link: starts it, or queues it behind what's running. A mix/album/playlist: starts the
     * ticked songs (only when nothing runs). Returns what happened to a single link, for a short note.
     */
    fun startDownload(context: Context): WorkQueue.Added? = when (val t = target.value) {
        is Target.Single -> singleOptions()?.let { options ->
            controller.enqueue(context, t.videoId, options).also { added ->
                // Queued: clear the field for the next link. The queue card lists this one.
                if (added is WorkQueue.Added.Waiting) onInputChanged("")
            }
        }
        is Target.Collection -> {
            // The same audio/video choice as a single link; never a cut or the tag dialog.
            val listing = list.listing
            val options = formats.options(advanced.current.processing())
            if (listing != null && options != null) controller.startBatch(context, listing.toBatchRequest(), options)
            null
        }
        Target.None -> null
    }

    /** Repeats exactly what the failed download asked for - not whatever the toggles say now. */
    fun retry(context: Context, videoId: VideoId): WorkQueue.Added {
        controller.dismissResult()
        return controller.enqueue(context, videoId, controller.lastOptions)
    }

    /** Audio and video were asked for, the audio was saved, the video wasn't: try only the video again. */
    fun retryVideo(context: Context, videoId: VideoId): WorkQueue.Added {
        controller.dismissResult()
        val quality = controller.lastOptions.video ?: formats.quality.value
        return controller.enqueue(context, videoId, DownloadOptions.videoOnly(quality).copy(processing = controller.lastOptions.processing))
    }

    /**
     * "Retry" in the history: ask again for what *failed* - for a partly saved entry (audio saved,
     * video failed) that's just the video, so the audio isn't saved twice. Songs from a mix/album
     * come back as single audio downloads (album numbering isn't kept). Queued if something runs.
     */
    fun retryFromHistory(context: Context, entry: HistoryEntry): WorkQueue.Added {
        // Show the link on the main screen only when its progress will be what the screen shows.
        if (!controller.isBusy) onInputChanged(entry.watchUrl)
        return controller.enqueue(context, VideoId.of(entry.videoId), entry.retryOptions().copy(processing = currentProcessing()), entry.title)
    }

    fun retryFailed(context: Context) {
        val finished = controller.batch.value?.takeIf { it.finished } ?: return
        val failed = finished.failedEntries.ifEmpty { return }
        controller.startBatch(context, BatchRequest(finished.title, finished.kind, failed), controller.lastBatchOptions)
    }

    /** Back from the batch summary to the song list (e.g. to pick more songs). */
    fun dismissBatch() = controller.dismissBatch()

    /** Cancels the running download; the queue goes on with the next one. */
    fun cancel() = controller.cancel()

    fun removeFromQueue(videoId: VideoId) = controller.removeFromQueue(videoId)

    fun clearQueue() = controller.clearQueue()
}
