package io.github.rudolfhk.audiosaver.ui

import io.github.rudolfhk.audiosaver.core.collection.CollectionListing
import io.github.rudolfhk.audiosaver.core.engine.AudioSaveException
import io.github.rudolfhk.audiosaver.core.engine.ExtractionEngine
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.history.HistoryLog
import io.github.rudolfhk.audiosaver.core.link.CollectionRef
import io.github.rudolfhk.audiosaver.core.link.VideoId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The pick-your-songs list for a mix/album/playlist link: loading the first page, "Load more",
 * the ticks. Songs the history has saved before start unticked when [onlyNewSongs] says so.
 */
class CollectionListModel(
    private val scope: CoroutineScope,
    private val engine: ExtractionEngine,
    private val history: HistoryLog,
    private val onlyNewSongs: () -> Boolean,
) {
    private val _state = MutableStateFlow<CollectionUi>(CollectionUi.Hidden)
    val state: StateFlow<CollectionUi> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** The loaded list, or null while there is none (yet). */
    val listing: CollectionListing? get() = (_state.value as? CollectionUi.Loaded)?.listing

    val currentRef: CollectionRef?
        get() = when (val c = _state.value) {
            is CollectionUi.Loading -> c.ref
            is CollectionUi.Loaded -> c.listing.ref
            is CollectionUi.Failed -> c.ref
            CollectionUi.Hidden -> null
        }

    /** [debounceMs]: a pause first, so typing a link by hand doesn't fire a request per keystroke. */
    fun load(ref: CollectionRef, debounceMs: Long) {
        loadJob?.cancel()
        _state.value = CollectionUi.Loading(ref)
        loadJob = scope.launch {
            delay(debounceMs)
            _state.value = try {
                val page = engine.listCollection(ref)
                // The history loads in the background at app start; make sure it's there before
                // deciding which songs are new (a link shared into a cold app would otherwise tick all).
                history.load()
                val saved = if (onlyNewSongs()) {
                    history.savedAudioIds().mapNotNullTo(HashSet()) { id -> runCatching { VideoId.of(id) }.getOrNull() }
                } else {
                    emptySet()
                }
                CollectionUi.Loaded(CollectionListing.of(page, saved))
            } catch (e: AudioSaveException) {
                CollectionUi.Failed(ref, e.reason, e.detail)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CollectionUi.Failed(ref, FailureReason.UNKNOWN, "${e::class.java.simpleName}: ${e.message}")
            }
        }
    }

    fun loadMore() {
        val loaded = _state.value as? CollectionUi.Loaded ?: return
        val token = loaded.listing.next ?: return
        if (loaded.loadingMore) return
        _state.value = loaded.copy(loadingMore = true, loadMoreError = null)
        loadJob = scope.launch {
            try {
                val page = engine.listCollection(loaded.listing.ref, token)
                updateLoaded { it.copy(listing = it.listing.appending(page), loadingMore = false) }
            } catch (e: AudioSaveException) {
                updateLoaded { it.copy(loadingMore = false, loadMoreError = "${e.reason.userTitle}: ${e.detail}") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateLoaded { it.copy(loadingMore = false, loadMoreError = "${e::class.java.simpleName}: ${e.message}") }
            }
        }
    }

    fun toggle(id: VideoId) = updateLoaded { it.copy(listing = it.listing.toggle(id)) }

    fun selectAll(all: Boolean) = updateLoaded {
        it.copy(listing = if (all) it.listing.selectAll() else it.listing.selectNone())
    }

    /** Another kind of link was entered: stop loading and drop the list. */
    fun hide() {
        loadJob?.cancel()
        loadJob = null
        _state.value = CollectionUi.Hidden
    }

    private inline fun updateLoaded(crossinline change: (CollectionUi.Loaded) -> CollectionUi.Loaded) {
        _state.update { if (it is CollectionUi.Loaded) change(it) else it }
    }
}
