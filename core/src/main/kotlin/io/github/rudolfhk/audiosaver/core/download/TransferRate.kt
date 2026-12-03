package io.github.rudolfhk.audiosaver.core.download

import java.util.Locale
import kotlin.math.ceil

/**
 * Speed of something that counts up (downloaded bytes, encoded audio frames) and the time left,
 * measured over a sliding window: steady enough to read, quick enough to follow a real change.
 *
 * Nothing is reported until [minSpanNanos] of data exists - the first moments of a transfer
 * (connection setup, TCP slow start) say nothing about its speed. Not thread-safe; feed it from
 * one place. Times are passed in, so it is testable without a clock.
 */
class TransferRate(
    private val windowNanos: Long = 4_000_000_000L,
    private val minSpanNanos: Long = 1_000_000_000L,
) {
    private val times = ArrayDeque<Long>()
    private val counts = ArrayDeque<Long>()

    /** [count] is the running total (e.g. bytes so far), not an increment. */
    fun update(nowNanos: Long, count: Long) {
        if (times.isNotEmpty() && count < counts.last()) reset() // restarted from scratch
        times.addLast(nowNanos)
        counts.addLast(count)
        // Keep exactly one sample at or before the window's start, so the span covers the window.
        while (times.size > 2 && nowNanos - times[1] >= windowNanos) {
            times.removeFirst()
            counts.removeFirst()
        }
    }

    fun reset() {
        times.clear()
        counts.clear()
    }

    /** Units per second, or null while there's too little data to say. */
    val perSecond: Long?
        get() {
            if (times.size < 2) return null
            val span = times.last() - times.first()
            if (span < minSpanNanos) return null
            return ((counts.last() - counts.first()) * 1_000_000_000.0 / span).toLong()
        }

    /** Seconds until [total] is reached at the current speed; null if unknown or stalled. */
    fun secondsLeft(total: Long?): Long? {
        val rate = perSecond?.takeIf { it > 0 } ?: return null
        val remaining = (total ?: return null) - (counts.lastOrNull() ?: return null)
        if (remaining <= 0) return 0
        return ceil(remaining.toDouble() / rate).toLong().takeIf { it <= MAX_SECONDS_SHOWN }
    }

    companion object {
        /** Beyond a day an estimate is noise, not information. */
        const val MAX_SECONDS_SHOWN = 24L * 3600
    }
}

/** Short, human texts for speed and time left ("1.8 MB/s", "45 s", "3 min 05 s", "1 h 20 min"). */
object TransferFormat {
    fun speed(bytesPerSecond: Long): String = when {
        bytesPerSecond >= 1_000_000 -> String.format(Locale.ROOT, "%.1f MB/s", bytesPerSecond / 1_000_000.0)
        bytesPerSecond >= 1_000 -> String.format(Locale.ROOT, "%.0f kB/s", bytesPerSecond / 1_000.0)
        else -> "$bytesPerSecond B/s"
    }

    fun duration(seconds: Long): String = when {
        seconds < 60 -> "${seconds.coerceAtLeast(1)} s"
        seconds < 3600 -> String.format(Locale.ROOT, "%d min %02d s", seconds / 60, seconds % 60)
        else -> String.format(Locale.ROOT, "%d h %02d min", seconds / 3600, seconds % 3600 / 60)
    }
}
