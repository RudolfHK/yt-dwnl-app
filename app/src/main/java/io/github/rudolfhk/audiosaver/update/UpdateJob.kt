package io.github.rudolfhk.audiosaver.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.rudolfhk.audiosaver.audioSaverApp
import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/**
 * The background job behind "Install updates automatically": once in every 6 hours, so 6 to 12 hours
 * after the last run, only on Wi-Fi (unmetered), with enough battery and storage. It survives
 * reboots. The first run usually falls into the time the app is open. So when the app knows of a
 * new version, closing it starts an extra run ([soon]).
 */
object UpdateJob {
    const val ID = 1
    const val SOON_ID = 2
    private const val PERIOD_MS = 6L * 60 * 60 * 1000

    /** Long enough to fetch a link from another app and come back without being interrupted. */
    private const val SOON_MS = 5L * 60 * 1000

    /** While the user is busy: again after 15 minutes, then 30, 45 and so on. */
    private const val RETRY_MS = 15L * 60 * 1000

    /**
     * On: the job exists (an existing one is kept, so its timing doesn't start over). Off: it's gone.
     * Returns whether that worked.
     */
    fun sync(context: Context, on: Boolean, id: Int = ID, soonId: Int = SOON_ID): Boolean = ask(context) { scheduler ->
        if (!on) {
            scheduler.cancel(id)
            scheduler.cancel(soonId)
            true
        } else {
            val pending = scheduler.getPendingJob(id)
            (pending != null && pending.intervalMillis == PERIOD_MS) || scheduler.schedule(info(context, id)) == JobScheduler.RESULT_SUCCESS
        }
    }

    /** One extra run in a few minutes, on the same conditions. Called again, the time starts over. */
    fun soon(context: Context, id: Int = SOON_ID): Boolean =
        ask(context) { it.schedule(soonInfo(context, id)) == JobScheduler.RESULT_SUCCESS }

    /** Android refusing a job must never end the app. */
    private fun ask(context: Context, action: (JobScheduler) -> Boolean): Boolean = try {
        context.getSystemService(JobScheduler::class.java)?.let(action) ?: false
    } catch (e: RuntimeException) {
        // A missing permission (Android 14 wants ACCESS_NETWORK_STATE for the Wi-Fi condition) or a
        // broken manifest. The device tests catch that.
        false
    }

    internal fun info(context: Context, id: Int = ID): JobInfo = conditions(context, id).setPeriodic(PERIOD_MS).build()

    internal fun soonInfo(context: Context, id: Int = SOON_ID): JobInfo = conditions(context, id).setMinimumLatency(SOON_MS).build()

    private fun conditions(context: Context, id: Int) = JobInfo.Builder(id, ComponentName(context, UpdateJobService::class.java))
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .setBackoffCriteria(RETRY_MS, JobInfo.BACKOFF_POLICY_LINEAR)
        .setPersisted(true)
}

/** Android starts this for both jobs of [UpdateJob]. The work runs in [AutoUpdates]. */
class UpdateJobService : JobService() {
    private val work = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        work[params.jobId] = audioSaverApp.autoUpdates.start { again -> jobFinished(params, again) }
        return true
    }

    /** Android ends it early (Wi-Fi gone, say): stop, and run again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        work.remove(params.jobId)?.cancel()
        return true
    }
}
