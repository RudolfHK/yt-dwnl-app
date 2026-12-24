package io.github.rudolfhk.audiosaver.core.audio

import io.github.rudolfhk.audiosaver.core.mp3.Mp3Encoder
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DistinctFormatSinkTest {

    private class Recorder : PcmSink {
        val calls = mutableListOf<String>()
        override fun start(sampleRate: Int, channels: Int) { calls += "start $sampleRate x $channels" }
        override fun write(samples: ShortArray, count: Int) { calls += "write $count" }
    }

    @Test fun `a format reported again is passed on only when it changed`() {
        val recorder = Recorder()
        val sink = DistinctFormatSink(recorder)
        sink.start(44100, 2)
        sink.start(44100, 2)
        sink.write(ShortArray(8), 8)
        sink.start(44100, 2)
        sink.write(ShortArray(8), 4)
        sink.start(48000, 2)
        assertEquals(listOf("start 44100 x 2", "write 8", "write 4", "start 48000 x 2"), recorder.calls)
    }

    /** One second of a 440 Hz tone, stereo, in blocks of 1024 frames as a decoder hands them out. */
    private fun encode(sink: (Mp3Encoder) -> PcmSink, repeatStartAfterBlock: Int?): ByteArray {
        val bytes = ByteArrayOutputStream()
        val encoder = Mp3Encoder(bytes)
        val target = sink(encoder)
        target.start(44100, 2)
        val block = ShortArray(2048)
        for (b in 0 until 43) {
            for (f in 0 until 1024) {
                val v = (sin(2 * PI * 440 * (b * 1024 + f) / 44100) * 12000).toInt().toShort()
                block[2 * f] = v
                block[2 * f + 1] = v
            }
            target.write(block, block.size)
            if (b == repeatStartAfterBlock) target.start(44100, 2) // the decoder reports the same format again
        }
        encoder.finish()
        return bytes.toByteArray()
    }

    @Test fun `the same format reported mid-track doesn't restart the MP3 encoder`() {
        val clean = encode({ it }, repeatStartAfterBlock = null)
        // Without the guard LAME starts over: its buffered frames are lost and a gap is encoded.
        assertFalse(clean.contentEquals(encode({ it }, repeatStartAfterBlock = 20)), "a raw second start changes nothing")
        assertContentEquals(clean, encode(::DistinctFormatSink, repeatStartAfterBlock = 20))
    }
}
