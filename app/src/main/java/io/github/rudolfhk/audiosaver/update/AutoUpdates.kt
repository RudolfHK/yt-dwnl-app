package io.github.rudolfhk.audiosaver.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import io.github.rudolfhk.audiosaver.core.update.BackgroundUpdate
import io.github.rudolfhk.audiosaver.core.update.Release
import io.github.rudolfhk.audiosaver.core.update.UpdateDownloadException
import io.github.rudolfhk.audiosaver.core.update.Versions
import io.github.rudolfhk.audiosaver.settings.AdvancedSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Install updates automatically", the background side. [UpdateJob] starts a run a few times a day
 * on Wi-Fi. A run checks for a release when a check is due and hands a new one to Android: on
 * Android 12 and newer without its dialog, otherwise the dialog opens from a notification. Never
 * while a download runs or a Media Keep screen is open ([busy]). The decisions: [BackgroundUpdate].
 */
class AutoUpdates internal constructor(
    context: Context,
    private val settings: AdvancedSettings,
    private val updates: UpdateManager,
    private val updater: () -> AppUpdater,
    private val busy: () -> Boolean,
    private val installedVersion: String,
    private val scope: CoroutineScope,
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("auto_updates", Context.MODE_PRIVATE)
    private val notifications by lazy { UpdateNotifications(app) }

    /** One run for [UpdateJobService], then [done] (true: again soon). Not called when cancelled. */
    fun start(done: (again: Boolean) -> Unit): Job = scope.launch {
        val again = try {
            run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Whatever it was, the next run starts over.
            false
        }
        done(again)
    }

    internal suspend fun run(): Boolean {
        val enabled = settings.current.installsAutomatically
        if (enabled) updates.refreshIfDue()
        val facts = BackgroundUpdate.Facts(
            enabled = enabled,
            release = updates.status.value?.appUpdate,
            handled = prefs.getString(K_HANDLED, null),
            busy = busy(),
            silent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        )
        return when (val step = BackgroundUpdate.next(facts)) {
            BackgroundUpdate.Step.Stop -> {
                UpdateJob.sync(app, false)
                false
            }
            BackgroundUpdate.Step.Idle -> false
            BackgroundUpdate.Step.Later -> true
            is BackgroundUpdate.Step.Install -> install(step.release, step.silent)
        }
    }

    private suspend fun install(release: Release, silent: Boolean): Boolean {
        val file = try {
            when (val prepared = updater().prepare(release)) {
                is Prepared.Ready -> prepared.file
                // Not for this phone (a test build, say). The update card still explains it.
                is Prepared.Unusable -> {
                    handled(release)
                    return false
                }
            }
        } catch (e: UpdateDownloadException) {
            // Offline or GitHub unhappy: the next run tries again.
            return false
        }
        // The download took a while. Installing now could end what the user just started.
        if (busy()) return true
        // Written right away: a silent update ends this process a few seconds later.
        prefs.edit(commit = true) {
            putString(K_INSTALLING, release.tag)
            putLong(K_INSTALLING_AT, System.currentTimeMillis())
        }
        try {
            updater().installAutomatically(file, release, silent)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The package installer refused the session. The next run tries again.
            forgetInstalling()
            return false
        }
        handled(release)
        return false
    }

    /** What Android answered for an automatic installation (from [UpdateInstallReceiver]). */
    internal fun onInstallerResult(intent: Intent) {
        val tag = intent.getStringExtra(AppUpdater.EXTRA_AUTOMATIC) ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            // Being replaced right now. The new version says so: onAppReplaced.
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // The user confirms it, so it isn't "installed automatically" afterwards.
                forgetInstalling()
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                notifications.ready(tag.removePrefix("v"), confirm)
            }
            // Refused or failed. The update card still offers it by hand.
            else -> forgetInstalling()
        }
    }

    /** The new version runs (MY_PACKAGE_REPLACED). When it came by itself, say so once. */
    fun onAppReplaced(now: Long = System.currentTimeMillis()) {
        notifications.cancelReady()
        val tag = prefs.getString(K_INSTALLING, null)
        val age = now - prefs.getLong(K_INSTALLING_AT, 0)
        forgetInstalling()
        if (tag != null && age in 0..MARKER_MS && !Versions.isNewer(tag, installedVersion)) notifications.updated(installedVersion)
    }

    /** The setting went off. Turned on again, every release counts again. */
    fun forget() = prefs.edit { clear() }

    private fun handled(release: Release) = prefs.edit(commit = true) { putString(K_HANDLED, release.tag) }

    private fun forgetInstalling() = prefs.edit {
        remove(K_INSTALLING)
        remove(K_INSTALLING_AT)
    }

    private companion object {
        const val K_HANDLED = "handled"
        const val K_INSTALLING = "installing"
        const val K_INSTALLING_AT = "installing_at"

        /** An installation that didn't finish within an hour wasn't this update. */
        const val MARKER_MS = 60L * 60 * 1000
    }
}
