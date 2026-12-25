package io.github.rudolfhk.audiosaver

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import io.github.rudolfhk.audiosaver.core.collection.CollectionListing
import io.github.rudolfhk.audiosaver.core.engine.CollectionItem
import io.github.rudolfhk.audiosaver.core.engine.CollectionPage
import io.github.rudolfhk.audiosaver.core.engine.FailureReason
import io.github.rudolfhk.audiosaver.core.engine.PageToken
import io.github.rudolfhk.audiosaver.core.history.FileOutcome
import io.github.rudolfhk.audiosaver.core.history.HistoryEntry
import io.github.rudolfhk.audiosaver.core.history.SavedFile
import io.github.rudolfhk.audiosaver.core.link.LinkParseResult
import io.github.rudolfhk.audiosaver.core.link.VideoId
import io.github.rudolfhk.audiosaver.core.link.YouTubeLinkParser
import io.github.rudolfhk.audiosaver.core.pipeline.DownloadState
import io.github.rudolfhk.audiosaver.core.pipeline.SavedAudio
import io.github.rudolfhk.audiosaver.core.video.VideoQuality
import io.github.rudolfhk.audiosaver.settings.Settings
import io.github.rudolfhk.audiosaver.ui.AppIcon
import io.github.rudolfhk.audiosaver.ui.AudioSaverTheme
import io.github.rudolfhk.audiosaver.ui.CollectionUi
import io.github.rudolfhk.audiosaver.ui.HistoryActions
import io.github.rudolfhk.audiosaver.ui.HistoryScreen
import io.github.rudolfhk.audiosaver.ui.MainScreen
import io.github.rudolfhk.audiosaver.ui.MainUiState
import io.github.rudolfhk.audiosaver.ui.NoActions
import io.github.rudolfhk.audiosaver.ui.QueuedItem
import io.github.rudolfhk.audiosaver.ui.SettingsScreen
import io.github.rudolfhk.audiosaver.ui.Target
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * The icon and the screenshots in the README, drawn from the app's real screens with sample data (invented songs
 * and Blender's freely licensed "Big Buck Bunny"). The clock is fixed, so unchanged screens give
 * unchanged images. After a change to a screen:
 *
 *   ./gradlew :app:testDebugUnitTest -Pscreenshots
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w400dp-h860dp-notnight-xhdpi")
class ReadmeScreenshots {

    /** The test activity isn't in the app's manifest, only here. */
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            Locale.setDefault(Locale.US)
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            SystemClock.setCurrentTimeMillis(NOW)
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule<ComponentActivity>()

    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false // progress bars never come to rest
        compose.setContent { AudioSaverTheme(dark = dark) { content() } }
        compose.mainClock.advanceTimeBy(1_000)
        // Rounded like a phone, with a thin border: light screens would melt into GitHub's white page.
        save(name, rounded(compose.onRoot().captureToImage().asAndroidBitmap(), radius = 56f, border = 3f))
    }

    private fun rounded(image: Bitmap, radius: Float, border: Float = 0f): Bitmap {
        val result = createBitmap(image.width, image.height)
        val edge = RectF(border / 2, border / 2, image.width - border / 2, image.height - border / 2)
        val content = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = border; color = 0xFF9A948F.toInt() }
        Canvas(result).apply {
            drawRoundRect(edge, radius, radius, content)
            if (border > 0) drawRoundRect(edge, radius, radius, line)
        }
        return result
    }

    private fun save(name: String, image: Bitmap) {
        val file = File(System.getProperty("screenshots.dir"), "$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun icon() {
        compose.setContent { AppIcon(Modifier.size(128.dp).testTag("icon")) }
        val image = compose.onNodeWithTag("icon").captureToImage().asAndroidBitmap()
        save("icon", rounded(image, radius = image.width * 0.28f)) // the corners AppIcon has
    }

    @Test fun download() {
        val link = "https://youtu.be/aqz-KE-bpKQ"
        val id = VideoId.of("aqz-KE-bpKQ")
        shot("download") {
            MainScreen(
                state(link).copy(
                    saveVideo = true,
                    videoQuality = VideoQuality.BEST,
                    download = DownloadState.Downloading(
                        id, "Big Buck Bunny", 48_200_000, 121_600_000, withVideo = true, uploader = "Blender",
                        bytesPerSecond = 6_400_000, secondsLeft = 12,
                    ),
                    waiting = listOf(
                        QueuedItem(VideoId.of("aaaaaaaaaaa"), "Kite Weather", audio = true, video = null),
                        QueuedItem(VideoId.of("bbbbbbbbbbb"), "Slow Tide (Live)", audio = true, video = VideoQuality.P720),
                    ),
                ),
                NoActions,
            )
        }
    }

    @Test fun playlist() {
        val link = "https://www.youtube.com/playlist?list=PLsampleroadtrip2026"
        val ref = (YouTubeLinkParser.parse(link) as LinkParseResult.Collection).ref
        val songs = listOf(
            "Northbound at Nine" to "The Paper Lanterns", "Kite Weather" to "Mira Holt", "Copper Evening" to "Lowtide Club",
            "Slow Tide" to "The Paper Lanterns", "Second Window" to "Juno Park", "Glasshouse" to "Mira Holt",
            "Lamplighter" to "Lowtide Club", "Quiet Engines" to "Juno Park", "Far Side of the Lake" to "Ella Brandt",
            "Weekday Sun" to "The Paper Lanterns",
        )
        val items = songs.mapIndexed { i, (title, artist) -> CollectionItem(VideoId.of("song%07d".format(i)), title, artist, 168L + i * 13 % 90) }
        val saved = setOf(items[1].videoId, items[3].videoId)
        val listing = CollectionListing.of(CollectionPage(ref, "Road trip 2026", "Sample", items, 24, PageToken(Unit)), savedBefore = saved)
        val history = saved.associate { id -> id.value to entry(id.value, "", "", daysAgo = 3, "opus", "audio/ogg") }
        shot("playlist") {
            MainScreen(state(link).copy(collection = CollectionUi.Loaded(listing), savedByVideo = history), NoActions)
        }
    }

    @Test fun history() {
        val entries = listOf(
            entry("aqz-KE-bpKQ", "Big Buck Bunny", "Blender", daysAgo = 0, "mp4", "video/mp4", 121_600_000, "1080p"),
            entry("song0000001", "Kite Weather", "Mira Holt", daysAgo = 0, "opus", "audio/ogg", collection = "Road trip 2026"),
            entry("song0000003", "Slow Tide", "The Paper Lanterns", daysAgo = 1, "mp3", "audio/mpeg", 5_100_000),
            HistoryEntry(
                at(2), "song0000009", "Weekday Sun", "The Paper Lanterns",
                audio = FileOutcome.failed(FailureReason.NETWORK, "UnknownHostException: Unable to resolve host"),
            ),
            entry("song0000005", "Glasshouse", "Mira Holt", daysAgo = 4, "opus", "audio/ogg"),
        )
        shot("history", dark = true) {
            HistoryScreen(entries, object : HistoryActions {
                override fun onClose() = Unit
                override fun onPlay(saved: SavedAudio) = Unit
                override fun onOpenFolder(saved: SavedAudio) = Unit
                override fun onRetry(entry: HistoryEntry) = Unit
                override fun onClear() = Unit
            })
        }
    }

    @Test fun settings() {
        shot("settings", dark = true) {
            SettingsScreen(Settings(replayGain = true), "1.0.0", onChange = {}, onReset = {}, onClose = {})
        }
    }

    private fun state(link: String): MainUiState {
        val parsed = YouTubeLinkParser.parse(link)
        val target = when (parsed) {
            is LinkParseResult.Valid -> Target.Single(parsed.videoId)
            is LinkParseResult.Collection -> Target.Collection(parsed.ref)
            is LinkParseResult.Invalid -> Target.None
        }
        return MainUiState(link, parsed, target, justThisSong = false, download = DownloadState.Idle, collection = CollectionUi.Hidden, batch = null)
    }

    /** [daysAgo] days and a few minutes before [NOW]. */
    private fun at(daysAgo: Int) = NOW - daysAgo * 86_400_000L - 7 * 60_000L

    private fun entry(
        id: String, title: String, artist: String, daysAgo: Int, extension: String, mime: String,
        size: Long = 4_300_000, quality: String? = null, collection: String? = null,
    ): HistoryEntry {
        val video = mime.startsWith("video/")
        val file = SavedFile("$artist - $title.$extension", if (video) "Movies/MediaKeep" else "Music/MediaKeep", "content://sample/$id", mime, size, quality)
        return HistoryEntry(
            at(daysAgo), id, title, artist, collection,
            audio = FileOutcome(saved = file).takeUnless { video },
            video = FileOutcome(saved = file).takeIf { video },
            videoQuality = quality?.let { "BEST" },
        )
    }

    private companion object {
        /** 20 December 2026, 5:20 PM in Berlin. */
        const val NOW = 1_797_783_600_000L
    }
}
