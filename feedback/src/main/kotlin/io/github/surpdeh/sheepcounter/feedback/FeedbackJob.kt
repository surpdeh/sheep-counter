package io.github.surpdeh.sheepcounter.feedback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import java.net.HttpURLConnection

/** Runs while Android gives the report with the job's id a network. */
class FeedbackJob : JobService() {
    private val runs = mutableMapOf<Int, Feedback.FeedbackRun>()

    override fun onStartJob(params: JobParameters): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            setNotification(params, params.jobId, notification(), JOB_END_NOTIFICATION_POLICY_REMOVE)
        }
        val network = params.network
        if (network == null) {
            jobFinished(params, true)
            return true
        }
        val feedback = (application as FeedbackOwner).feedback
        // Any other way to connect could use mobile data without the tester's leave.
        runs[params.jobId] = feedback.run(params.jobId.toLong(), { network.openConnection(it) as HttpURLConnection }) { needsAnotherRun ->
            jobFinished(params, needsAnotherRun)
        }
        return true
    }

    /** Android runs the job again later, unless the user stopped it. */
    override fun onStopJob(params: JobParameters): Boolean {
        runs.remove(params.jobId)?.stop()
        return true
    }

    private fun notification(): Notification {
        val channel = NotificationChannel(CHANNEL, getString(R.string.sending_channel), NotificationManager.IMPORTANCE_LOW).apply {
            enableVibration(false)
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.sending_notification))
            .setProgress(0, 0, true)
            .build()
    }

    private companion object {
        const val CHANNEL = "sending"
    }
}

/** Keeps one job for each waiting report. Its id is that of the report. */
internal class FeedbackJobs(private val context: Context) {
    private val scheduler = context.getSystemService(JobScheduler::class.java)

    /** Leaves the jobs of reports in [sending] alone when they use the right network, because a new one would begin the upload again. */
    fun schedule(waiting: List<Report>, sending: Set<Long>, usesMobileData: Boolean) {
        val jobs = scheduler.allPendingJobs.associateBy { it.id }
        for (report in waiting) {
            if (report.id in sending && jobs[report.id.toInt()]?.usesMobileData == usesMobileData) continue
            // Android can refuse a job of this kind, such as when the app has just left the screen.
            val isScheduled = scheduler.schedule(job(report, usesMobileData, isUserInitiated = true)) == JobScheduler.RESULT_SUCCESS ||
                scheduler.schedule(job(report, usesMobileData, isUserInitiated = false)) == JobScheduler.RESULT_SUCCESS
            if (!isScheduled) Log.e("Feedback", "Could not schedule report ${report.id}")
        }
    }

    fun cancel(id: Long) = scheduler.cancel(id.toInt())

    private fun job(report: Report, usesMobileData: Boolean, isUserInitiated: Boolean): JobInfo {
        val videoBytes = report.videoBytes ?: report.content.video.length().coerceAtMost(MOST_VIDEO_BYTES)
        return JobInfo.Builder(report.id.toInt(), ComponentName(context, FeedbackJob::class.java))
            .setRequiredNetworkType(if (usesMobileData) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED)
            .setEstimatedNetworkBytes(JobInfo.NETWORK_BYTES_UNKNOWN.toLong(), videoBytes)
            .setBackoffCriteria(JobInfo.DEFAULT_INITIAL_BACKOFF_MILLIS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setPersisted(true)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setUserInitiated(isUserInitiated) }
            .build()
    }

    private val JobInfo.usesMobileData get() = requiredNetwork?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false
}
