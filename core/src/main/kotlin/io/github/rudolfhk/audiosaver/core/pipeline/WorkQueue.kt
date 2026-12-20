package io.github.rudolfhk.audiosaver.core.pipeline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Downloads waiting their turn, first in, first out. Shared by the main screen, the share sheet and
 * the download service, so it's thread-safe.
 *
 * A *run* lasts from the first start until the runner asks for more and there is nothing left. An
 * [add] that races with the end of the last download is therefore either picked up by the runner's
 * [next] or told to start a new run ([Added.StartNow]): never lost, never run twice.
 *
 * [keyOf] says when two pieces of work are the same (the same video), so a link shared twice
 * isn't downloaded twice.
 */
class WorkQueue<W : Any>(private val keyOf: (W) -> Any) {

    sealed interface Added {
        /** Nothing was running: the caller starts the runner, whose first [next] returns this work. */
        data object StartNow : Added

        /** Something is running: the work waits. [position] 1 = it's next. */
        data class Waiting(val position: Int) : Added

        /** The same work is already running or waiting. */
        data object Duplicate : Added
    }

    private val pending = ArrayDeque<W>()
    /** Handed to a runner that hasn't asked for it yet: not shown as waiting. */
    private var starting: W? = null
    private var currentKey: Any? = null
    private var busy = false

    private val _waiting = MutableStateFlow<List<W>>(emptyList())

    /** What waits behind the current download, in order. */
    val waiting: StateFlow<List<W>> = _waiting.asStateFlow()

    val isBusy: Boolean get() = synchronized(this) { busy }

    @Synchronized
    fun add(work: W): Added {
        val key = keyOf(work)
        val running = busy && (key == currentKey || starting?.let(keyOf) == key)
        if (running || pending.any { keyOf(it) == key }) return Added.Duplicate
        if (!busy) {
            busy = true
            starting = work
            return Added.StartNow
        }
        pending.addLast(work)
        publish()
        return Added.Waiting(pending.size)
    }

    /** Starts [work] only when nothing is running (used for whole mixes, which don't queue). */
    @Synchronized
    fun startIfIdle(work: W): Boolean {
        if (busy) return false
        busy = true
        starting = work
        return true
    }

    /** For the runner: the next piece of work, or null, which also ends the run. */
    @Synchronized
    fun next(): W? {
        val work = starting?.also { starting = null } ?: pending.removeFirstOrNull()
        if (work == null) busy = false
        currentKey = work?.let(keyOf)
        publish()
        return work
    }

    /** Takes a waiting download out of the queue; false if it wasn't waiting (any more). */
    @Synchronized
    fun remove(key: Any): Boolean = pending.removeAll { keyOf(it) == key }.also { if (it) publish() }

    /** Empties the queue; the current download keeps going. */
    @Synchronized
    fun clear() {
        pending.clear()
        publish()
    }

    /** The runner couldn't start, or the system stopped it: ends the run and returns what was still waiting. */
    @Synchronized
    fun abort(): List<W> {
        val left = listOfNotNull(starting) + pending
        pending.clear()
        starting = null
        currentKey = null
        busy = false
        publish()
        return left
    }

    private fun publish() {
        _waiting.value = pending.toList()
    }
}
