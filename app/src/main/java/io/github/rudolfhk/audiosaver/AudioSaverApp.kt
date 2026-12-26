package io.github.rudolfhk.audiosaver

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.rudolfhk.audiosaver.core.download.HttpAudioDownloader
import io.github.rudolfhk.audiosaver.core.engine.ExtractionEngine
import io.github.rudolfhk.audiosaver.core.history.HistoryLog
import io.github.rudolfhk.audiosaver.core.pipeline.AudioDownloadPipeline
import io.github.rudolfhk.audiosaver.core.pipeline.BatchDownloader
import io.github.rudolfhk.audiosaver.core.pipeline.Toolkit
import io.github.rudolfhk.audiosaver.core.update.BuildInfo
import io.github.rudolfhk.audiosaver.download.DownloadController
import io.github.rudolfhk.audiosaver.download.TagReviewQueue
import io.github.rudolfhk.audiosaver.media.BitmapCoverCropper
import io.github.rudolfhk.audiosaver.media.MediaCodecPcmDecoder
import io.github.rudolfhk.audiosaver.settings.AdvancedSettings
import io.github.rudolfhk.audiosaver.settings.ThemeSetting
import io.github.rudolfhk.audiosaver.ui.FormatChoice
import io.github.rudolfhk.audiosaver.ui.FormatPreferences
import io.github.rudolfhk.audiosaver.update.AppUpdater
import io.github.rudolfhk.audiosaver.update.AutoUpdates
import io.github.rudolfhk.audiosaver.update.UpdateJob
import io.github.rudolfhk.audiosaver.update.UpdateManager
import io.github.rudolfhk.audiosaver.download.MediaStoreAudioSink
import io.github.rudolfhk.audiosaver.engine.newpipe.NewPipeExtractionEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AudioSaverApp : Application() {

    /** Manual dependency wiring - the app is small enough not to need a DI framework. */
    private val controllerLazy = lazy {
        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        // The one line to change when swapping the YouTube extraction library.
        val engine: ExtractionEngine = NewPipeExtractionEngine(http)

        val reviews = TagReviewQueue()
        val pipeline = AudioDownloadPipeline(
            engine = engine,
            downloader = HttpAudioDownloader(http),
            sink = MediaStoreAudioSink(this),
            workDir = File(cacheDir, "downloads"),
            toolkit = Toolkit(decoder = MediaCodecPcmDecoder(), cropper = BitmapCoverCropper(), reviewer = reviews),
        )
        // App-private and excluded from backup (allowBackup=false): the history never leaves the phone.
        val history = HistoryLog(File(filesDir, "history.jsonl")).also { log -> appScope.launch { log.load() } }
        DownloadController(engine, pipeline, BatchDownloader(pipeline), history, reviews, appScope)
    }
    val controller: DownloadController by controllerLazy

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings: AdvancedSettings by lazy { AdvancedSettings(this) }

    /** Light, dark or like the system. */
    val theme: ThemeSetting by lazy { ThemeSetting(this) }

    /** Audio, video or both: one remembered choice for the app and the share sheet. */
    val formats: FormatChoice by lazy { FormatChoice(FormatPreferences(this)) }

    private val installedVersion: String by lazy {
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "0"
    }

    val updates: UpdateManager by lazy {
        val build = BuildInfo(
            appVersion = installedVersion,
            extractorVersion = NewPipeExtractionEngine.EXTRACTOR_VERSION,
            extractorDate = LocalDate.parse(NewPipeExtractionEngine.EXTRACTOR_DATE),
        )
        UpdateManager(this, OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(), build, appScope)
    }

    /** "Download and install". No overall time limit: the APK is large on a slow line. */
    private val updaterLazy = lazy {
        val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        AppUpdater(this, http, appScope).also { it.cleanUp(installedVersion) }
    }
    val updater: AppUpdater by updaterLazy

    /** "Install updates automatically", run by [UpdateJob]. */
    val autoUpdates: AutoUpdates by lazy { AutoUpdates(this, settings, updates, { updater }, ::isBusy, installedVersion, appScope) }

    /** Screens of this app that are visible right now (the share sheet counts too). */
    private val startedActivities = AtomicInteger()

    /** Installing an update now would end what the user is doing. */
    private fun isBusy(): Boolean = startedActivities.get() > 0 ||
        (controllerLazy.isInitialized() && controller.isBusy) ||
        (updaterLazy.isInitialized() && updater.inUse)

    override fun onCreate() {
        super.onCreate()
        theme.onAppStart()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities.incrementAndGet()
            }

            override fun onActivityStopped(activity: Activity) {
                val open = startedActivities.decrementAndGet()
                // Not when a screen is only built anew (rotation, another theme).
                if (open == 0 && !activity.isChangingConfigurations) autoUpdates.onAppClosed()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // The background job follows the setting. Every start of the app checks it is there, which
        // also brings it back after an update or after "Force stop".
        appScope.launch {
            var wasOn: Boolean? = null
            settings.settings.map { it.installsAutomatically }.distinctUntilChanged().collect { on ->
                UpdateJob.sync(this@AudioSaverApp, on)
                if (wasOn == true && !on) autoUpdates.forget()
                wasOn = on
            }
        }
    }
}

val android.content.Context.audioSaverApp: AudioSaverApp get() = applicationContext as AudioSaverApp
