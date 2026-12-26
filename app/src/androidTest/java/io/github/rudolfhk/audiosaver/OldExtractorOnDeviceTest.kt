package io.github.rudolfhk.audiosaver

import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.core.download.HttpAudioDownloader
import io.github.rudolfhk.audiosaver.core.engine.CollectionPage
import io.github.rudolfhk.audiosaver.core.engine.ExtractionEngine
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.PageToken
import io.github.rudolfhk.audiosaver.core.engine.ResolvedAudio
import io.github.rudolfhk.audiosaver.core.history.HistoryLog
import io.github.rudolfhk.audiosaver.core.link.CollectionRef
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.pipeline.AudioDownloadPipeline
import io.github.rudolfhk.audiosaver.core.pipeline.BatchDownloader
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.update.BuildInfo
import io.github.rudolfhk.audiosaver.core.update.UpdateChecker
import io.github.rudolfhk.audiosaver.core.update.UpdateStatus
import io.github.rudolfhk.audiosaver.download.DownloadController
import io.github.rudolfhk.audiosaver.download.MediaStoreAudioSink
import io.github.rudolfhk.audiosaver.download.TagReviewQueue
import io.github.rudolfhk.audiosaver.settings.AdvancedSettings
import io.github.rudolfhk.audiosaver.ui.AudioSaverTheme
import io.github.rudolfhk.audiosaver.ui.FormatChoice
import io.github.rudolfhk.audiosaver.ui.FormatPreferences
import io.github.rudolfhk.audiosaver.ui.MainActions
import io.github.rudolfhk.audiosaver.ui.MainScreen
import io.github.rudolfhk.audiosaver.ui.MainViewModel
import io.github.rudolfhk.audiosaver.ui.NoActions
import io.github.rudolfhk.audiosaver.update.AppUpdater
import io.github.rudolfhk.audiosaver.update.InstallState
import io.github.rudolfhk.audiosaver.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * A download that an old extractor breaks: the app asks GitHub at once and offers automatic updates,
 * which are off until the user taps. The real screen and logic, with a stand-in for GitHub.
 */
@RunWith(AndroidJUnit4::class)
class OldExtractorOnDeviceTest {

    @get:Rule val app = createAndroidComposeRule<MainActivity>()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val models = ViewModelStore()
    private val work = File(context.cacheDir, "old-extractor-test")
    private val id = VideoId.of("aqz-KE-bpKQ")
    private val hour = 60 * 60 * 1000L

    // ---------------------------------------------------------------- GitHub

    /** The latest release per repository. None: 404, as GitHub answers for a repository without one. */
    private val releases = ConcurrentHashMap<String, String>()
    @Volatile private var online = true
    private val checks = AtomicInteger()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        if (!online) throw IOException("offline")
        val path = chain.request().url.encodedPath
        if (path == "/repos/${UpdateChecker.APP_REPO}/releases/latest") checks.incrementAndGet()
        val release = releases.entries.firstOrNull { path == "/repos/${it.key}/releases/latest" }?.value
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (release != null) 200 else 404).message("GitHub")
            .body(release.orEmpty().toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun release(repo: String, assets: String = "") {
        releases[repo] = """{"tag_name":"v9.9.9","html_url":"https://github.com/$repo","published_at":"${Instant.now()}","assets":[$assets]}"""
    }

    // ---------------------------------------------------------------- the app around it

    @Before @After fun clean() {
        context.deleteSharedPreferences(SETTINGS)
        context.deleteSharedPreferences(UPDATES)
        work.deleteRecursively()
    }

    @After fun stop() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(models::clear)
        scope.cancel()
    }

    private fun updates(extractorAgeDays: Long = 10) =
        UpdateManager(context, http, BuildInfo("1.0.0", "test", LocalDate.now().minusDays(extractorAgeDays)), scope, UPDATES)

    private val controller by lazy {
        val engine = object : ExtractionEngine {
            override val description = "not used"
            override suspend fun resolve(videoId: VideoId): ResolvedAudio = error("not used")
            override suspend fun listCollection(ref: CollectionRef, page: PageToken?): CollectionPage = error("not used")
        }
        val pipeline = AudioDownloadPipeline(engine, HttpAudioDownloader(http), MediaStoreAudioSink(context), work)
        DownloadController(engine, pipeline, BatchDownloader(pipeline), HistoryLog(File(work, "history.jsonl")), TagReviewQueue(), scope)
    }

    private var askedForPermission = false

    /** The main screen as MainActivity shows it, on a phone that hasn't allowed "Install unknown apps" yet. */
    private fun show(updates: UpdateManager): MainViewModel {
        lateinit var model: MainViewModel
        app.activityRule.scenario.onActivity { activity ->
            val factory = viewModelFactory {
                initializer {
                    MainViewModel(
                        controller, FormatChoice(FormatPreferences(context)), AdvancedSettings(context, SETTINGS), updates,
                        AppUpdater(context, http, scope), MutableStateFlow(null),
                    )
                }
            }
            model = ViewModelProvider.create(models, factory)[MainViewModel::class]
            val actions = object : MainActions by NoActions {
                override fun onTurnOnAutoUpdates() = model.turnOnAutoUpdates()
                override fun onAllowInstalls() { askedForPermission = true }
                override fun onInstallUpdate(release: io.github.rudolfhk.audiosaver.core.update.Release) = model.installUpdate(release)
            }
            activity.setContent {
                val state by model.uiState.collectAsState()
                AudioSaverTheme { MainScreen(state, actions, needsInstallPermission = true) }
            }
        }
        return model
    }

    private fun fail(reason: FailureReason, detail: String) {
        controller.publish(DownloadState.Resolving(id))
        app.waitForIdle()
        controller.publish(DownloadState.Failed(id, reason, detail))
        app.waitForIdle()
    }

    private fun waitFor(what: String, condition: () -> Boolean) = app.waitUntil(what, 10_000) {
        app.waitForIdle() // the screen's state arrives on the main thread
        condition()
    }

    private fun see(text: Int, vararg values: Any) {
        val words = context.getString(text, *values)
        app.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(words))
        app.onNodeWithText(words).assertIsDisplayed()
    }

    private fun tap(button: Int) {
        see(button)
        app.onNodeWithText(context.getString(button)).performClick()
        app.waitForIdle()
    }

    private val stored get() = AdvancedSettings(context, SETTINGS).current

    // ---------------------------------------------------------------- tests

    @Test fun suchAnErrorAsksGitHubAtOnceAndOneTapTurnsAutomaticUpdatesOn() {
        val updates = updates()
        runBlocking { updates.refreshIfDue(now = System.currentTimeMillis() - 2 * hour) }
        assertEquals("nothing newer two hours ago", UpdateStatus(null, null), updates.status.value)
        val model = show(updates)
        assertFalse("off by default", model.uiState.value.autoUpdates)
        release(UpdateChecker.EXTRACTOR_REPO)

        fail(FailureReason.NETWORK, "timeout")
        assertEquals("no update repairs the network", 1, checks.get())

        fail(FailureReason.EXTRACTOR_BROKEN, "Could not get audio streams")
        waitFor("the answer from GitHub") { model.uiState.value.advice != null }
        assertEquals(2, checks.get())
        see(R.string.advice_title)
        see(R.string.advice_extractor)

        tap(R.string.advice_turn_on)
        waitFor("the switch") { model.uiState.value.autoUpdates }
        assertTrue("stays on after a restart", stored.installsAutomatically)
        waitFor("turning it on asks as well") { checks.get() == 3 }
        see(R.string.advice_on)
        tap(R.string.update_allow)
        assertTrue(askedForPermission)

        fail(FailureReason.EXTRACTOR_BROKEN, "Could not get audio streams")
        see(R.string.advice_title)
        assertEquals("at most once an hour", 3, checks.get())
    }

    @Test fun withoutTheDailyCheckTheAgeCountsAndTheTapTurnsBothOn() {
        AdvancedSettings(context, SETTINGS).update { it.copy(updateCheck = false) }
        release(UpdateChecker.APP_REPO, APK)
        val model = show(updates(extractorAgeDays = 61))

        fail(FailureReason.EXTRACTOR_BROKEN, "Could not get audio streams")
        see(R.string.advice_title)
        assertEquals("checks are off", 0, checks.get())

        tap(R.string.advice_turn_on)
        waitFor("the answer from GitHub") { model.uiState.value.advice?.release != null }
        assertTrue(stored.updateCheck)
        assertTrue(stored.installsAutomatically)
        see(R.string.advice_release, "9.9.9")

        // "Update now" brings a dismissed card back, because it shows the progress.
        app.activityRule.scenario.onActivity { model.dismissUpdate(model.uiState.value.update!!) }
        waitFor("the card is gone") { model.uiState.value.update == null }
        tap(R.string.advice_update_now)
        waitFor("the card") { model.uiState.value.update != null }
        waitFor("the download, which this stand-in refuses") { model.uiState.value.install is InstallState.Failed }
    }

    @Test fun checkNowAsksWheneverTheUserWantsAndSaysWhatCameOut() {
        val updates = updates()
        runBlocking { updates.refreshIfDue(now = System.currentTimeMillis() - 1000) }
        val model = show(updates)
        release(UpdateChecker.APP_REPO, APK)

        app.activityRule.scenario.onActivity { model.checkNow() }
        waitFor("the new version") { model.uiState.value.newVersion?.tag == "v9.9.9" }
        assertEquals("although GitHub answered a second ago", 2, checks.get())
        waitFor("the card") { model.uiState.value.update != null }

        // Dismissed by mistake: asking again brings the card back.
        app.activityRule.scenario.onActivity { model.dismissUpdate(model.uiState.value.update!!) }
        waitFor("the card is gone") { model.uiState.value.update == null }
        val answered = model.updateCheck.value.answeredAt
        online = false
        app.activityRule.scenario.onActivity { model.checkNow() }
        waitFor("no answer this time") { model.updateCheck.value.failed && !model.updateCheck.value.running }
        assertEquals("the last answer still counts", answered, model.updateCheck.value.answeredAt)
        waitFor("the card again") { model.uiState.value.update?.appUpdate?.tag == "v9.9.9" }
    }

    @Test fun aCurrentExtractorOffersNothing() {
        val model = show(updates())
        fail(FailureReason.EXTRACTOR_BROKEN, "Could not get audio streams")
        waitFor("the answer from GitHub") { checks.get() == 1 }
        app.waitForIdle()
        assertNull(model.uiState.value.advice)
    }

    @Test fun anAttemptWithoutAnAnswerIsNoAnswer() {
        online = false
        runBlocking { updates().refreshIfDue() }
        assertNull("not \"nothing newer\", also after a restart", updates().status.value)
        online = true
        runBlocking { updates().refreshIfDue(now = System.currentTimeMillis() + hour) }
        assertNotNull(updates().status.value)
    }

    private companion object {
        const val SETTINGS = "old-extractor-test-settings"
        const val UPDATES = "old-extractor-test-updates"
        const val APK = """{"name":"MediaKeep-9.9.9.apk","browser_download_url":"https://github.com/a.apk","size":10}"""
    }
}
