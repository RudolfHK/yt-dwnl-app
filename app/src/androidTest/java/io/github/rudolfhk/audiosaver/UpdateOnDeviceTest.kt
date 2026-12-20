package io.github.rudolfhk.audiosaver

import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.update.ApkCheck
import io.github.rudolfhk.audiosaver.update.AppUpdater
import io.github.rudolfhk.audiosaver.update.InstallState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The checks before Android's installer is asked, and how its answers show up in the update card. */
@RunWith(AndroidJUnit4::class)
class UpdateOnDeviceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dir = File(context.cacheDir, "update-test").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun clean() {
        dir.deleteRecursively()
        scope.cancel()
    }

    private fun copyOf(path: String, name: String) = File(dir, name).also { File(path).copyTo(it, overwrite = true) }

    @Test fun aBrokenDownloadIsNotAnApp() {
        val junk = File(dir, "junk.apk").apply { writeText("not an apk") }
        val problem = ApkCheck.problem(context, junk)
        assertNotNull(problem)
        assertTrue(problem!!.message, problem.message.contains("isn't an app"))
    }

    @Test fun theInstalledVersionItselfIsNotAnUpdate() {
        val self = copyOf(context.applicationInfo.sourceDir, "self.apk")
        val problem = ApkCheck.problem(context, self)
        assertTrue(problem?.message, problem!!.message.contains("isn't newer"))
        assertTrue("not a key problem", !problem.differentKey)
    }

    @Test fun anotherAppIsRefused() {
        val other = copyOf(instrumentation.context.packageCodePath, "other.apk")
        val problem = ApkCheck.problem(context, other)
        assertTrue(problem?.message, problem!!.message.contains("different app"))
    }

    @Test fun theSignerCheckRecognisesTheInstalledKey() {
        val self = copyOf(context.applicationInfo.sourceDir, "self.apk")
        val archive = ApkCheck.archiveInfo(context.packageManager, self)
        assertNotNull("Android reads the copy", archive)
        @Suppress("DEPRECATION")
        val found = "signingInfo=${archive!!.signingInfo?.apkContentsSigners?.size}, signatures=${archive.signatures?.size}"
        assertTrue(found, ApkCheck.signedLikeInstalled(context, archive))
    }

    @Test fun androidsAnswersBecomeCardStates() {
        val updater = AppUpdater(context, OkHttpClient(), scope)
        fun answer(status: Int, extra: Intent.() -> Unit = {}) =
            updater.onInstallerResult(Intent().putExtra(PackageInstaller.EXTRA_STATUS, status).apply(extra))

        val confirm = Intent("android.content.pm.action.CONFIRM_INSTALL")
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION) { putExtra(Intent.EXTRA_INTENT, confirm) }
        assertEquals(InstallState.WaitingForAndroid, updater.state.value)
        assertEquals(confirm.action, updater.confirmation.value?.action)
        updater.onConfirmationOpened()
        assertNull(updater.confirmation.value)

        answer(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertEquals("Cancel in Android's dialog", InstallState.Idle, updater.state.value)

        answer(PackageInstaller.STATUS_FAILURE_CONFLICT)
        val conflict = updater.state.value as InstallState.Failed
        assertTrue("a test build can't update itself", conflict.differentKey)

        answer(PackageInstaller.STATUS_FAILURE) { putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "Disk on fire") }
        val other = updater.state.value as InstallState.Failed
        assertTrue(other.message, other.message.endsWith("Disk on fire"))
    }
}
