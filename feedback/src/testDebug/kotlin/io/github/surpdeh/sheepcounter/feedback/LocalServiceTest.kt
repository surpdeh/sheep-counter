package io.github.surpdeh.sheepcounter.feedback

import io.github.surpdeh.sheepcounter.counting.Tally
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Sends to the real service, run on this computer by `backend/feedback/scripts/serve-local.mjs`. Its README has the commands.
 * Skipped when the environment does not name that service.
 */
class LocalServiceTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun uploadThatIsCutOffMakesOneIssue() {
        val url = System.getenv("FEEDBACK_URL").orEmpty()
        assumeTrue("FEEDBACK_URL is not set", url.isNotEmpty())
        val key = TesterKey.parse(System.getenv("FEEDBACK_KEY").orEmpty())!!
        val issues = File(System.getenv("FEEDBACK_ISSUES").orEmpty())
        val video = folder.newFile("generated.mp4").apply {
            writeBytes(byteArrayOf(0, 0, 0, 24) + "ftypmp42".encodeToByteArray() + ByteArray(3_000_000))
        }
        var report = Report(
            1, UUID.randomUUID().toString(), Instant.now(), NewReport("Added one\n— too many", video, Tally(47, -1), "0.1.0", "yolo26s"),
            "SM-S908E", null, ReportState.Waiting,
        )
        fun send(key: TesterKey): Outcome {
            val videos = VideosToSend(folder.root.resolve("parts"))
            return ReportSender(FeedbackService(url, key), videos) { report = report.copy(videoBytes = it) }.send(report)
        }

        assertEquals("The first upload is cut off", Outcome.TryLater, send(key))
        assertEquals("[]", issues.readText())
        val sent = Outcome.Sent(Issue(1, "http://github.local/issues/1"))
        assertEquals(sent, send(key))
        assertEquals(sent, send(key))
        assertEquals(1, Regex("\"number\"").findAll(issues.readText()).count())
        assertEquals(Outcome.Failed(FailureReason.KeyRefused), send(TesterKey.parse("wrong")!!))
    }
}
