package io.github.rudolfhk.audiosaver.core.download

import io.github.rudolfhk.audiosaver.core.engine.AudioSaveException
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.RemoteFile
import io.github.rudolfhk.audiosaver.core.engine.RequestVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

fun interface DownloadProgressListener {
    /** [totalBytes] is null when the size is genuinely unknown - show an indeterminate bar then. */
    fun onProgress(bytesDownloaded: Long, totalBytes: Long?)

    /** Only when parallel connections were asked for: how many are in use and what they gain. */
    fun onConnections(report: ConnectionReport) {}
}

/**
 * Streams an audio URL to a file. When the size is known up front it downloads in HTTP Range
 * chunks: a dropped connection resumes from the last byte received, and it is what YouTube's stream hosts serve at full speed
 * (one huge un-ranged request gets throttled). Cancellation is checked between every buffer read
 * and also aborts the in-flight HTTP call immediately.
 */
class HttpAudioDownloader(
    private val client: OkHttpClient,
    private val chunkSize: Long = DEFAULT_CHUNK_SIZE,
    private val maxAttemptsPerChunk: Int = 3,
) {

    /**
     * [connections] > 1 fetches chunks over that many parallel connections (big video files). The
     * first chunk is always fetched alone, to find the request style the host accepts; if the host
     * then rate-limits (HTTP 429) the download drops back to one connection instead of failing.
     */
    suspend fun download(
        source: RemoteFile,
        target: File,
        connections: Int = 1,
        listener: DownloadProgressListener,
    ): Long = withContext(Dispatchers.IO) {
        val known = source.contentLength?.takeIf { it > 0 }
        val requested = connections.coerceIn(1, MAX_CONNECTIONS)
        if (requested > 1) {
            if (known != null && known > chunkSize * 2) {
                val variants = Variants(source)
                try {
                    return@withContext ParallelDownload(source, variants, known, target, listener, requested).run()
                } catch (_: RangesNotHonoured) {
                    // Host sends whole files only: the sequential path knows how to take that.
                    listener.onConnections(ConnectionReport(requested, 1, note = ConnectionReport.Note.RANGES_UNSUPPORTED))
                }
            } else {
                listener.onConnections(ConnectionReport(requested, 1, note = ConnectionReport.Note.TOO_SMALL))
            }
        }
        downloadSequential(source, target, listener)
    }

    /**
     * Parallel chunks go over HTTP/1.1 on purpose: with HTTP/2 (which YouTube's servers speak)
     * OkHttp would multiplex the "parallel" requests over a single TCP connection - three streams
     * sharing one connection's bandwidth instead of three connections.
     */
    private val parallelClient: OkHttpClient by lazy { client.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build() }

    private suspend fun downloadSequential(source: RemoteFile, target: File, listener: DownloadProgressListener): Long =
        withContext(Dispatchers.IO) {
            val out = storing { target.outputStream() }.buffered(BUFFER_SIZE)
            val written = try {
                val known = source.contentLength?.takeIf { it > 0 }
                val variants = Variants(source)
                val received = if (known != null) {
                    downloadRanged(source, variants, known, out, listener)
                } else {
                    downloadWhole(source, variants, out, listener)
                }
                storing { out.flush() }
                received
            } catch (e: Throwable) {
                runCatching { out.close() }
                throw e
            }
            storing { out.close() }
            written
        }

    /**
     * Runs a write to the phone's storage. A failure (a full disk above all) is reported as
     * [FailureReason.STORAGE]: as a plain IOException it would count as a dropped connection, be
     * retried, and tell the user to check the Wi-Fi.
     */
    private inline fun <T> storing(write: () -> T): T = try {
        write()
    } catch (e: IOException) {
        throw AudioSaveException(FailureReason.STORAGE, "Couldn't write the download: ${e.message ?: e::class.java.simpleName}", e)
    }

    /** Small downloads such as thumbnails: the whole body, at most [maxBytes]. */
    suspend fun fetchBytes(url: String, maxBytes: Int = 8 * 1024 * 1024): ByteArray = withContext(Dispatchers.IO) {
        // A malformed URL (from the extractor) is a failure like any other, not a crash.
        val request = try {
            Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
        } catch (e: IllegalArgumentException) {
            throw AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Invalid URL: $url", e)
        }
        try {
            execute(request) { code, body ->
                if (code != 200) throw httpFailure(code)
                val out = java.io.ByteArrayOutputStream()
                val copied = copy(body, out, maxBytes.toLong() + 1) {}
                if (copied > maxBytes) throw IOException("Response larger than $maxBytes bytes")
                out.toByteArray()
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw networkFailure(e)
        }
    }

    /**
     * Walks through the source's request variants: the current one is used until the host refuses
     * it, then the next one is tried for the same bytes. Refusals don't count as network failures.
     */
    private class Variants(source: RemoteFile) {
        private val all = source.requestVariants.ifEmpty { listOf(RequestVariant("default", source.requestHeaders)) }
        private var index = 0
        private var requestNumber = 0
        val current: RequestVariant get() = all[index]
        val tried: String get() = all.take(index + 1).joinToString { it.name }

        /**
         * Moves past [failed] (the variant the refused request used); false when there is none
         * left. Parallel connections may report the same refusal - only the first one moves on.
         */
        @Synchronized fun next(failed: RequestVariant = current): Boolean {
            if (failed !== all[index]) return true
            return (index + 1 < all.size).also { if (it) index++ }
        }

        @Synchronized fun nextRequestNumber() = requestNumber++
    }

    /** The host refused this way of asking (or ignored the range): try the next variant. */
    private class VariantRejected(val failure: AudioSaveException) : IOException(failure.detail)

    private suspend fun downloadRanged(
        source: RemoteFile,
        variants: Variants,
        total: Long,
        out: OutputStream,
        listener: DownloadProgressListener,
    ): Long {
        var done = 0L
        var failuresInARow = 0
        listener.onProgress(0, total)
        while (done < total) {
            val end = minOf(done + chunkSize, total) - 1
            val from = done
            val variant = variants.current
            try {
                execute(request(source, variant, variants, from, end)) { code, body ->
                    val expected = end - from + 1
                    val limit = when {
                        code == 206 -> expected
                        code == 200 && variant.rangeAsQueryParameter -> {
                            // The range came in the URL, so a plain 200 is normal - but only if the host
                            // honoured it. A full-file answer would silently write the wrong bytes.
                            if (body.contentLength > 0 && body.contentLength != expected) {
                                throw VariantRejected(
                                    AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Stream host ignored the range parameter"),
                                )
                            }
                            expected
                        }
                        // Server ignored the Range header and sent the whole file; only usable when starting at 0.
                        code == 200 -> if (from == 0L) total else throw IOException("Server stopped honouring Range requests")
                        code in REJECTED -> throw VariantRejected(httpFailure(code))
                        else -> throw httpFailure(code)
                    }
                    copy(body, out, limit) { copied ->
                        done = from + copied
                        listener.onProgress(done, total)
                    }
                }
                if (done == from) throw IOException("Empty response for bytes $from-$end")
                failuresInARow = 0
            } catch (e: VariantRejected) {
                if (!variants.next(variant)) throw refusedByAll(e.failure, variants)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                // Bytes already written stay written; the next attempt resumes from `done`. A drop
                // after new bytes is a slow line, not a dead one: only attempts that got nothing count.
                failuresInARow = if (done > from) 1 else failuresInARow + 1
                if (failuresInARow >= maxAttemptsPerChunk) throw networkFailure(e)
                delay(RETRY_DELAY_MS * failuresInARow)
            }
        }
        if (done != total) {
            throw AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Received $done of $total bytes")
        }
        return done
    }

    private suspend fun downloadWhole(source: RemoteFile, variants: Variants, out: OutputStream, listener: DownloadProgressListener): Long {
        while (true) {
            try {
                return execute(request(source, variants.current, variants, null, null)) { code, body ->
                    if (code in REJECTED) throw VariantRejected(httpFailure(code))
                    if (code != 200) throw httpFailure(code)
                    val headerLength = body.contentLength.takeIf { it > 0 }
                    listener.onProgress(0, headerLength)
                    val received = copy(body, out, headerLength ?: Long.MAX_VALUE) { listener.onProgress(it, headerLength) }
                    if (headerLength != null && received != headerLength) {
                        throw AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Received $received of $headerLength bytes")
                    }
                    received
                }
            } catch (e: VariantRejected) {
                if (!variants.next()) throw refusedByAll(e.failure, variants)
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw networkFailure(e)
            }
        }
    }

    /** A plain 200 to a Range request: parallel chunks are impossible with this host. */
    private class RangesNotHonoured : IOException("Host ignores Range requests")

    /** Rate-limited while several connections were open: worth retrying with one. */
    private class TooManyConnections : IOException("HTTP 429 with parallel connections")

    /**
     * Chunks are handed out from a queue to [lanes] workers, each writing straight to its offset in
     * the file. Lane 0 never stops while chunks remain. The others stop picking up new chunks once
     * the host has rate-limited the download, so it carries on with one connection. All lanes may
     * hear the 429 at once: the others hand their chunk back, lane 0 waits for them and asks again.
     */
    private inner class ParallelDownload(
        private val source: RemoteFile,
        private val variants: Variants,
        private val total: Long,
        private val target: File,
        private val listener: DownloadProgressListener,
        private val lanes: Int,
    ) {
        private val queue = java.util.concurrent.ConcurrentLinkedQueue<LongRange>()
        private val received = java.util.concurrent.atomic.AtomicLong()
        private val activeLanes = java.util.concurrent.atomic.AtomicInteger(lanes)

        /** Lanes besides lane 0 that are still at work. */
        private val helpers = java.util.concurrent.atomic.AtomicInteger()
        private val progressLock = Any()

        // Single-connection baseline: the first chunk (fetched alone), from a quarter of the way
        // in - so connection set-up and TCP slow start don't make one connection look slower.
        private var baselineFromBytes = -1L
        private var baselineFromNanos = 0L
        @Volatile private var singleBytesPerSecond: Long? = null

        suspend fun run(): Long {
            var from = 0L
            while (from < total) {
                val end = minOf(from + chunkSize, total) - 1
                queue += from..end
                from = end + 1
            }
            storing { java.io.RandomAccessFile(target, "rw") }.use { file ->
                storing { file.setLength(0) }
                val channel = file.channel
                report()
                val first = queue.poll()!!
                fetch(channel, first, lane = 0, firstChunk = true)
                singleBytesPerSecond = measuredBaseline(first.last - first.first + 1)
                connections(ConnectionReport(lanes, lanes, singleBytesPerSecond))
                val parallelFromNanos = System.nanoTime()
                val parallelFromBytes = received.get()
                helpers.set(lanes - 1)
                kotlinx.coroutines.coroutineScope {
                    repeat(lanes) { lane ->
                        launch {
                            try {
                                while (lane < activeLanes.get()) {
                                    val range = queue.poll() ?: break
                                    fetch(channel, range, lane, firstChunk = false)
                                }
                            } finally {
                                if (lane > 0) helpers.decrementAndGet()
                            }
                        }
                    }
                }
                // Chunks handed back by lanes that stopped after a 429.
                while (true) fetch(channel, queue.poll() ?: break, lane = 0, firstChunk = false)
                storing { channel.force(false) }
                val span = System.nanoTime() - parallelFromNanos
                val parallelBps = if (span > 0) ((received.get() - parallelFromBytes) * 1e9 / span).toLong() else null
                val limited = activeLanes.get() < lanes
                connections(
                    ConnectionReport(
                        requested = lanes,
                        connections = if (limited) 1 else lanes,
                        singleConnectionBytesPerSecond = singleBytesPerSecond,
                        parallelBytesPerSecond = parallelBps,
                        note = if (limited) ConnectionReport.Note.RATE_LIMITED else null,
                    ),
                )
            }
            val done = received.get()
            if (done != total) throw AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Received $done of $total bytes")
            return done
        }

        private fun report() = synchronized(progressLock) { listener.onProgress(received.get(), total) }

        private fun connections(report: ConnectionReport) = synchronized(progressLock) { listener.onConnections(report) }

        private fun measuredBaseline(chunkLength: Long): Long? {
            if (baselineFromBytes < 0) return null
            val span = System.nanoTime() - baselineFromNanos
            // Too quick to time reliably (a tiny chunk on a fast line): better no number than a wrong one.
            if (span < MIN_BASELINE_NANOS) return null
            return ((chunkLength - baselineFromBytes) * 1e9 / span).toLong()
        }

        private suspend fun fetch(channel: java.nio.channels.FileChannel, range: LongRange, lane: Int, firstChunk: Boolean) {
            var pos = range.first
            var failuresInARow = 0
            var refusalsInARow = 0
            while (pos <= range.last) {
                val variant = variants.current
                val from = pos
                try {
                    execute(request(source, variant, variants, from, range.last), parallelClient) { code, body ->
                        val expected = range.last - from + 1
                        when {
                            code == 206 -> Unit
                            code == 200 && variant.rangeAsQueryParameter ->
                                if (body.contentLength > 0 && body.contentLength != expected) {
                                    throw VariantRejected(AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Stream host ignored the range parameter"))
                                }
                            code == 200 -> throw RangesNotHonoured()
                            code == 429 -> throw TooManyConnections()
                            code in REJECTED -> throw VariantRejected(httpFailure(code))
                            else -> throw httpFailure(code)
                        }
                        copy(body, PositionalOutput(channel, from), expected) { copied ->
                            received.addAndGet(from + copied - pos)
                            pos = from + copied
                            if (firstChunk && baselineFromBytes < 0 && pos - range.first >= (range.last - range.first + 1) / 4) {
                                baselineFromBytes = pos - range.first
                                baselineFromNanos = System.nanoTime()
                            }
                            report()
                        }
                    }
                    if (pos == from) throw IOException("Empty response for bytes $from-${range.last}")
                    failuresInARow = 0
                    refusalsInARow = 0
                } catch (e: RangesNotHonoured) {
                    if (firstChunk) throw e
                    throw AudioSaveException(FailureReason.DOWNLOAD_FAILED, "Server stopped honouring Range requests")
                } catch (e: TooManyConnections) {
                    if (activeLanes.getAndSet(1) > 1) {
                        connections(ConnectionReport(lanes, 1, singleBytesPerSecond, note = ConnectionReport.Note.RATE_LIMITED))
                    }
                    if (lane == 0) {
                        if (++refusalsInARow >= maxAttemptsPerChunk) throw httpFailure(429)
                        // The others may still be receiving their last chunk: only alone is it one connection.
                        while (helpers.get() > 0) delay(HELPER_POLL_MS)
                        delay(RETRY_DELAY_MS * refusalsInARow)
                    }
                } catch (e: VariantRejected) {
                    if (!variants.next(variant)) throw refusedByAll(e.failure, variants)
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    // As in downloadRanged: a drop after new bytes doesn't use up the attempts.
                    failuresInARow = if (pos > from) 1 else failuresInARow + 1
                    if (failuresInARow >= maxAttemptsPerChunk) throw networkFailure(e)
                    if (firstChunk) baselineFromBytes = -1 // the retry pause mustn't count as slow speed
                    delay(RETRY_DELAY_MS * failuresInARow)
                }
                // A lane told to stop hands the rest of its chunk back to lane 0.
                if (pos <= range.last && lane >= activeLanes.get()) {
                    queue += pos..range.last
                    return
                }
            }
        }
    }

    /** Writes at a fixed place in a file; FileChannel positional writes are safe from several threads. */
    private class PositionalOutput(private val channel: java.nio.channels.FileChannel, private var position: Long) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            val buffer = java.nio.ByteBuffer.wrap(b, off, len)
            while (buffer.hasRemaining()) position += channel.write(buffer, position)
        }
    }

    private fun refusedByAll(last: AudioSaveException, variants: Variants) =
        AudioSaveException(last.reason, "${last.detail} (tried: ${variants.tried})", last)

    private class Body(val stream: InputStream, val contentLength: Long)

    private suspend fun <T> execute(request: Request, via: OkHttpClient = client, handle: suspend (code: Int, body: Body) -> T): T {
        val call: Call = via.newCall(request)
        return cancelOnCancellation(call) {
            call.execute().use { response ->
                handle(response.code, Body(response.body.byteStream(), response.body.contentLength()))
            }
        }
    }

    /** Copies at most [limit] bytes, reporting the running count; returns bytes copied. */
    private suspend fun copy(body: Body, out: OutputStream, limit: Long, onProgress: (Long) -> Unit): Long {
        val buffer = ByteArray(BUFFER_SIZE)
        var copied = 0L
        while (copied < limit) {
            currentCoroutineContext().ensureActive()
            val n = body.stream.read(buffer, 0, minOf(buffer.size.toLong(), limit - copied).toInt())
            if (n < 0) break
            storing { out.write(buffer, 0, n) }
            copied += n
            onProgress(copied)
        }
        return copied
    }

    /** Builds the request for bytes [from]..[to] (or the whole file when both are null) in the given style. */
    private fun request(source: RemoteFile, variant: RequestVariant, variants: Variants, from: Long?, to: Long?): Request {
        val url = source.url.toHttpUrl().newBuilder().apply {
            if (variant.requestNumberParameter) addQueryParameter("rn", variants.nextRequestNumber().toString())
            if (variant.rangeAsQueryParameter && from != null) addQueryParameter("range", "$from-$to")
        }.build()
        return Request.Builder().url(url).apply {
            variant.headers.forEach { (name, value) -> header(name, value) }
            if (!variant.rangeAsQueryParameter && from != null) header("Range", "bytes=$from-$to")
            variant.postBody?.let { post(it.toRequestBody()) }
        }.build()
    }

    private fun httpFailure(code: Int): AudioSaveException {
        val hint = when (code) {
            403 -> " - the stream URL was refused (expired, or YouTube blocked this client). Retrying re-resolves it."
            404, 410 -> " - the stream no longer exists."
            429 -> " - too many requests; wait a bit before retrying."
            else -> ""
        }
        val reason = if (code == 429) FailureReason.RATE_LIMITED else FailureReason.DOWNLOAD_FAILED
        return AudioSaveException(reason, "Stream host answered HTTP $code$hint")
    }

    private fun networkFailure(e: IOException): AudioSaveException =
        AudioSaveException(
            FailureReason.NETWORK,
            "${e::class.java.simpleName}: ${e.message ?: "connection problem"}",
            e,
        )

    companion object {
        const val DEFAULT_CHUNK_SIZE = 2L * 1024 * 1024

        /** Answers that mean "not like this" rather than "not at all": worth trying the next variant. */
        private val REJECTED = setOf(400, 401, 403)
        private const val BUFFER_SIZE = 64 * 1024

        /** More than this rarely helps and only invites rate limiting. */
        const val MAX_CONNECTIONS = 3

        /** A baseline needs at least this much time to mean anything. */
        private const val MIN_BASELINE_NANOS = 20_000_000L
        private const val RETRY_DELAY_MS = 750L

        /** How often lane 0 looks whether the other connections are done. */
        private const val HELPER_POLL_MS = 100L
    }
}
