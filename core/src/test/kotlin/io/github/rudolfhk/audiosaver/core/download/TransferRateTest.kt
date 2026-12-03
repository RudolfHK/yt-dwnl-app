package io.github.rudolfhk.audiosaver.core.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransferRateTest {
    private val s = 1_000_000_000L

    @Test fun `nothing until a second of data, then the speed`() {
        val rate = TransferRate()
        assertNull(rate.perSecond)
        rate.update(0, 0)
        rate.update(s / 2, 500_000)
        assertNull(rate.perSecond, "half a second says nothing yet")
        rate.update(s, 1_000_000)
        assertEquals(1_000_000, rate.perSecond)
        assertEquals(9, rate.secondsLeft(10_000_000))
    }

    @Test fun `follows a change of speed within the window`() {
        val rate = TransferRate(windowNanos = 4 * s)
        var bytes = 0L
        for (t in 0..10) { rate.update(t * s, bytes); bytes += 2_000_000 } // 2 MB/s for 10 s
        assertEquals(2_000_000, rate.perSecond)
        for (t in 11..20) { bytes += 500_000; rate.update(t * s, bytes) } // drops to 0.5 MB/s
        assertEquals(500_000, rate.perSecond, "old fast samples have left the window")
    }

    @Test fun `smooths uneven reports`() {
        val rate = TransferRate()
        var bytes = 0L
        // Bursty: 64 kB every 20 ms, with a 300 ms pause every 10 reports - about 2.1 MB/s overall.
        var t = 0L
        repeat(200) { i ->
            bytes += 65_536
            t += if (i % 10 == 9) 300_000_000 else 20_000_000
            rate.update(t, bytes)
        }
        val bps = rate.perSecond!!
        assertTrue(bps in 1_000_000..1_500_000, "smoothed rate $bps")
    }

    @Test fun `unknown total, stalls and finishing`() {
        val rate = TransferRate()
        rate.update(0, 0)
        rate.update(2 * s, 2_000_000)
        assertNull(rate.secondsLeft(null), "no total, no estimate")
        assertEquals(0, rate.secondsLeft(2_000_000))
        rate.update(6 * s, 2_000_000)
        rate.update(7 * s, 2_000_000)
        assertNull(rate.secondsLeft(10_000_000), "stalled: no made-up estimate")
        assertEquals(0, rate.perSecond)
    }

    @Test fun `absurd estimates are not shown, a restart resets`() {
        val rate = TransferRate()
        rate.update(0, 0)
        rate.update(10 * s, 10)
        assertNull(rate.secondsLeft(10_000_000_000), "1 byte/s for 10 GB: not shown")
        rate.update(11 * s, 0) // counter went back: new transfer
        assertNull(rate.perSecond)
    }

    @Test fun formatting() {
        assertEquals("1.8 MB/s", TransferFormat.speed(1_840_000))
        assertEquals("850 kB/s", TransferFormat.speed(850_000))
        assertEquals("900 B/s", TransferFormat.speed(900))
        assertEquals("1 s", TransferFormat.duration(0))
        assertEquals("45 s", TransferFormat.duration(45))
        assertEquals("3 min 05 s", TransferFormat.duration(185))
        assertEquals("1 h 20 min", TransferFormat.duration(4_800))
    }
}
