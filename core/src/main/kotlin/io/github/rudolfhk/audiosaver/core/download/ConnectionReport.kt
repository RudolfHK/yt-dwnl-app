package io.github.rudolfhk.audiosaver.core.download

import java.util.Locale

/**
 * How a download with "parallel chunk downloads" on used its connections - so the user can see
 * whether the option gains anything on their network.
 *
 * The single-connection speed is measured, not assumed: the first chunk is always fetched alone
 * (to settle the request style), and its speed - minus the start-up of the connection - is the
 * baseline the parallel phase is compared with.
 */
data class ConnectionReport(
    /** What the settings asked for. */
    val requested: Int,
    /** Connections in use now (or, in a final report, in the parallel phase). */
    val connections: Int,
    /** Measured on the first chunk, fetched alone; null until known or if too quick to measure. */
    val singleConnectionBytesPerSecond: Long? = null,
    /** Average over the parallel phase; set in the final report. */
    val parallelBytesPerSecond: Long? = null,
    /** Why parallel downloading didn't (fully) happen; null when it did. */
    val note: Note? = null,
) {
    enum class Note {
        /** Two chunks or less: nothing to split. */
        TOO_SMALL,

        /** The server ignores byte ranges, so the file can only come in one piece. */
        RANGES_UNSUPPORTED,

        /** YouTube answered HTTP 429 with several connections open: continued with one. */
        RATE_LIMITED,
    }

    /** How much faster than one connection, once both speeds are known. */
    fun speedup(currentBytesPerSecond: Long? = parallelBytesPerSecond): Double? {
        val single = singleConnectionBytesPerSecond?.takeIf { it > 0 } ?: return null
        val now = currentBytesPerSecond?.takeIf { it > 0 } ?: return null
        return now.toDouble() / single
    }
}

/** The words for [ConnectionReport]s: a live line under the progress bar and a result line. */
object ParallelFormat {

    /** While downloading; [currentBytesPerSecond] is the overall speed right now. */
    fun live(report: ConnectionReport, currentBytesPerSecond: Long?): String = when (report.note) {
        ConnectionReport.Note.TOO_SMALL -> "Parallel download: not needed, the file is small"
        ConnectionReport.Note.RANGES_UNSUPPORTED -> "Parallel download: this server only sends whole files, so one connection"
        ConnectionReport.Note.RATE_LIMITED -> "Parallel download: YouTube allowed only one connection, continuing with one"
        null -> {
            val n = "${report.connections} connections"
            when {
                report.singleConnectionBytesPerSecond == null -> "Parallel download: $n"
                else -> "Parallel download: $n · " + gain(report.speedup(currentBytesPerSecond))
            }
        }
    }

    /** After the download, for the result card. */
    fun result(report: ConnectionReport): String = when (report.note) {
        ConnectionReport.Note.TOO_SMALL -> "Parallel download wasn't used: the file was small enough for one connection."
        ConnectionReport.Note.RANGES_UNSUPPORTED -> "Parallel download wasn't possible: the server only sends whole files."
        ConnectionReport.Note.RATE_LIMITED -> "Parallel download: YouTube allowed only one connection, so the rest came over one."
        null -> {
            val speed = report.parallelBytesPerSecond?.let { " at " + TransferFormat.speed(it) } ?: ""
            // Too quick to compare with one connection: then only the speed.
            listOfNotNull("Downloaded over ${report.connections} connections$speed", report.speedup()?.let(::gain)).joinToString(" · ")
        }
    }

    private fun gain(speedup: Double?): String = when {
        speedup == null -> "measuring the gain…"
        speedup < NO_GAIN_BELOW -> "no faster than one connection on this network"
        else -> String.format(Locale.ROOT, "≈%.1f× as fast as one connection", speedup)
    }

    /** Below this, the difference is within measuring noise: say so rather than claim a gain. */
    const val NO_GAIN_BELOW = 1.15
}
