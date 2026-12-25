package io.github.rudolfhk.audiosaver.core.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConnectionReportTest {

    @Test fun `gain is parallel speed over the measured single-connection speed`() {
        val r = ConnectionReport(3, 3, singleConnectionBytesPerSecond = 1_000_000, parallelBytesPerSecond = 2_600_000)
        assertEquals(2.6, r.speedup()!!, 0.001)
        assertEquals(1.5, r.speedup(1_500_000)!!, 0.001, "live: against the current speed")
        assertNull(ConnectionReport(3, 3).speedup(), "no baseline yet")
    }

    @Test fun `live line`() {
        assertEquals("Parallel download: 3 connections", ParallelFormat.live(ConnectionReport(3, 3), 2_000_000))
        assertEquals(
            "Parallel download: 3 connections · ≈2.4× as fast as one connection",
            ParallelFormat.live(ConnectionReport(3, 3, singleConnectionBytesPerSecond = 1_000_000), 2_400_000),
        )
        assertEquals(
            "Parallel download: 3 connections · no faster than one connection on this network",
            ParallelFormat.live(ConnectionReport(3, 3, singleConnectionBytesPerSecond = 1_000_000), 1_100_000),
        )
        assertEquals(
            "Parallel download: YouTube allowed only one connection, continuing with one",
            ParallelFormat.live(ConnectionReport(3, 1, note = ConnectionReport.Note.RATE_LIMITED), null),
        )
    }

    @Test fun `result line`() {
        assertEquals(
            "Downloaded over 3 connections at 4.5 MB/s · ≈3.0× as fast as one connection",
            ParallelFormat.result(ConnectionReport(3, 3, 1_500_000, 4_500_000)),
        )
        assertEquals(
            "Parallel download wasn't used: the file was small enough for one connection.",
            ParallelFormat.result(ConnectionReport(3, 1, note = ConnectionReport.Note.TOO_SMALL)),
        )
        assertEquals(
            "Downloaded over 2 connections at 900 kB/s",
            ParallelFormat.result(ConnectionReport(2, 2, null, 900_000)),
            "the download is over: nothing is being measured any more",
        )
    }
}
