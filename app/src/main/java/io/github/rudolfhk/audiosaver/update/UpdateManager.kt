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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.OkHttpClient

/** What the settings say about the last check. */
data class CheckInfo(
    val running: Boolean = false,
    /** When GitHub last answered. Null: never. */
    val answeredAt: Long? = null,
    /** The last try got no answer. */
    val failed: Boolean = false,
)

/**
 * Asks GitHub for updates (when enabled): when the app is opened, but only every few hours, sooner
 * for the automatic updates and after a download that a newer extractor may fix, and at once by
 * hand. Remembers the last answer, so the card and the advice next to an error survive restarts and
 * work offline. Dismissing the card hides it until a different release shows up.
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

    private val _check = MutableStateFlow(CheckInfo(answeredAt = prefs.getLong(K_ANSWERED_AT, 0).takeIf { it > 0 }))
    val check: StateFlow<CheckInfo> = _check.asStateFlow()

    private val checking = Mutex()

    /** The last check this process made, whether GitHub answered or not. */
    @Volatile private var lastAttempt = 0L

    /** [soon]: an answer from this morning is too old, but one from the last hour will do. */
    private fun isDue(now: Long, soon: Boolean): Boolean =
        if (soon) {
            UpdateChecker.isDue(maxOf(prefs.getLong(K_LAST, 0), lastAttempt), now, UpdateChecker.SOON_MS)
        } else {
            UpdateChecker.isDue(prefs.getLong(K_LAST, 0), now)
        }

    /** For the open app. [soon]: a download just failed in a way a newer extractor may fix. */
    fun checkIfDue(enabled: Boolean, soon: Boolean = false, now: Long = System.currentTimeMillis()) {
        if (!enabled || checking.isLocked || !isDue(now, soon)) return
        scope.launch { refreshIfDue(soon, now) }
    }

    /** By hand, or when the user turns updates on: whatever the last answer was, and a dismissed card comes back. */
    fun checkNow(now: Long = System.currentTimeMillis()) {
        showAgain()
        scope.launch { refresh(now) { true } }
    }

    /** The same check, returning once it is done (for the background job). */
    suspend fun refreshIfDue(soon: Boolean = false, now: Long = System.currentTimeMillis()) = refresh(now) { isDue(now, soon) }

    /** One at a time. */
    private suspend fun refresh(now: Long, due: () -> Boolean) {
        if (!checking.tryLock()) return
        try {
            if (!due()) return
            lastAttempt = now
            _check.update { it.copy(running = true) }
            val result = checker.check()
            save(result, now)
            _status.value = result
            _check.value = CheckInfo(answeredAt = now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline or GitHub unhappy: keep the last answer and try again in an hour or so.
            prefs.edit { putLong(K_LAST, now - UpdateChecker.INTERVAL_MS + RETRY_MS) }
            _check.update { it.copy(failed = true) }
        } finally {
            _check.update { it.copy(running = false) }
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
        _check.value = CheckInfo()
        prefs.edit { clear() }
    }

    private fun save(status: UpdateStatus, now: Long) {
        prefs.edit {
            putLong(K_LAST, now)
            putLong(K_ANSWERED_AT, now)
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
        if (!prefs.contains(K_ANSWERED_AT)) return null
        // A stored app release that this build already is (the user updated) isn't news any more.
        val app = read("app")?.takeIf { io.github.rudolfhk.audiosaver.core.update.Versions.isNewer(it.tag, build.appVersion) }
        return UpdateStatus(app, read("extractor"))
    }

    companion object {
        /** The last attempt, moved back when it failed. */
        private const val K_LAST = "last_check"
        private const val K_ANSWERED_AT = "answered_at"
        private const val K_DISMISSED = "dismissed"
        private const val RETRY_MS = 60L * 60 * 1000

        fun keyOf(status: UpdateStatus) = "${status.appUpdate?.tag}|${status.newerExtractor?.tag}"
    }
}
