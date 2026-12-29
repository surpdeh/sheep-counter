package io.github.surpdeh.sheepcounter.app

import android.app.Application
import android.app.job.JobScheduler
import android.content.Intent
import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.test.core.app.ApplicationProvider
import io.github.surpdeh.sheepcounter.counting.CrossingEvent
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.Tally
import io.github.surpdeh.sheepcounter.feedback.FeedbackOwner
import io.github.surpdeh.sheepcounter.feedback.TesterKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource
import java.io.File
import android.media.MediaMetadataRetriever.METADATA_KEY_DURATION as DURATION

/** From the camera screen to a report that waits for its job. `FeedbackTest` covers the way from there to the service. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h823dp-port-xhdpi")
class FeedbackFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val feedback = (application as FeedbackOwner).feedback
    private val reports get() = feedback.reports.value
    private lateinit var app: ActivityController<MainActivity>

    @After
    fun close() {
        app.close()
    }

    @Test
    fun feedbackNeedsARecording() {
        open()
        control("Feedback").assertIsNotEnabled()
    }

    @Test
    fun firstReportTakesACommentAKeyAndTheLatestRecording() {
        record("old", "2026-12-28T04:12:05Z", crossings = 2)
        val latest = record("new", "2026-12-29T04:12:05Z", crossings = 3)
        openForm()
        text("1 min 12 s, 3 counted")
        control("Send feedback").assertIsNotEnabled()
        field("What went wrong?").performTextInput("  Added one\n")
        control("Send feedback").assertIsNotEnabled()
        field("Tester key").performTextInput(" secret ")
        control("Send feedback").performScrollTo().performClick()

        text("Feedback queued")
        text("Waiting for Wi-Fi")
        val report = reports.single()
        assertEquals("Added one", report.content.comment)
        assertEquals(latest, report.content.video)
        assertEquals(Tally(3), report.content.tally)
        assertEquals("0.0.9" to "yolo26s", report.content.appVersion to report.content.modelVersion)
        assertEquals(TesterKey.parse("secret"), feedback.key.value)
        assertEquals(1, application.getSystemService(JobScheduler::class.java).allPendingJobs.size)

        control("Back to camera").performClick()
        control("Feedback").performClick()
        text("Video to attach")
        compose.onAllNodes(hasText("Tester key") or hasContentDescription("Tester key")).assertCountEquals(0)
        control("Show earlier feedback").performScrollTo().performClick()
        text("Waiting for Wi-Fi")
    }

    @Test
    fun blankCommentCannotBeSentAndALongOneIsCut() {
        feedback.saveKey(TesterKey.parse("secret")!!)
        record("a", "2026-12-29T04:12:05Z")
        openForm()
        text("1 min 12 s, 1 counted")
        field("What went wrong?").performTextInput(" \n ")
        control("Send feedback").assertIsNotEnabled()
        field("What went wrong?").performTextReplacement("x".repeat(4_001))
        control("Send feedback").assertIsEnabled().performScrollTo().performClick()
        assertEquals(4_000, reports.single().content.comment.length)
    }

    @Test
    fun anotherRecordingCanBeChosen() {
        feedback.saveKey(TesterKey.parse("secret")!!)
        val old = record("old", "2020-06-10T21:05:00Z", crossings = 2)
        record("new", "2026-12-29T04:12:05Z", crossings = 3)
        openForm()
        text("1 min 12 s, 3 counted")
        control("Choose another recording").performScrollTo().performClick()
        compose.onNode(hasClickAction() and hasText("Jun 2020", substring = true)).performClick()
        text("1 min 12 s, 2 counted")
        field("What went wrong?").performTextInput("Added one")
        control("Send feedback").performScrollTo().performClick()
        assertEquals(old, reports.single().content.video)
    }

    @Test
    fun draftSurvivesAndroidClosingTheAppButTheKeyIsNotSaved() {
        record("a", "2026-12-29T04:12:05Z")
        openForm()
        field("What went wrong?").performTextInput("Added one")
        field("Tester key").performTextInput("secret")
        val saved = Bundle()
        app.pause().stop().saveInstanceState(saved).destroy()
        assertFalse("The key is in the saved state", "secret" in saved.asText())
        assertTrue("Added one" in saved.asText())
        open(saved)
        text("Added one")
    }

    @Test
    fun recordingWhoseDataIsDamagedIsLeftOut() {
        record("old", "2026-12-28T04:12:05Z", crossings = 2)
        val damaged = record("new", "2026-12-29T04:12:05Z")
        damaged.resolveSibling("new.jsonl").appendText("damaged\nmore\n")
        openForm()
        text("1 min 12 s, 2 counted")
    }

    @Test
    fun mobileDataSettingAppliesToWhatWaits() {
        feedback.saveKey(TesterKey.parse("secret")!!)
        record("a", "2026-12-29T04:12:05Z")
        openForm()
        text("1 min 12 s, 1 counted")
        field("What went wrong?").performTextInput("Added one")
        control("Send feedback").performScrollTo().performClick()
        text("Waiting for Wi-Fi")
        control("Also send on mobile data").performClick()
        text("Waiting for a connection")
        assertTrue(feedback.usesMobileData.value)
    }

    @Test
    fun backGoesFromTheListToTheFormToTheCamera() {
        record("a", "2026-12-28T04:12:05Z")
        record("b", "2026-12-29T04:12:05Z")
        openForm()
        control("Choose another recording").performScrollTo().performClick()
        text("Choose a recording")
        back()
        text("Video to attach")
        back()
        control("Save tally").assertIsEnabled()
    }

    private fun record(name: String, startedAt: String, crossings: Int = 1): File {
        val folder = application.recordingsFolder()!!
        val frame = LogLine.AnalysedFrame(1, 4, 3, emptyList(), emptyList(), 0f, true, 9, List(crossings) { CrossingEvent(1, it, "forward") })
        val lines = listOf(LogLine.About(startedAt, "0.0.9", "yolo26s", "GPU"), LogLine.Start(6, 0f, 5), frame)
        folder.resolve("$name.jsonl").writeText(lines.joinToString("") { LogLine.encode(it) + "\n" })
        val video = folder.resolve("$name.mp4").apply { writeText("video") }
        ShadowMediaMetadataRetriever.addMetadata(DataSource.toDataSource(video.path), DURATION, "72000")
        return video
    }

    private fun open(saved: Bundle? = null) {
        app = Robolectric.buildActivity(MainActivity::class.java, Intent())
        if (saved == null) app.setup() else app.setup(saved)
        compose.waitForIdle()
    }

    private fun openForm() {
        open()
        compose.waitUntil(20_000) { compose.onAllNodes(hasText("Feedback") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        control("Feedback").performClick()
    }

    private fun back() {
        compose.runOnUiThread { app.get().onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun Bundle.asText(): String {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(this)
            parcel.marshall().toString(Charsets.ISO_8859_1).replace("\u0000", "")
        } finally {
            parcel.recycle()
        }
    }

    private fun text(text: String) = compose.waitUntilExactlyOneExists(hasText(text), 20_000)

    private fun field(name: String) = compose.onNode(hasSetTextAction() and hasContentDescription(name))

    private fun control(name: String) =
        compose.onNode(hasClickAction() and !hasSetTextAction() and (hasText(name) or hasContentDescription(name)))
}
