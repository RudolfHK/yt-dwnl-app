package io.github.rudolfhk.audiosaver.core.opus

import io.github.rudolfhk.audiosaver.core.audio.TimeRange
import io.github.rudolfhk.audiosaver.core.tag.TrackMetadata
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class OpusRemuxException(message: String) : IOException(message)

/**
 * Turns YouTube's Opus stream (WebM/Matroska, itag 249-251) into a standard Ogg Opus `.opus` file
 * (RFC 7845) - the same Opus packets, nothing re-encoded - with Vorbis-comment tags, the cover as
 * `METADATA_BLOCK_PICTURE` and loudness as `R128_TRACK_GAIN`.
 *
 * Granule positions are computed from each packet's TOC byte (not from the container's millisecond
 * timestamps), the encoder delay comes over as the header's pre-skip and WebM's DiscardPadding as
 * end trimming, so the decoded audio is sample-identical to the original. An optional [TimeRange]
 * cuts at packet boundaries (≤ 20 ms) with 80 ms of decoder pre-roll, as RFC 7845 recommends.
 *
 * The audio stays on disk: only the place, size and length of each packet are in memory (16 bytes
 * a packet). A two-hour set is over 100 MB, more than many phones give an app.
 */
object WebmOpusRemuxer {

    private const val SAMPLE_RATE = 48_000L
    private const val PRE_ROLL = 3_840L // 80 ms
    private const val MAX_PRE_SKIP = 65_535L
    private const val MAX_HEADER_BYTES = 64L * 1024 * 1024
    private const val MAX_PACKET_BYTES = 64L * 1024 * 1024

    fun remux(input: File, output: File, metadata: TrackMetadata?, range: TimeRange = TimeRange.ALL) =
        RandomAccessFile(input, "r").use { raf -> remux(BufferedFile(raf), output, metadata, range) }

    private fun remux(input: BufferedFile, output: File, metadata: TrackMetadata?, range: TimeRange) {
        val webm = WebmReader(input).read()
        val packets = webm.packets
        if (packets.count == 0) throw OpusRemuxException("The Opus stream contains no audio")
        val head = webm.opusHead.copyOf()
        if (head.size < 19 || String(head, 0, 8, Charsets.ISO_8859_1) != "OpusHead") throw OpusRemuxException("Missing OpusHead")
        val preSkip = (ByteBuffer.wrap(head, 10, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF).toLong()

        val totalPlayable = packets.totalSamples - preSkip - webm.endPaddingSamples
        val startSample = range.startMs * SAMPLE_RATE / 1000
        val endSample = (range.endMs?.let { it * SAMPLE_RATE / 1000 } ?: totalPlayable).coerceAtMost(totalPlayable)
        if (endSample <= startSample) throw OpusRemuxException("Nothing left after trimming")

        // The packets to keep. [position]: where a packet starts in playback, the pre-skip removed.
        var position = -preSkip
        var first = -1
        var firstPosition = 0L
        var last = -1
        var keptTotal = 0L
        for (i in 0 until packets.count) {
            val duration = packets.samples(i)
            if (first < 0 && (startSample <= 0 || position + duration > startSample - PRE_ROLL)) {
                first = i
                firstPosition = position
            }
            if (first >= 0 && position < endSample) {
                last = i
                keptTotal += duration
            }
            position += duration
        }
        val newPreSkip = (startSample - firstPosition).coerceIn(0, MAX_PRE_SKIP)
        ByteBuffer.wrap(head, 10, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(newPreSkip.toShort())
        val finalGranule = minOf(keptTotal, newPreSkip + (endSample - maxOf(startSample, firstPosition + newPreSkip)))

        BufferedOutputStream(output.outputStream(), 256 * 1024).use { out ->
            val ogg = OggWriter(out, serial = (System.nanoTime() and 0x7FFFFFFF).toInt())
            ogg.packet(head, head.size, granule = 0, bos = true)
            ogg.flush()
            val tags = opusTags(metadata)
            ogg.packet(tags, tags.size, granule = 0)
            ogg.flush()
            val packet = ByteArray(packets.largest)
            var granule = 0L
            for (i in first..last) {
                // Cancelling interrupts the thread: hours of audio must stop then, not at their end.
                if (Thread.interrupted()) throw InterruptedIOException("Cancelled")
                granule += packets.samples(i)
                val isLast = i == last
                input.read(packets.offset(i), packet, packets.size(i))
                ogg.packet(packet, packets.size(i), granule = if (isLast) finalGranule else granule, eos = isLast)
                if (isLast) ogg.flush() else ogg.flushIfFull()
            }
        }
    }

    /** Samples (at 48 kHz) in one Opus packet, from its TOC byte (RFC 6716 section 3.1). */
    internal fun packetSamples(packet: ByteArray): Long {
        if (packet.isEmpty()) return 0
        val toc = packet[0].toInt() and 0xFF
        val config = toc shr 3
        val frameSamples = when {
            config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3] // SILK 10/20/40/60 ms
            config < 16 -> intArrayOf(480, 960)[config and 1] // hybrid 10/20 ms
            else -> intArrayOf(120, 240, 480, 960)[config and 3] // CELT 2.5/5/10/20 ms
        }
        val frames = when (toc and 3) {
            0 -> 1
            1, 2 -> 2
            else -> if (packet.size > 1) packet[1].toInt() and 0x3F else throw OpusRemuxException("Truncated Opus packet")
        }
        return frameSamples.toLong() * frames
    }

    /** OpusTags: vendor string + Vorbis comments (RFC 7845 section 5.2). */
    internal fun opusTags(metadata: TrackMetadata?): ByteArray {
        val comments = mutableListOf<String>()
        fun add(key: String, value: String?) {
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { comments += "$key=$it" }
        }
        if (metadata != null) {
            add("TITLE", metadata.title)
            add("ARTIST", metadata.artist)
            add("ALBUMARTIST", metadata.albumArtist ?: metadata.artist)
            add("ALBUM", metadata.album)
            add("DATE", metadata.dateText)
            add("TRACKNUMBER", metadata.trackNumber?.toString())
            add("TRACKTOTAL", metadata.trackTotal?.toString())
            add("COMMENT", metadata.comment)
            // Vorbis comments name the label ORGANIZATION; most players and taggers read LABEL.
            add("LABEL", metadata.label)
            add("ORGANIZATION", metadata.label)
            add("COPYRIGHT", metadata.copyright)
            // RFC 7845: Ogg Opus uses R128_TRACK_GAIN (relative to -23 LUFS), never REPLAYGAIN_*.
            add("R128_TRACK_GAIN", metadata.replayGain?.r128TrackGain?.toString())
            metadata.cover?.let { cover -> add("METADATA_BLOCK_PICTURE", Base64.getEncoder().encodeToString(flacPicture(cover.jpeg, cover.width, cover.height))) }
        }
        val vendor = "Media Keep".toByteArray(Charsets.UTF_8)
        val encoded = comments.map { it.toByteArray(Charsets.UTF_8) }
        val buffer = ByteBuffer.allocate(8 + 4 + vendor.size + 4 + encoded.sumOf { 4 + it.size }).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("OpusTags".toByteArray(Charsets.ISO_8859_1)).putInt(vendor.size).put(vendor).putInt(encoded.size)
        encoded.forEach { buffer.putInt(it.size).put(it) }
        return buffer.array()
    }

    /** A FLAC METADATA_BLOCK_PICTURE (front cover), the standard way to put art in Vorbis comments. */
    internal fun flacPicture(jpeg: ByteArray, width: Int, height: Int): ByteArray {
        val mime = "image/jpeg".toByteArray(Charsets.US_ASCII)
        return ByteBuffer.allocate(4 + 4 + mime.size + 4 + 4 * 4 + 4 + jpeg.size)
            .putInt(3).putInt(mime.size).put(mime).putInt(0)
            .putInt(width).putInt(height).putInt(24).putInt(0)
            .putInt(jpeg.size).put(jpeg).array()
    }

    // ---------------------------------------------------------------- WebM reading

    /** Random access through one buffer: a song has thousands of small elements, too many for a system call each. */
    private class BufferedFile(private val raf: RandomAccessFile) {
        val length: Long = raf.length()
        private val buffer = ByteArray(64 * 1024)
        private var start = 0L
        private var filled = 0

        /** The byte at [at], 0..255. */
        fun byteAt(at: Long): Int {
            if (at < start || at >= start + filled) fill(at)
            return buffer[(at - start).toInt()].toInt() and 0xFF
        }

        /** [size] bytes from [at] into the start of [into]. */
        fun read(at: Long, into: ByteArray, size: Int) {
            var done = 0
            while (done < size) {
                val from = at + done
                if (from < start || from >= start + filled) fill(from)
                val offset = (from - start).toInt()
                val n = minOf(filled - offset, size - done)
                buffer.copyInto(into, done, offset, offset + n)
                done += n
            }
        }

        private fun fill(at: Long) {
            filled = 0
            raf.seek(at)
            val n = if (at < length) raf.read(buffer) else -1
            if (n <= 0) throw OpusRemuxException("The WebM file is truncated")
            start = at
            filled = n
        }
    }

    /** Where each packet is in the file, how big it is and how long it plays, in file order. */
    private class Packets {
        private var offsets = LongArray(4096)
        private var sizes = IntArray(4096)
        private var samples = IntArray(4096)
        var count = 0
            private set
        var totalSamples = 0L
            private set
        var largest = 0
            private set

        fun add(offset: Long, size: Int, duration: Long) {
            if (count == offsets.size) {
                offsets = offsets.copyOf(count * 2)
                sizes = sizes.copyOf(count * 2)
                samples = samples.copyOf(count * 2)
            }
            offsets[count] = offset
            sizes[count] = size
            samples[count] = duration.toInt()
            count++
            totalSamples += duration
            largest = maxOf(largest, size)
        }

        fun offset(i: Int) = offsets[i]
        fun size(i: Int) = sizes[i]
        fun samples(i: Int) = samples[i].toLong()
    }

    private class Webm(val opusHead: ByteArray, val packets: Packets, val endPaddingSamples: Long)

    /** Just enough Matroska/EBML to find one Opus track's frames in a WebM file. */
    private class WebmReader(private val file: BufferedFile) {
        private var opusHead: ByteArray? = null
        private var trackNumber = -1L
        private val packets = Packets()
        private var endPadding = 0L

        fun read(): Webm {
            val header = element(0) ?: throw OpusRemuxException("Not a WebM file")
            if (header.id != 0x1A45DFA3L) throw OpusRemuxException("Not a WebM file")
            var pos = header.end
            while (pos < file.length) {
                val e = element(pos) ?: break
                if (e.id == 0x18538067L) readSegment(e)
                pos = e.end
            }
            return Webm(opusHead ?: throw OpusRemuxException("The WebM file has no Opus track"), packets, endPadding)
        }

        private fun readSegment(segment: Element) {
            forEachChild(segment) { e ->
                when (e.id) {
                    0x1654AE6BL -> forEachChild(e) { if (it.id == 0xAEL) readTrack(it) } // Tracks / TrackEntry
                    0x1F43B675L -> readCluster(e)
                }
            }
        }

        private fun readTrack(entry: Element) {
            var number = -1L
            var codec = ""
            var private: ByteArray? = null
            forEachChild(entry) { e ->
                when (e.id) {
                    0xD7L -> number = uint(e)
                    0x86L -> codec = String(bytes(e), Charsets.US_ASCII)
                    0x63A2L -> private = bytes(e)
                }
            }
            if (codec == "A_OPUS" && opusHead == null) {
                trackNumber = number
                opusHead = private ?: throw OpusRemuxException("Opus track without OpusHead")
            }
        }

        private fun readCluster(cluster: Element) {
            forEachChild(cluster) { e ->
                when (e.id) {
                    0xA3L -> readBlock(e) // SimpleBlock
                    0xA0L -> { // BlockGroup: Block + optional DiscardPadding (ns, signed)
                        var ours = false
                        var discardNs = 0L
                        forEachChild(e) { g ->
                            when (g.id) {
                                0xA1L -> ours = readBlock(g)
                                0x75A2L -> discardNs = sint(g)
                            }
                        }
                        if (ours) endPadding = discardNs.coerceAtLeast(0) * SAMPLE_RATE / 1_000_000_000L
                    }
                }
            }
        }

        /** Remembers where the block's packet is. True if it belongs to the Opus track. */
        private fun readBlock(block: Element): Boolean {
            val (track, trackLength) = vint(block.dataStart)
            if (track != trackNumber || opusHead == null) return false
            if (file.byteAt(block.dataStart + trackLength + 2) and 0x06 != 0) throw OpusRemuxException("Laced WebM blocks are not supported")
            val offset = block.dataStart + trackLength + 3
            val size = block.end - offset
            if (size < 0 || size > MAX_PACKET_BYTES) throw OpusRemuxException("Corrupt WebM block")
            // The first two bytes say how long the packet plays.
            val start = ByteArray(minOf(size, 2L).toInt()).also { file.read(offset, it, it.size) }
            packets.add(offset, size.toInt(), packetSamples(start))
            return true
        }

        private class Element(val id: Long, val dataStart: Long, val end: Long)

        private fun element(pos: Long): Element? {
            if (pos >= file.length) return null
            val first = file.byteAt(pos)
            if (first == 0) throw OpusRemuxException("Corrupt WebM element at $pos")
            val idLength = Integer.numberOfLeadingZeros(first) - 23
            if (idLength !in 1..4) throw OpusRemuxException("Corrupt WebM element id at $pos")
            var id = first.toLong()
            for (i in 1 until idLength) id = (id shl 8) or file.byteAt(pos + i).toLong()
            val sizeAt = pos + idLength
            val sizeFirst = file.byteAt(sizeAt)
            val sizeLength = Integer.numberOfLeadingZeros(sizeFirst) - 23
            if (sizeLength !in 1..8) throw OpusRemuxException("Corrupt WebM element size at $pos")
            var size = (sizeFirst and (0xFF shr sizeLength)).toLong()
            var allOnes = size == (0xFF shr sizeLength).toLong()
            for (i in 1 until sizeLength) {
                val b = file.byteAt(sizeAt + i)
                size = (size shl 8) or b.toLong()
                if (b != 0xFF) allOnes = false
            }
            val dataStart = sizeAt + sizeLength
            // Unknown size (live recordings): runs to the end of the file.
            val end = if (allOnes) file.length else dataStart + size
            if (end > file.length) throw OpusRemuxException("The WebM file is truncated")
            return Element(id, dataStart, end)
        }

        private inline fun forEachChild(parent: Element, block: (Element) -> Unit) {
            var pos = parent.dataStart
            while (pos < parent.end) {
                val e = element(pos) ?: break
                block(e)
                pos = e.end
            }
        }

        private fun bytes(e: Element): ByteArray {
            val size = e.end - e.dataStart
            if (size > MAX_HEADER_BYTES) throw OpusRemuxException("Implausibly large WebM element")
            return ByteArray(size.toInt()).also { file.read(e.dataStart, it, it.size) }
        }

        private fun uint(e: Element): Long = bytes(e).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }

        private fun sint(e: Element): Long {
            val b = bytes(e)
            if (b.isEmpty()) return 0
            var v = b[0].toLong() // sign-extended
            for (i in 1 until b.size) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v
        }

        /** EBML variable-length integer at [at] (marker bit removed) and its length. */
        private fun vint(at: Long): Pair<Long, Int> {
            val first = file.byteAt(at)
            val len = Integer.numberOfLeadingZeros(first) - 23
            if (len !in 1..8) throw OpusRemuxException("Corrupt block header")
            var v = (first and (0xFF shr len)).toLong()
            for (i in 1 until len) v = (v shl 8) or file.byteAt(at + i).toLong()
            return v to len
        }
    }

    // ---------------------------------------------------------------- Ogg writing

    /** Ogg pages (RFC 3533): packets split into 255-byte lacing values, pages of ~4 KiB. */
    private class OggWriter(private val out: OutputStream, private val serial: Int) {
        private val lacing = ArrayList<Int>()
        private val data = java.io.ByteArrayOutputStream()
        private var sequence = 0
        private var pageGranule = -1L // granule of the last packet completed on the current page
        private var continued = false // current page starts in the middle of a packet
        private var bos = false
        private var eos = false

        /** The first [size] bytes of [packet]. */
        fun packet(packet: ByteArray, size: Int, granule: Long, bos: Boolean = false, eos: Boolean = false) {
            if (bos) this.bos = true
            var offset = 0
            while (true) {
                val chunk = minOf(255, size - offset)
                if (lacing.size == 255) emit(midPacket = offset > 0)
                lacing += chunk
                data.write(packet, offset, chunk)
                offset += chunk
                if (chunk < 255) break // a lacing value below 255 ends the packet (0 for exact multiples)
            }
            pageGranule = granule
            if (eos) this.eos = true
        }

        fun flushIfFull() {
            if (data.size() >= 4096 || lacing.size >= 240) flush()
        }

        fun flush() {
            if (lacing.isNotEmpty()) emit(midPacket = false)
        }

        private fun emit(midPacket: Boolean) {
            val body = data.toByteArray()
            val headerType = (if (continued) 0x01 else 0) or (if (bos) 0x02 else 0) or (if (eos && !midPacket) 0x04 else 0)
            val header = ByteBuffer.allocate(27 + lacing.size).order(ByteOrder.LITTLE_ENDIAN)
                .put("OggS".toByteArray(Charsets.ISO_8859_1)).put(0).put(headerType.toByte())
                .putLong(pageGranule) // -1 when no packet ends on this page
                .putInt(serial).putInt(sequence++).putInt(0).put(lacing.size.toByte())
            lacing.forEach { header.put(it.toByte()) }
            val page = header.array() + body
            val crc = crc32(page)
            ByteBuffer.wrap(page, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)
            out.write(page)
            continued = midPacket
            bos = false
            lacing.clear()
            data.reset()
            pageGranule = -1
        }

        companion object {
            private val TABLE = IntArray(256) { i ->
                var r = i shl 24
                repeat(8) { r = if (r and 0x80000000.toInt() != 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
                r
            }

            /** Ogg's CRC-32: polynomial 0x04C11DB7, MSB first, no reflection, initial value 0. */
            fun crc32(bytes: ByteArray): Int {
                var crc = 0
                for (b in bytes) crc = (crc shl 8) xor TABLE[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
                return crc
            }
        }
    }
}
