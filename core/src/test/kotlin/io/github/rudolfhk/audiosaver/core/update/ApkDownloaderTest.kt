package io.github.rudolfhk.audiosaver.core.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApkDownloaderTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val apkBytes = Random(7).nextBytes(300_000)
    private val sha = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }
    private val requested: MutableList<String> = CopyOnWriteArrayList()
    private var checksumText = "$sha  MediaKeep-1.1.0.apk\n"
    private var stall = false

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                requested += path
                return when (path) {
                    "/MediaKeep-1.1.0.apk" -> MockResponse.Builder().body(Buffer().write(apkBytes))
                        .apply { if (stall) onResponseBody(SocketEffect.Stall) }.build()
                    "/MediaKeep-1.1.0.apk.sha256" -> MockResponse.Builder().body(checksumText).build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private val dir get() = File(tmp.root, "updates")
    private val release = Release("v1.1.0", "Media Keep 1.1.0", "https://github.com/x", Instant.EPOCH)
    private val target get() = ApkDownloader.fileFor(dir, release)
    private fun asset(sha256: String? = sha, checksum: Boolean = false, size: Long = apkBytes.size.toLong()) = ApkAsset(
        "MediaKeep-1.1.0.apk", server.url("/MediaKeep-1.1.0.apk").toString(), size, sha256,
        server.url("/MediaKeep-1.1.0.apk.sha256").toString().takeIf { checksum },
    )
    private val downloader = ApkDownloader(OkHttpClient(), requireHttps = false)
    private fun download(apk: ApkAsset, progress: MutableList<Long> = mutableListOf()) =
        runBlocking { downloader.download(apk, target) { done, _ -> progress += done } }

    @Test fun `downloads, checks GitHub's digest and reports progress`() {
        val progress = mutableListOf<Long>()
        val file = download(asset(), progress)
        assertEquals(File(dir, "MediaKeep-1.1.0.apk"), file)
        assertTrue(file.readBytes().contentEquals(apkBytes))
        assertEquals(apkBytes.size.toLong(), progress.last())
        assertEquals(progress.sorted(), progress)
        assertEquals(listOf("/MediaKeep-1.1.0.apk"), requested)
    }

    @Test fun `without a digest the checksum file next to the apk is used`() {
        download(asset(sha256 = null, checksum = true))
        assertEquals(listOf("/MediaKeep-1.1.0.apk.sha256", "/MediaKeep-1.1.0.apk"), requested)
        assertTrue(target.isFile)
    }

    @Test fun `a wrong checksum keeps nothing`() {
        val e = assertFailsWith<UpdateDownloadException> { download(asset(sha256 = "0".repeat(64))) }
        assertTrue(e.message!!.contains("checksum"), e.message)
        assertFalse(target.exists())
        assertEquals(emptyList(), dir.list()!!.toList(), "no partial file left")
    }

    @Test fun `a short download keeps nothing`() {
        val e = assertFailsWith<UpdateDownloadException> { download(asset(size = apkBytes.size + 10L)) }
        assertTrue(e.message!!.contains("incomplete"), e.message)
        assertEquals(emptyList(), dir.list()!!.toList())
    }

    @Test fun `no checksum at all means no download`() {
        val e = assertFailsWith<UpdateDownloadException> { download(asset(sha256 = null)) }
        assertTrue(e.message!!.contains("no checksum"), e.message)
        checksumText = "nothing useful"
        assertFailsWith<UpdateDownloadException> { download(asset(sha256 = null, checksum = true)) }
        assertFalse(requested.contains("/MediaKeep-1.1.0.apk"), "the apk itself was never requested")
    }

    @Test fun `only https links in the app`() {
        val e = assertFailsWith<UpdateDownloadException> { runBlocking { ApkDownloader(OkHttpClient()).download(asset(), target) } }
        assertTrue(e.message!!.contains("https"), e.message)
        assertTrue(requested.isEmpty())
    }

    @Test fun `a checked download is used again without downloading`() {
        download(asset())
        requested.clear()
        download(asset())
        assertTrue(requested.isEmpty())
        target.writeBytes(byteArrayOf(1, 2, 3))
        download(asset())
        assertEquals(listOf("/MediaKeep-1.1.0.apk"), requested, "a broken copy is downloaded again")
        assertTrue(target.readBytes().contentEquals(apkBytes))
    }

    @Test fun `cancelling leaves no partial file`() = runBlocking {
        stall = true
        val job = async { downloader.download(asset(), target) }
        delay(300)
        job.cancel()
        assertFailsWith<CancellationException> { job.await() }
        delay(100)
        assertEquals(emptyList(), dir.list().orEmpty().toList())
    }

    @Test fun `clean up keeps only newer downloads`() {
        dir.mkdirs()
        listOf("MediaKeep-1.0.0.apk", "MediaKeep-1.1.0.apk", "MediaKeep-1.2.0.apk", "MediaKeep-1.2.0.apk.part").forEach { File(dir, it).writeText("x") }
        ApkDownloader.cleanUp(dir, installedVersion = "1.1.0")
        assertEquals(listOf("MediaKeep-1.2.0.apk"), dir.list()!!.toList())
    }
}
