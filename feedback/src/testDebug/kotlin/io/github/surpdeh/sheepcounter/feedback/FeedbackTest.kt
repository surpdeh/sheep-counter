package io.github.surpdeh.sheepcounter.feedback

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.counting.Tally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

@RunWith(RobolectricTestRunner::class)
class FeedbackTest {
    @get:Rule
    val service = FakeService()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val scheduler = application.getSystemService(JobScheduler::class.java)
    private val video = application.filesDir.resolve("sheep.mp4")
    private var feedback = Feedback(application, pauses = emptyList())

    private val states get() = feedback.reports.value.map { it.state }
    private val jobs get() = scheduler.allPendingJobs.sortedBy { it.id }
    private val sent = ReportState.Sent(Issue(1, "https://github.com/surpdeh/sheep-counter/issues/1"))

    @Before
    fun setUp() {
        video.writeText("a video")
        application.filesDir.resolve("feedback-url").writeText(service.url + "\n")
        feedback.saveKey(key("secret"))
    }

    private fun key(text: String) = TesterKey.parse(text)!!

    private fun send(comment: String = "Added one too many", video: File = this.video) =
        feedback.send(NewReport(comment, video, Tally(47), "0.1.0", "yolo26s"))

    /** Runs the job as Android does. Returns whether it has to run again. */
    private fun runJob(id: Int = 1): Boolean {
        val done = CompletableFuture<Boolean>()
        feedback.run(id.toLong(), { it.openConnection() as HttpURLConnection }, done::complete)
        return done.get(20, TimeUnit.SECONDS).also { if (!it) scheduler.cancel(id) }
    }

    @Test
    fun reportWaitsOutARestartAndIsSentOnce() {
        send()
        service.failNext("submit", Fault.LosesTheAnswer)
        assertTrue(runJob())
        val waiting = feedback.reports.value

        feedback = Feedback(application, pauses = emptyList())
        assertEquals(waiting, feedback.reports.value)
        assertEquals(listOf(ReportState.Waiting), states)
        assertFalse(runJob())
        assertEquals(listOf(sent), states)
        assertFalse(runJob())
        assertEquals(1, service.issues.size)
        assertEquals(listOf(sent), Feedback(application).reports.value.map { it.state })
    }

    /** From Android 14 on, the app asks for a job that gets all the time it needs. */
    @Test
    @Config(sdk = [34, 36])
    fun jobWaitsForWiFiAndSurvivesARestartOfThePhone() {
        send()
        val job = jobs.single()
        assertTrue(job.isPersisted)
        assertTrue(job.isUserInitiated)
        assertTrue(job.requiredNetwork!!.hasCapability(NET_CAPABILITY_NOT_METERED))
        assertEquals(video.length(), job.estimatedNetworkUploadBytes)
        assertEquals(JobInfo.BACKOFF_POLICY_EXPONENTIAL, job.backoffPolicy)
    }

    @Test
    @Config(sdk = [29])
    fun olderAndroidGetsAnOrdinaryJob() {
        send()
        assertTrue(jobs.single().isPersisted)
        assertTrue(jobs.single().requiredNetwork!!.hasCapability(NET_CAPABILITY_NOT_METERED))
        assertFalse(runJob())
        assertEquals(listOf(sent), states)
    }

    @Test
    fun mobileDataSettingCountsForAllWaitingReports() {
        repeat(2) { send() }
        feedback.setUsesMobileData(true)
        send()
        assertEquals(listOf(false, false, false), jobs.map { it.requiredNetwork!!.hasCapability(NET_CAPABILITY_NOT_METERED) })
        assertTrue(Feedback(application).usesMobileData.value)
        feedback.setUsesMobileData(false)
        assertEquals(listOf(true, true, true), jobs.map { it.requiredNetwork!!.hasCapability(NET_CAPABILITY_NOT_METERED) })
    }

    @Test
    fun openingTheAppGivesNewJobsToAllThatWaitButNotToOneOnItsWay() {
        repeat(3) { send() }
        runJob(1)
        scheduler.cancel(2)
        val held = jobs.single()
        feedback.schedule()
        assertEquals(listOf(2, 3), jobs.map { it.id })
        assertTrue("The job that Android held back was kept", jobs.last() !== held)

        service.failNext("open", Fault.Hangs)
        val before = jobs
        val requests = service.requests.size
        val run = feedback.run(2, { it.openConnection() as HttpURLConnection }) {}
        await { service.requests.size > requests }
        feedback.schedule()
        assertTrue("The upload was begun again", jobs.first() === before.first())
        run.stop()
    }

    @Test
    fun droppedUploadGoesAgainInTheSameJob() {
        feedback = Feedback(application, pauses = listOf(10.milliseconds, 10.milliseconds))
        send()
        repeat(2) { service.failNext("upload", Fault.DropsHalfWay) }
        assertFalse(runJob())
        assertEquals(listOf(sent), states)
        assertEquals(1, service.issues.size)
    }

    @Test
    fun jobEndsAfterItsLastTry() {
        feedback = Feedback(application, pauses = listOf(10.milliseconds))
        send()
        repeat(2) { service.failNext("open", Fault.Status(500)) }
        assertTrue(runJob())
        assertEquals(listOf("open", "open"), service.requests)
        assertEquals(listOf(ReportState.Waiting), states)
    }

    @Test
    fun stopEndsThePauseAtOnce() {
        feedback = Feedback(application, pauses = listOf(1.hours))
        send()
        service.failNext("open", Fault.Status(500))
        val run = feedback.run(1, { it.openConnection() as HttpURLConnection }) { error("A stopped job must not end itself") }
        await { service.requests.isNotEmpty() }
        run.stop()
        await { feedback.sending.value.isEmpty() }
        assertEquals(listOf("open"), service.requests)
    }

    @Test
    fun refusedKeyIsAskedForAgainAndThenAllGo() {
        service.key = "other"
        repeat(2) { send() }
        assertFalse(runJob(1))
        assertNull(feedback.key.value)
        assertNull(Feedback(application).key.value)
        assertFalse(runJob(2))
        assertEquals(List(2) { ReportState.Failed(FailureReason.KeyRefused) }, states)
        val ids = feedback.reports.value.map { it.reportId }

        feedback.saveKey(key(" oth\ner "))
        assertEquals(listOf(ReportState.Waiting, ReportState.Waiting), states)
        assertEquals(ids, feedback.reports.value.map { it.reportId })
        assertEquals(listOf(1, 2), jobs.map { it.id })
        runJob(1)
        runJob(2)
        assertEquals(2, service.issues.size)
    }

    @Test
    fun triedAgainKeepsItsIdExceptAfterAConflict() {
        send()
        val id = { feedback.reports.value.single().reportId }
        val first = id()
        assertTrue(first, Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}").matches(first))
        service.failNext("open", Fault.Status(400))
        assertFalse(runJob())
        assertEquals(listOf(ReportState.Failed(FailureReason.Refused)), states)
        feedback.retry(1)
        assertEquals(listOf(ReportState.Waiting), states)
        assertEquals(first, id())
        assertEquals(1, jobs.size)

        service.failNext("open", Fault.Status(409))
        assertFalse(runJob())
        feedback.retry(1)
        assertNotEquals(first, id())
        assertFalse(runJob())
        assertEquals(listOf(sent), states)
    }

    @Test
    fun sendingIsShownOnlyWhileTheJobRuns() {
        send()
        service.failNext("open", Fault.Hangs)
        val run = feedback.run(1, { it.openConnection() as HttpURLConnection }) { error("A stopped job must not end itself") }
        await { service.requests.isNotEmpty() }
        assertEquals(setOf(1L), feedback.sending.value)
        run.stop()
        await { feedback.sending.value.isEmpty() }
        assertEquals(listOf(ReportState.Waiting), states)
    }

    @Test
    fun missingVideoFailsForGood() {
        send(video = application.filesDir.resolve("gone.mp4"))
        assertFalse(runJob())
        assertEquals(listOf(ReportState.Failed(FailureReason.VideoMissing)), states)
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!condition()) check(System.nanoTime() < deadline)
    }
}
