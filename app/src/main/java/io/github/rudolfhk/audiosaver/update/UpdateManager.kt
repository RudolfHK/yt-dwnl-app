package io.github.rudolfhk.audiosaver.update

import android.content.Context
import androidx.core.content.edit
import io.github.rudolfhk.audiosaver.core.update.ApkAsset
import io.github.rudolfhk.audiosaver.core.update.BuildInfo
import io.github.rudolfhk.audiosaver.core.update.Release
import io.github.rudolfhk.audiosaver.core.update.UpdateChecker
import io.github.rudolfhk.audiosaver.core.update.UpdateStatus
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.OkHttpClient

/**
 * Runs the update check at most once a day (when enabled), or sooner after a download that a newer
 * extractor may fix. Remembers the last answer, so the card and the advice next to an error survive
 * restarts and work offline. Dismissing the card hides it until a different release shows up.
 */
class UpdateManager(
    context: Context,
    http: OkHttpClient,
    val build: BuildInfo,
    private val scope: CoroutineScope,
    /** Only changed by tests. */
    fileName: String = "updates",
) {
    private val prefs = context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
    private val checker = UpdateChecker(http, build)

    private val _status = MutableStateFlow(load())

    /** The last answer (possibly from an earlier day). Null: GitHub never answered, which doesn't mean "nothing newer". */
    val status: StateFlow<UpdateStatus?> = _status.asStateFlow()

    private val _dismissedKey = MutableStateFlow(prefs.getString(K_DISMISSED, null))
    val dismissedKey: StateFlow<String?> = _dismissedKey.asStateFlow()

    private val checking = Mutex()

    /** The last check this process made, whether GitHub answered or not. */
    @Volatile private var lastAttempt = 0L

    private fun isDue(now: Long, afterFailure: Boolean): Boolean =
        if (afterFailure) {
            UpdateChecker.isDue(maxOf(prefs.getLong(K_LAST, 0), lastAttempt), now, UpdateChecker.AFTER_FAILURE_MS)
        } else {
            UpdateChecker.isDue(prefs.getLong(K_LAST, 0), now)
        }

    /**
     * [afterFailure]: a download just failed in a way a newer extractor may fix. Then an answer
     * from this morning is too old, but one from the last hour will do.
     */
    fun checkIfDue(enabled: Boolean, afterFailure: Boolean = false, now: Long = System.currentTimeMillis()) {
        if (!enabled || checking.isLocked || !isDue(now, afterFailure)) return
        scope.launch { refreshIfDue(afterFailure, now) }
    }

    /** The same check, returning once it is done (for the background job). One at a time. */
    suspend fun refreshIfDue(afterFailure: Boolean = false, now: Long = System.currentTimeMillis()) {
        if (!checking.tryLock()) return
        try {
            if (!isDue(now, afterFailure)) return
            lastAttempt = now
            val result = checker.check()
            save(result, now)
            _status.value = result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline or GitHub unhappy: keep the last answer and try again in an hour or so.
            prefs.edit { putLong(K_LAST, now - UpdateChecker.INTERVAL_MS + RETRY_MS) }
        } finally {
            checking.unlock()
        }
    }

    fun dismiss(status: UpdateStatus) {
        val key = keyOf(status)
        _dismissedKey.value = key
        prefs.edit { putString(K_DISMISSED, key) }
    }

    /** Shows the card again: the user wants the update after all, and the card has its progress. */
    fun showAgain() {
        _dismissedKey.value = null
        prefs.edit { remove(K_DISMISSED) }
    }

    /** When the user turns the check off, forget what it found. */
    fun clear() {
        _status.value = null
        prefs.edit { clear() }
    }

    private fun save(status: UpdateStatus, now: Long) {
        prefs.edit {
            putLong(K_LAST, now)
            putBoolean(K_ANSWERED, true)
            put("app", status.appUpdate)
            put("extractor", status.newerExtractor)
        }
    }

    private fun android.content.SharedPreferences.Editor.put(prefix: String, release: Release?) {
        listOf("tag", "name", "url", "published", "apk.name", "apk.url", "apk.size", "apk.sha256", "apk.checksum").forEach { remove("$prefix.$it") }
        if (release == null) return
        putString("$prefix.tag", release.tag)
        putString("$prefix.name", release.name)
        putString("$prefix.url", release.url)
        putLong("$prefix.published", release.publishedAt.toEpochMilli())
        release.apk?.let { apk ->
            putString("$prefix.apk.name", apk.name)
            putString("$prefix.apk.url", apk.url)
            putLong("$prefix.apk.size", apk.sizeBytes)
            putString("$prefix.apk.sha256", apk.sha256)
            putString("$prefix.apk.checksum", apk.checksumUrl)
        }
    }

    private fun read(prefix: String): Release? {
        val tag = prefs.getString("$prefix.tag", null) ?: return null
        val apk = prefs.getString("$prefix.apk.url", null)?.let { url ->
            ApkAsset(
                prefs.getString("$prefix.apk.name", null) ?: url.substringAfterLast('/'),
                url,
                prefs.getLong("$prefix.apk.size", 0),
                prefs.getString("$prefix.apk.sha256", null),
                prefs.getString("$prefix.apk.checksum", null),
            )
        }
        return Release(
            tag,
            prefs.getString("$prefix.name", tag) ?: tag,
            prefs.getString("$prefix.url", "") ?: "",
            Instant.ofEpochMilli(prefs.getLong("$prefix.published", 0)),
            apk,
        )
    }

    private fun load(): UpdateStatus? {
        if (!prefs.getBoolean(K_ANSWERED, false)) return null
        // A stored app release that this build already is (the user updated) isn't news any more.
        val app = read("app")?.takeIf { io.github.rudolfhk.audiosaver.core.update.Versions.isNewer(it.tag, build.appVersion) }
        return UpdateStatus(app, read("extractor"))
    }

    companion object {
        /** The last attempt, moved back when it failed. */
        private const val K_LAST = "last_check"
        private const val K_ANSWERED = "answered"
        private const val K_DISMISSED = "dismissed"
        private const val RETRY_MS = 60L * 60 * 1000

        fun keyOf(status: UpdateStatus) = "${status.appUpdate?.tag}|${status.newerExtractor?.tag}"
    }
}
