package io.github.rudolfhk.audiosaver.core.history

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * The download history, newest first, kept in one JSON-lines file in app-private storage.
 *
 * Appending a line per finished download keeps writes cheap and crash-safe: a half-written last
 * line (power loss, process killed, full disk) is skipped on the next load instead of losing the
 * history. Only the newest [maxEntries] are kept. The file is compacted when it grows well past that.
 *
 * A failed write never reaches the caller: a full disk is exactly when downloads fail, and the
 * history is written from the background, where an exception would end the app. The entry then
 * stays in memory until the app is closed.
 */
class HistoryLog(private val file: File, private val maxEntries: Int = 1000) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val mutex = Mutex()
    private var loaded = false
    private var linesOnDisk = 0

    /** The file ends in the middle of a line. The next line needs a line break first, or it is lost too. */
    private var openLine = false

    private val _entries = MutableStateFlow<List<HistoryEntry>>(emptyList())

    /** Newest first. Empty until [load] has run. */
    val entries: StateFlow<List<HistoryEntry>> = _entries.asStateFlow()

    suspend fun load() = mutex.withLock { ensureLoaded() }

    suspend fun add(entry: HistoryEntry) = mutex.withLock {
        ensureLoaded()
        val line = json.encodeToString(HistoryEntry.serializer(), entry) + "\n"
        val prefix = if (openLine) "\n" else ""
        // After a failure part of the line may be there.
        openLine = !onDisk {
            file.parentFile?.mkdirs()
            file.appendText(prefix + line)
        }
        linesOnDisk++
        _entries.value = (listOf(entry) + _entries.value).take(maxEntries)
        if (linesOnDisk > maxEntries + maxEntries / 5) rewrite()
    }

    suspend fun clear() = mutex.withLock {
        withContext(Dispatchers.IO) { file.delete() }
        linesOnDisk = 0
        openLine = false
        loaded = true
        _entries.value = emptyList()
    }

    /** Runs [work] on the file. False when it failed (above all on a full disk). */
    private suspend fun onDisk(work: () -> Unit): Boolean = withContext(Dispatchers.IO) {
        try {
            work()
            true
        } catch (_: IOException) {
            false
        }
    }

    /** Takes one entry out of the history (the file is rewritten); false if it wasn't there. */
    suspend fun remove(entry: HistoryEntry): Boolean = mutex.withLock {
        ensureLoaded()
        val index = _entries.value.indexOf(entry)
        if (index < 0) return@withLock false
        _entries.value = _entries.value.toMutableList().apply { removeAt(index) }
        rewrite()
        true
    }

    /** The title this video had in its newest entry, e.g. to name it in the download queue. */
    fun lastTitle(videoId: String): String? = _entries.value.firstOrNull { it.videoId == videoId }?.title

    /** The newest entry in which this video was saved (any format), for the "already saved" hint. */
    fun lastSaved(videoId: String): HistoryEntry? =
        _entries.value.firstOrNull { it.videoId == videoId && it.status != HistoryStatus.FAILED }

    /**
     * Every download of this video that saved something (audio or video), newest first - what the
     * "already downloaded" question before a new download lists.
     */
    fun savedEntries(videoId: String): List<HistoryEntry> =
        _entries.value.filter { it.videoId == videoId && it.savedFiles.isNotEmpty() }

    /** Every video with a saved audio file in the history, for "only new songs". */
    fun savedAudioIds(): Set<String> =
        _entries.value.filter { it.audio?.saved != null }.mapTo(HashSet()) { it.videoId }

    private suspend fun ensureLoaded() {
        if (loaded) return
        var text = ""
        // Unreadable (it never should be): start empty. Only appending follows, so nothing is lost.
        onDisk { if (file.exists()) text = file.readText() }
        openLine = text.isNotEmpty() && !text.endsWith('\n')
        val lines = text.lines().filter(String::isNotBlank)
        linesOnDisk = lines.size
        _entries.value = lines
            .mapNotNull { line -> runCatching { json.decodeFromString(HistoryEntry.serializer(), line) }.getOrNull() }
            .asReversed()
            .take(maxEntries)
        loaded = true
    }

    private suspend fun rewrite() {
        val keep = _entries.value
        val tmp = File(file.path + ".tmp")
        val written = onDisk {
            tmp.writeText(keep.asReversed().joinToString("") { json.encodeToString(HistoryEntry.serializer(), it) + "\n" })
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) throw IOException("Couldn't replace ${file.name}")
            }
        }
        if (!written) {
            // The old file stays as it is and is complete: only this change isn't in it.
            withContext(Dispatchers.IO) { tmp.delete() }
            return
        }
        linesOnDisk = keep.size
        openLine = false
    }
}

/** Newest entry that saved something, per video id ([entries] newest first). */
fun latestSaved(entries: List<HistoryEntry>): Map<String, HistoryEntry> = buildMap {
    for (entry in entries) if (entry.savedFiles.isNotEmpty()) putIfAbsent(entry.videoId, entry)
}
