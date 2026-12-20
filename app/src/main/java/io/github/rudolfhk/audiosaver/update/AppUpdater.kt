package io.github.rudolfhk.audiosaver.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import io.github.rudolfhk.audiosaver.core.update.ApkDownloader
import io.github.rudolfhk.audiosaver.core.update.Release
import io.github.rudolfhk.audiosaver.core.update.UpdateDownloadException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

/** Where "Download and install" is. */
sealed interface InstallState {
    data object Idle : InstallState
    data class Downloading(val doneBytes: Long, val totalBytes: Long?) : InstallState
    data object Checking : InstallState

    /** Downloaded and checked; Android first needs the user's OK for "install unknown apps". */
    data object NeedsPermission : InstallState

    /** Handed to Android, which shows its own "Update this app?" dialog. */
    data object WaitingForAndroid : InstallState

    /** [differentKey]: this copy can never update itself (a test build), only a reinstall helps. */
    data class Failed(val message: String, val differentKey: Boolean = false) : InstallState
}

/**
 * Downloads a release's APK, checks it, and hands it to Android's package installer. Android shows
 * its own confirmation and refuses anything not signed like the installed app. [ApkCheck] says so
 * beforehand in plain words. One update at a time. The state survives the activity, not the process.
 */
class AppUpdater(context: Context, http: OkHttpClient, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "updates")
    private val downloader = ApkDownloader(http)

    private val _state = MutableStateFlow<InstallState>(InstallState.Idle)
    val state: StateFlow<InstallState> = _state.asStateFlow()

    /** Android's confirmation screen, for the visible activity to open. */
    private val _confirmation = MutableStateFlow<Intent?>(null)
    val confirmation: StateFlow<Intent?> = _confirmation.asStateFlow()

    private var job: Job? = null
    private var ready: File? = null

    /** Old downloads go once their version is installed. */
    fun cleanUp(installedVersion: String) = scope.launch(Dispatchers.IO) { ApkDownloader.cleanUp(dir, installedVersion) }

    fun start(release: Release) {
        val apk = release.apk ?: return
        if (job?.isActive == true) return
        job = scope.launch {
            try {
                _state.value = InstallState.Downloading(0, apk.sizeBytes.takeIf { it > 0 })
                var shownPercent = -1
                val file = downloader.download(apk, ApkDownloader.fileFor(dir, release)) { done, total ->
                    val percent = if (total != null && total > 0) (done * 100 / total).toInt() else (done / 500_000).toInt()
                    if (percent != shownPercent) {
                        shownPercent = percent
                        _state.value = InstallState.Downloading(done, total)
                    }
                }
                _state.value = InstallState.Checking
                val problem = withContext(Dispatchers.IO) { ApkCheck.problem(app, file) }
                if (problem != null) {
                    if (problem.differentKey) file.delete()
                    _state.value = InstallState.Failed(problem.message, problem.differentKey)
                    return@launch
                }
                ready = file
                if (app.packageManager.canRequestPackageInstalls()) install(file) else _state.value = InstallState.NeedsPermission
            } catch (e: CancellationException) {
                _state.value = InstallState.Idle
                throw e
            } catch (e: UpdateDownloadException) {
                _state.value = InstallState.Failed(e.message ?: "Download failed.")
            } catch (e: Exception) {
                // Never let a surprise end the app: the card shows it instead.
                _state.value = InstallState.Failed("The update stopped: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** Back from Android's "install unknown apps" screen: go on if the user allowed it. */
    fun onPermissionScreenClosed() {
        val file = ready ?: return
        if (!app.packageManager.canRequestPackageInstalls()) return
        // Only once, however often the screen resumes.
        if (_state.compareAndSet(InstallState.NeedsPermission, InstallState.WaitingForAndroid)) scope.launch { install(file) }
    }

    fun cancel() {
        job?.cancel()
        _state.value = InstallState.Idle
    }

    fun onConfirmationOpened() {
        _confirmation.value = null
    }

    private suspend fun install(file: File) {
        _state.value = InstallState.WaitingForAndroid
        try {
            withContext(Dispatchers.IO) { commit(file) }
        } catch (e: IOException) {
            _state.value = InstallState.Failed("Android didn't take the update: ${e.message}")
        } catch (e: SecurityException) {
            _state.value = InstallState.Failed("Android didn't allow installing: ${e.message}")
        } catch (e: IllegalArgumentException) {
            _state.value = InstallState.Failed("Android didn't take the update: ${e.message}")
        }
    }

    private fun commit(file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("MediaKeep.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val status = Intent(app, UpdateInstallReceiver::class.java).setPackage(app.packageName)
            // Mutable: the installer adds the result to it. Explicit, so nobody else can receive it.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            session.commit(PendingIntent.getBroadcast(app, id, status, flags).intentSender)
        }
    }

    /** What Android said about the installation (from [UpdateInstallReceiver]). */
    internal fun onInstallerResult(intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                _state.value = InstallState.WaitingForAndroid
                _confirmation.value = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            }
            // The app is being replaced right now; nothing left to show.
            PackageInstaller.STATUS_SUCCESS -> _state.value = InstallState.Idle
            // "Cancel" in Android's dialog: the checked download stays for the next try.
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = InstallState.Idle
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                _state.value = InstallState.Failed(ApkCheck.DIFFERENT_KEY, differentKey = true)
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                _state.value = InstallState.Failed("Not enough free space to install the update.")
            else -> _state.value = InstallState.Failed("Android couldn't install the update" + (message?.let { ": $it" } ?: "."))
        }
    }
}

/** Checks a downloaded APK against the installed app before Android is asked. */
object ApkCheck {
    data class Problem(val message: String, val differentKey: Boolean = false)

    const val DIFFERENT_KEY = "This copy of Media Keep is signed with a different key (a test build), so it can't " +
        "update itself. Uninstall it once, then install the release from the release page."

    fun problem(context: Context, apk: File): Problem? {
        val pm = context.packageManager
        val archive = archiveInfo(pm, apk) ?: return Problem("The download isn't an app Android can read.")
        if (archive.packageName != context.packageName) return Problem("The download is a different app (${archive.packageName}).")
        val installed = installedInfo(pm, context.packageName)
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
            return Problem("The download isn't newer than the installed version.")
        }
        return if (signedLikeInstalled(context, archive)) null else Problem(DIFFERENT_KEY, differentKey = true)
    }

    /** Every signer of the APK is one of the installed app's. */
    internal fun signedLikeInstalled(context: Context, archive: PackageInfo): Boolean {
        // Before Android 13, an APK file read from disk often has no signingInfo, only the older field.
        @Suppress("DEPRECATION")
        val signers = archive.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() } ?: archive.signatures.orEmpty()
        return signers.isNotEmpty() &&
            signers.all { context.packageManager.hasSigningCertificate(context.packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) }
    }

    @Suppress("DEPRECATION")
    private const val SIGNER_FLAGS = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES

    internal fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(SIGNER_FLAGS.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apk.path, SIGNER_FLAGS)
        }

    private fun installedInfo(pm: PackageManager, name: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(name, 0)
        }
}
