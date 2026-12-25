package io.github.rudolfhk.audiosaver.core.opus

import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test

class LongOpusTrackTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun `hours of audio are streamed from disk, not held in memory`() {
        val sink = File("/dev/null")
        assumeTrue("needs /dev/null", sink.exists())
        // 600 MB of packets: more than the test JVM's 512 MB heap, as a long mix is more than a phone gives an app.
        val webm = File(tmp.root, "long.webm").also { sparseWebm(it, packets = 6_000, packetSize = 100_000) }
        WebmOpusRemuxer.remux(webm, sink, metadata = null)
    }

    /** A WebM with one Opus track whose packets are all zeros. Written sparse, so it takes almost no disk space. */
    private fun sparseWebm(file: File, packets: Int, packetSize: Int) = RandomAccessFile(file, "rw").use { raf ->
        fun bytes(vararg values: Int) = raf.write(ByteArray(values.size) { values[it].toByte() })
        /** An EBML size in 8 bytes: a marker byte and 7 bytes of value. */
        fun size(value: Long) {
            raf.write(0x01)
            for (shift in 48 downTo 0 step 8) raf.write((value shr shift).toInt() and 0xFF)
        }
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray(Charsets.ISO_8859_1)).put(1).put(2).putShort(312).putInt(48_000).putShort(0).put(0).array()
        val block = 1 + 8 + 4 + packetSize.toLong() // id, size, block header, packet
        bytes(0x1A, 0x45, 0xDF, 0xA3, 0x80) // EBML header, empty
        bytes(0x18, 0x53, 0x80, 0x67) // Segment
        size(4 + 1 + 35 + 4 + 8 + packets * block)
        bytes(0x16, 0x54, 0xAE, 0x6B, 0x80 or 35) // Tracks
        bytes(0xAE, 0x80 or 33, 0xD7, 0x81, 0x01, 0x86, 0x86) // TrackEntry, track 1, codec id
        raf.write("A_OPUS".toByteArray(Charsets.US_ASCII))
        bytes(0x63, 0xA2, 0x80 or 19)
        raf.write(head)
        bytes(0x1F, 0x43, 0xB6, 0x75) // Cluster
        size(packets * block)
        repeat(packets) {
            raf.write(0xA3) // SimpleBlock
            size(4 + packetSize.toLong())
            bytes(0x81, 0, 0, 0x80) // track 1, time 0, keyframe
            raf.seek(raf.filePointer + packetSize)
        }
        raf.setLength(raf.filePointer)
    }
}
