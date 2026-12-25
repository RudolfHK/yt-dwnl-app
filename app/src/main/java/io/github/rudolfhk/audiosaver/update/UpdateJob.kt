package io.github.rudolfhk.audiosaver.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.rudolfhk.audiosaver.audioSaverApp
import kotlinx.coroutines.Job

/**
 * The background job behind "Install updates automatically": every 6 hours or so, only on Wi-Fi
 * (unmetered), with enough battery and storage. It survives reboots. The check itself still runs
 * once a day at most, so most runs only read what the last check found.
 */
object UpdateJob {
    const val ID = 1
    private const val PERIOD_MS = 6L * 60 * 60 * 1000

    /** While the user is busy: again after 15 minutes, then 30, 45 and so on. */
    private const val RETRY_MS = 15L * 60 * 1000

    /**
     * On: the job exists (an existing one is kept, so its timing doesn't start over). Off: it's gone.
     * Returns whether that worked. Android refusing the job must never end the app.
     */
    fun sync(context: Context, on: Boolean, id: Int = ID): Boolean {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return false
        return try {
            if (!on) {
                scheduler.cancel(id)
                true
            } else {
                val pending = scheduler.getPendingJob(id)
                (pending != null && pending.intervalMillis == PERIOD_MS) ||
                    scheduler.schedule(info(context, id)) == JobScheduler.RESULT_SUCCESS
            }
        } catch (e: RuntimeException) {
            // A missing permission (Android 14 wants ACCESS_NETWORK_STATE for the Wi-Fi condition)
            // or a broken manifest. The device tests catch that. Users mustn't get a crash for it.
            false
        }
    }

    internal fun info(context: Context, id: Int = ID): JobInfo =
        JobInfo.Builder(id, ComponentName(context, UpdateJobService::class.java))
            .setPeriodic(PERIOD_MS)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .setBackoffCriteria(RETRY_MS, JobInfo.BACKOFF_POLICY_LINEAR)
            .setPersisted(true)
            .build()
}

/** Android starts this for [UpdateJob]. The work runs in [AutoUpdates]. */
class UpdateJobService : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = audioSaverApp.autoUpdates.start { again -> jobFinished(params, again) }
        return true
    }

    /** Android ends it early (Wi-Fi gone, say): stop, and run again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
