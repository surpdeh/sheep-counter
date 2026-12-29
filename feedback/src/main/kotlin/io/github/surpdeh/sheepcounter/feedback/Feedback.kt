package io.github.surpdeh.sheepcounter.feedback

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The app's `Application`. Android starts [FeedbackJob] without a screen, and both must share one [Feedback]. */
interface FeedbackOwner {
    val feedback: Feedback
}

/**
 * The reports that testers send. Each waits on the phone until its job has taken it to the service.
 *
 * The database work runs right on the calling thread, as the rows are few and small. On a full phone it can throw an
 * [SQLiteException], and nothing has changed then.
 */
class Feedback(
    private val context: Context,
    /** Waits before each new try in the same job. Android can take many minutes to run a failed job again. */
    private val pauses: List<Duration> = listOf(5.seconds, 30.seconds),
) {
    private val outbox = Outbox(context)
    private val jobs = FeedbackJobs(context)
    private val videos = VideosToSend(context.filesDir.resolve("feedback-videos"))
    private val settings = context.getSharedPreferences("feedback", Context.MODE_PRIVATE)

    /** One report at a time gets the whole connection. */
    private val worker = Executors.newSingleThreadExecutor()

    private val allReports = MutableStateFlow(stored())
    private val sendingIds = MutableStateFlow(emptySet<Long>())
    private val keys = MutableStateFlow(settings.getString(KEY, null)?.let(TesterKey::parse))
    private val mobileData = MutableStateFlow(settings.getBoolean(MOBILE_DATA, false))

    /** Newest first. */
    val reports: StateFlow<List<Report>> = allReports.asStateFlow()

    /** The ids of the reports that are on their way right now. */
    val sending: StateFlow<Set<Long>> = sendingIds.asStateFlow()

    /** Null until the tester gives one, and again when the service has refused it. */
    val key: StateFlow<TesterKey?> = keys.asStateFlow()

    val usesMobileData: StateFlow<Boolean> = mobileData.asStateFlow()

    fun send(content: NewReport) {
        val named = content.copy(appVersion = content.appVersion.asName(32), modelVersion = content.modelVersion.asName(64))
        change { add(named, Build.MODEL.asName(64), Instant.now()) }
        schedule()
    }

    fun retry(id: Long) {
        change { retry(id) }
        // The job of the failed run can still be ending.
        jobs.cancel(id)
        schedule()
    }

    /** Also lets the reports go again that were refused with the last key. */
    fun saveKey(key: TesterKey) {
        val refused = synchronized(this) {
            settings.edit().putString(KEY, key.secret).apply()
            keys.value = key
            reports.value.filter { it.state == ReportState.Failed(FailureReason.KeyRefused) }.also { refused ->
                change { refused.forEach { retry(it.id) } }
            }
        }
        refused.forEach { jobs.cancel(it.id) }
        schedule()
    }

    fun setUsesMobileData(isAllowed: Boolean) {
        settings.edit().putBoolean(MOBILE_DATA, isAllowed).apply()
        mobileData.value = isAllowed
        schedule()
    }

    /**
     * Gives each waiting report a new job, so that it goes at once when the right network is there. Android drops jobs when
     * the user stops the app, and holds back those that failed, so call this whenever the app opens. The app must be on screen.
     */
    fun schedule() {
        jobs.schedule(reports.value.filter { it.state == ReportState.Waiting }, sending.value, usesMobileData.value)
    }

    /**
     * Sends the report on another thread, over the network that [connect] uses. [onDone] gets whether
     * the job has to run again. It does not run after a stop.
     */
    internal fun run(id: Long, connect: (URL) -> HttpURLConnection, onDone: (needsAnotherRun: Boolean) -> Unit): FeedbackRun {
        val run = FeedbackRun(id, connect)
        worker.execute {
            sendingIds.update { it + id }
            val needsAnotherRun = try {
                run.sendWithRetries()
            } finally {
                sendingIds.update { it - id }
            }
            if (!run.isStopped) onDone(needsAnotherRun)
        }
        return run
    }

    /** One run of a job. */
    internal inner class FeedbackRun(private val id: Long, private val connect: (URL) -> HttpURLConnection) {
        private val stopped = CountDownLatch(1)

        val isStopped get() = stopped.count == 0L

        @Volatile
        private var sender: ReportSender? = null

        /** Returns whether the report still has to be sent. */
        fun sendWithRetries(): Boolean {
            for (pause in pauses) {
                if (!send()) return false
                if (stopped.await(pause.inWholeMilliseconds, TimeUnit.MILLISECONDS)) return true
            }
            return send()
        }

        private fun send(): Boolean = try {
            val report = outbox.find(id)
            if (report?.state == ReportState.Waiting) send(report) else false
        } catch (e: SQLiteException) {
            // Sending it again is safe, also when it was sent and only the note of that failed.
            Log.e(TAG, "Could not store report $id", e)
            true
        }

        private fun send(report: Report): Boolean {
            val key = key.value ?: return finish(id, null, Outcome.Failed(FailureReason.KeyRefused))
            val sender = ReportSender(FeedbackService(serviceUrl(context), key, connect), videos) { change { setVideoBytes(id, it) } }
            this.sender = sender
            return if (isStopped) true else finish(id, key, sender.send(report))
        }

        fun stop() {
            stopped.countDown()
            sender?.stop()
        }
    }

    /** The service refuses a report with a name that is empty or longer than [most]. */
    private fun String.asName(most: Int) = take(most).ifBlank { "unknown" }

    /** Returns whether the report still has to be sent. */
    @Synchronized
    private fun finish(id: Long, usedKey: TesterKey?, outcome: Outcome): Boolean {
        Log.i(TAG, "Report $id: $outcome")
        when (outcome) {
            Outcome.TryLater -> return true
            is Outcome.Sent -> change { setSent(id, outcome.issue) }
            is Outcome.Failed -> {
                if (outcome.reason == FailureReason.KeyRefused) {
                    // The tester gave a new key in the meantime.
                    if (key.value != usedKey) return true
                    keys.value = null
                    settings.edit().remove(KEY).apply()
                }
                change { setFailed(id, outcome.reason) }
            }
        }
        videos.forget(id)
        return false
    }

    @Synchronized
    private fun change(work: Outbox.() -> Unit) {
        outbox.work()
        allReports.value = outbox.all()
    }

    /** A phone that is too full to open the database must still count. */
    private fun stored() = try {
        outbox.all()
    } catch (e: SQLiteException) {
        Log.e(TAG, "Could not read the reports", e)
        emptyList()
    }

    private companion object {
        const val TAG = "Feedback"
        const val KEY = "key"
        const val MOBILE_DATA = "mobileData"
    }
}
