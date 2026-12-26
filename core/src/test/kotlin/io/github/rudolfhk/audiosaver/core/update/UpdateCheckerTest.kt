package io.github.rudolfhk.audiosaver.core.update

import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateCheckerTest {

    private val server = MockWebServer()
    private val responses = mutableMapOf<String, MockResponse>()
    private val paths: MutableList<String> = CopyOnWriteArrayList()
    private val build = BuildInfo("1.0", "65cabc2 (dev, 2026-10-05)", LocalDate.of(2026, 10, 5))

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                paths += request.url.encodedPath
                return responses[request.url.encodedPath] ?: MockResponse.Builder().code(404).build()
            }
        }
        server.start()
    }

    @After fun stop() = server.close()

    private fun release(tag: String, published: String, prerelease: Boolean = false) = MockResponse.Builder().body(
        """{"tag_name":"$tag","name":"Release $tag","html_url":"https://github.com/x/releases/$tag",
           "published_at":"$published","draft":false,"prerelease":$prerelease,"assets":[],"body":"…"}""",
    ).build()

    private val appPath = "/repos/RudolfHK/yt-dwnl-app/releases/latest"
    private val extractorPath = "/repos/TeamNewPipe/NewPipeExtractor/releases/latest"

    private fun check() = runBlocking { UpdateChecker(OkHttpClient(), build, server.url("/").toString()).check() }

    private fun releaseWithAssets(assets: String) = MockResponse.Builder().body(
        """{"tag_name":"v1.1.0","name":"Media Keep 1.1.0","html_url":"https://github.com/x/releases/v1.1.0",
           "published_at":"2026-12-20T10:00:00Z","draft":false,"prerelease":false,"assets":[$assets]}""",
    ).build()

    @Test fun `the release's apk with GitHub's digest and the checksum file`() {
        val sha = "a".repeat(64)
        responses[appPath] = releaseWithAssets(
            """{"name":"MediaKeep-1.1.0.apk.sha256","browser_download_url":"https://github.com/d/MediaKeep-1.1.0.apk.sha256","size":86},
               {"name":"MediaKeep-1.1.0.apk","browser_download_url":"https://github.com/d/MediaKeep-1.1.0.apk","size":5478315,"digest":"sha256:${sha.uppercase()}"}""",
        )
        val apk = assertNotNull(check().appUpdate?.apk)
        assertEquals(ApkAsset("MediaKeep-1.1.0.apk", "https://github.com/d/MediaKeep-1.1.0.apk", 5_478_315, sha, "https://github.com/d/MediaKeep-1.1.0.apk.sha256"), apk)
    }

    @Test fun `no digest, no apk or a malformed digest`() {
        responses[appPath] = releaseWithAssets("""{"name":"MediaKeep-1.1.0.apk","browser_download_url":"https://github.com/d/a.apk","size":10,"digest":"sha256:xyz"}""")
        assertEquals(ApkAsset("MediaKeep-1.1.0.apk", "https://github.com/d/a.apk", 10), check().appUpdate?.apk)
        responses[appPath] = releaseWithAssets("""{"name":"notes.txt","browser_download_url":"https://github.com/d/notes.txt","size":10}""")
        val update = assertNotNull(check().appUpdate, "a release without an apk is still news")
        assertNull(update.apk)
    }

    @Test fun `nothing newer`() {
        responses[appPath] = release("v1.0", "2026-11-01T10:00:00Z")
        responses[extractorPath] = release("v0.26.5", "2026-08-15T12:00:00Z")
        val status = check()
        assertFalse(status.anything)
        assertNull(status.summary(build))
        assertEquals(setOf(appPath, extractorPath), paths.toSet(), "only the two release endpoints")
    }

    @Test fun `newer extractor release than the built-in commit`() {
        responses[extractorPath] = release("v0.27.0", "2026-11-10T08:00:00Z")
        val status = check()
        assertNull(status.appUpdate, "no app releases yet (404) is not an error")
        assertEquals("v0.27.0", status.newerExtractor?.tag)
        assertTrue(status.summary(build)!!.contains("65cabc2"))
    }

    @Test fun `a release on the pinned day itself is not newer`() {
        responses[extractorPath] = release("v0.26.6", "2026-10-05T20:00:00Z")
        assertNull(check().newerExtractor)
    }

    @Test fun `newer app and extractor at once`() {
        responses[appPath] = release("v1.1", "2026-11-12T08:00:00Z")
        responses[extractorPath] = release("v0.27.0", "2026-11-10T08:00:00Z")
        val status = check()
        assertEquals("v1.1", status.appUpdate?.tag)
        assertTrue(status.summary(build)!!.startsWith("Version v1.1 of the app is available."))
    }

    @Test fun `prereleases are ignored`() {
        responses[appPath] = release("v2.0-beta", "2026-11-12T08:00:00Z", prerelease = true)
        assertNull(check().appUpdate)
    }

    @Test fun `server errors and garbage throw so the last result is kept`() {
        responses[appPath] = MockResponse.Builder().code(403).body("rate limit").build()
        assertFailsWith<IOException> { check() }
        responses[appPath] = MockResponse.Builder().body("<html>").build()
        assertFailsWith<IOException> { check() }
    }

    @Test fun `version comparison`() {
        assertTrue(Versions.isNewer("v1.0.1", "1.0"))
        assertTrue(Versions.isNewer("1.10", "1.9"))
        assertFalse(Versions.isNewer("v1.0", "1.0.0"))
        assertFalse(Versions.isNewer("0.9", "1.0"))
        assertFalse(Versions.isNewer("v1.0-rc1", "1.0"))
    }

    @Test fun `opening the app asks a few times a day at most`() {
        val interval = UpdateChecker.INTERVAL_MS
        assertTrue(UpdateChecker.isDue(0, 1_000))
        assertFalse(UpdateChecker.isDue(10 * interval, 11 * interval - 1))
        assertTrue(UpdateChecker.isDue(10 * interval, 11 * interval))
        assertTrue(UpdateChecker.isDue(10 * interval, 9 * interval), "clock moved back")
    }

    @Test fun `automatic updates and failed downloads ask sooner, but not every time`() {
        val hour = UpdateChecker.SOON_MS
        assertFalse(UpdateChecker.isDue(10 * hour, 11 * hour - 1, hour))
        assertTrue(UpdateChecker.isDue(10 * hour, 11 * hour, hour))
        assertFalse(UpdateChecker.isDue(10 * hour, 11 * hour), "opening the app isn't affected")
    }
}
