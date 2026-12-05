package io.github.rudolfhk.audiosaver.core.download

import io.github.rudolfhk.audiosaver.core.engine.AudioContainer
import io.github.rudolfhk.audiosaver.core.engine.AudioStreamSource
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * YouTube's stream servers speak HTTP/2, where OkHttp multiplexes concurrent requests to one host
 * over a single TCP connection. "Parallel connections" must really be separate connections there,
 * or three requests just share one connection's bandwidth.
 */
class ParallelOverHttp2Test {

    @get:Rule val tmp = TemporaryFolder()

    private val payload = Random(7).nextBytes(1_000_000)
    private val server = MockWebServer()
    private val connections: MutableList<Int> = CopyOnWriteArrayList()
    private val protocols: MutableList<String> = CopyOnWriteArrayList()
    private val localhost = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val client = HandshakeCertificates.Builder().addTrustedCertificate(localhost.certificate).build().let { trust ->
        OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
    }

    @Before fun start() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(localhost).build().sslSocketFactory())
        server.protocols = listOf(Protocol.HTTP_2, Protocol.HTTP_1_1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                connections += request.connectionIndex
                protocols += request.requestLine.substringAfterLast(' ')
                val (from, to) = request.headers["Range"]!!.removePrefix("bytes=").split('-').map { it.toInt() }
                val end = minOf(to, payload.size - 1)
                return MockResponse.Builder().code(206)
                    .body(Buffer().write(payload, from, end - from + 1))
                    .throttleBody(5_000, 10, TimeUnit.MILLISECONDS)
                    .build()
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun source() = AudioStreamSource(server.url("/v").toString(), AudioContainer.M4A, null, null, payload.size.toLong())

    @Test fun `parallel chunks open separate connections even when the server offers http2`() {
        val target = tmp.newFile()
        runBlocking { HttpAudioDownloader(client, chunkSize = 100_000).download(source(), target, 3) { _, _ -> } }
        assertContentEquals(payload, target.readBytes())
        assertTrue(connections.toSet().size >= 3, "requests shared connections: $connections")
        assertTrue(protocols.all { it == "HTTP/1.1" }, "parallel chunks go over HTTP/1.1: ${protocols.toSet()}")
    }

    @Test fun `a single-connection download keeps using http2`() {
        val target = tmp.newFile()
        runBlocking { HttpAudioDownloader(client, chunkSize = 100_000).download(source(), target) { _, _ -> } }
        assertContentEquals(payload, target.readBytes())
        assertEquals(setOf("HTTP/2"), protocols.toSet(), "the server really speaks HTTP/2")
        assertEquals(1, connections.toSet().size)
    }
}
