package io.github.rudolfhk.audiosaver

import android.Manifest
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rudolfhk.audiosaver.update.AppUpdater
import io.github.rudolfhk.audiosaver.update.InstallState
import io.github.rudolfhk.audiosaver.update.UpdateInstallReceiver
import io.github.rudolfhk.audiosaver.update.UpdateJob
import io.github.rudolfhk.audiosaver.update.UpdateNotifications
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** "Install updates automatically": the job, the installer session, and where Android's answers go. */
@RunWith(AndroidJUnit4::class)
class AutoUpdateOnDeviceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    /** Not the app's own job, which follows the user's setting. */
    private val testJob = 4711

    @After fun clean() {
        scheduler.cancel(testJob)
        notifications.cancel(UpdateNotifications.READY_ID)
        notifications.cancel(UpdateNotifications.UPDATED_ID)
    }

    @Test fun theJobFollowsTheSetting() {
        // Android 14 and newer refuse a job with a network condition without ACCESS_NETWORK_STATE.
        assertTrue("Android accepts the job", UpdateJob.sync(context, true, testJob))
        assertNotNull("scheduled when on", scheduler.getPendingJob(testJob))
        assertTrue(UpdateJob.sync(context, true, testJob))
        assertNotNull("a second start of the app keeps it", scheduler.getPendingJob(testJob))
        assertTrue(UpdateJob.sync(context, false, testJob))
        assertNull("gone when off", scheduler.getPendingJob(testJob))
    }

    @Test fun theJobWaitsForWifiAndSurvivesReboots() {
        val job = UpdateJob.info(context, testJob)
        assertTrue("Wi-Fi or another unmetered network", job.requiredNetwork!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
        assertTrue(job.isPersisted)
        assertTrue(job.isRequireBatteryNotLow)
        assertTrue(job.isRequireStorageNotLow)
        assertTrue(job.isPeriodic)
        assertEquals(6 * 60 * 60 * 1000L, job.intervalMillis)
    }

    @Test fun anAutomaticSessionAsksAndroidForNoDialog() {
        assumeTrue("Android 12 and newer", Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        val installer = context.packageManager.packageInstaller
        val automatic = installer.createSession(AppUpdater.sessionParams(context, 1000, silent = true))
        val byHand = installer.createSession(AppUpdater.sessionParams(context, 1000, silent = false))
        try {
            val info = installer.getSessionInfo(automatic)!!
            assertEquals(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED, info.requireUserAction)
            assertEquals("an update of this app", context.packageName, info.appPackageName)
            assertNotEquals(
                "the update card keeps Android's dialog",
                PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED,
                installer.getSessionInfo(byHand)!!.requireUserAction,
            )
        } finally {
            installer.abandonSession(automatic)
            installer.abandonSession(byHand)
        }
    }

    @Test fun androidsQuestionBecomesANotificationNotADialogOverTheApp() {
        allowNotifications()
        UpdateInstallReceiver().onReceive(context, androidAsks("v9.9.9"))

        val updater = context.audioSaverApp.updater
        assertNull("nothing opens over the app", updater.confirmation.value)
        assertEquals("the update card isn't involved", InstallState.Idle, updater.state.value)
        assertTrue("a notification to tap instead", waitFor { shown(UpdateNotifications.READY_ID) })
    }

    @Test fun afterAnUpdateTheReadyNotificationGoes() {
        allowNotifications()
        UpdateInstallReceiver().onReceive(context, androidAsks("v9.9.9"))
        assertTrue(waitFor { shown(UpdateNotifications.READY_ID) })

        context.audioSaverApp.autoUpdates.onAppReplaced()
        assertTrue(waitFor { !shown(UpdateNotifications.READY_ID) })
        assertFalse("confirmed by the user, so no note that it came by itself", shown(UpdateNotifications.UPDATED_ID))
    }

    /** What the package installer sends when it wants the user's OK for an automatic update. */
    private fun androidAsks(tag: String) = Intent()
        .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
        .putExtra(Intent.EXTRA_INTENT, Intent("android.content.pm.action.CONFIRM_INSTALL"))
        .putExtra(AppUpdater.EXTRA_AUTOMATIC, tag)

    private fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun shown(id: Int) = notifications.activeNotifications.any { it.id == id }

    /** Android posts notifications a moment later. */
    private fun waitFor(condition: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }
}
