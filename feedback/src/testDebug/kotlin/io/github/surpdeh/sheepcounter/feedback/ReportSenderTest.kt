package io.github.surpdeh.sheepcounter.feedback

import io.github.surpdeh.sheepcounter.counting.Tally
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class ReportSenderTest {
    @get:Rule
    val service = FakeService()

    @get:Rule
    val folder = TemporaryFolder()

    private val id = "602481af-5363-4a76-892c-8da0d5057cbb"
    private lateinit var report: Report
    private lateinit var sender: ReportSender
    private val filed = Outcome.Sent(Issue(1, "https://github.com/surpdeh/sheep-counter/issues/1"))
    private val whole = listOf("open", "upload", "submit")

    @Before
    fun recordAVideo() {
        val video = folder.newFile("sheep.mp4").apply { writeBytes(Random(1).nextBytes(2_000_000)) }
        report = Report(
            7, id, Instant.EPOCH, NewReport("Two \"went\" through\ntogether", video, Tally(98, -2), "0.1.0", "yolo26s"),
            "SM-S908E", null, ReportState.Waiting,
        )
    }

    /** Sends as a new job does, which knows nothing of the last one but the stored report. */
    private fun send(maxBytes: Long = MOST_VIDEO_BYTES, freeBytes: Long = Long.MAX_VALUE, key: String = "secret", cut: (File, File) -> Unit = { _, _ -> }): Outcome {
        val videos = VideosToSend(folder.root.resolve("parts"), maxBytes, { freeBytes }) { from, to, _, _ -> cut(from, to) }
        sender = ReportSender(FeedbackService(service.url, TesterKey.parse(key)!!), videos) { report = report.copy(videoBytes = it) }
        return sender.send(report)
    }

    @Test
    fun reportAndVideoArriveWhole() {
        assertEquals(filed, send())
        assertEquals(whole, service.requests)
        assertArrayEquals(report.content.video.readBytes(), service.video(id))
        val expected = """
            {"reportId": "$id", "comment": "Two \"went\" through\ntogether", "appVersion": "0.1.0", "modelVersion": "yolo26s",
            "phoneModel": "SM-S908E", "count": {"automatic": 98, "corrections": -2},
            "video": {"contentType": "video/mp4", "sizeBytes": 2000000}}
        """
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(service.issues.single()))
    }

    @Test
    fun queuedIsFinishedWithoutAnIssueYet() {
        service.isGitHubUp = false
        assertEquals(Outcome.Sent(null), send())
    }

    @Test
    fun connectionThatDropsHalfWayMakesOneIssueInTheEnd() {
        for (request in whole.dropLast(1)) service.failNext(request, Fault.DropsHalfWay)
        assertEquals(Outcome.TryLater, send())
        assertEquals(Outcome.TryLater, send())
        assertEquals(0, service.issues.size)
        assertEquals(filed, send())
        assertEquals(1, service.issues.size)
        assertEquals(2_000_000, service.video(id)!!.size)
    }

    @Test
    fun answerThatGetsLostMakesOneIssue() {
        for (request in whole) {
            service.failNext(request, Fault.LosesTheAnswer)
            assertEquals(request, Outcome.TryLater, send())
        }
        assertEquals(1, service.issues.size)
        assertEquals(filed, send())
        assertEquals(1, service.issues.size)
    }

    /** The recording can be gone by the time that the phone asks again. */
    @Test
    fun sentReportNeedsNoVideoToHearItsIssue() {
        service.failNext("submit", Fault.LosesTheAnswer)
        send()
        report.content.video.delete()
        assertEquals(filed, send())
    }

    @Test
    fun missingUploadStartsAgainOnce() {
        for (status in listOf(404, 409, 422)) service.failNext("submit", Fault.Status(status))
        assertEquals(Outcome.TryLater, send())
        assertEquals(whole + whole, service.requests)
        assertEquals(filed, send())
        assertEquals(whole.size * 4, service.requests.size)
        assertEquals(1, service.issues.size)
    }

    @Test
    fun expiredUploadAddressIsRenewed() {
        service.failNext("upload", Fault.Status(403))
        assertEquals(filed, send())
        assertEquals(listOf("open", "upload") + whole, service.requests)
    }

    @Test
    fun refusalsAreFinal() {
        val refusals = mapOf(400 to FailureReason.Refused, 401 to FailureReason.KeyRefused, 409 to FailureReason.Conflict, 413 to FailureReason.Refused)
        for ((status, reason) in refusals) {
            service.failNext("open", Fault.Status(status))
            assertEquals("$status", Outcome.Failed(reason), send())
        }
        assertEquals(Outcome.Failed(FailureReason.KeyRefused), send(key = "wrong"))
        service.failNext("submit", Fault.Status(401))
        assertEquals(Outcome.Failed(FailureReason.KeyRefused), send())
    }

    @Test
    fun busyOrBrokenServiceIsTriedLater() {
        val answers = listOf(
            Fault.Status(429), Fault.Status(500), Fault.Status(503, "<html>"), Fault.Status(302), Fault.Status(200, "<html>"),
            Fault.Status(200, """{"state":"new"}"""),
        )
        for (request in listOf("open", "submit")) {
            for (answer in answers) {
                service.failNext(request, answer)
                assertEquals("$request $answer", Outcome.TryLater, send())
            }
        }
        assertEquals(filed, send())
    }

    @Test
    fun missingVideoFails() {
        report.content.video.delete()
        assertEquals(Outcome.Failed(FailureReason.VideoMissing), send())
        assertEquals(emptyList<String>(), service.requests)
    }

    @Test
    fun longVideoIsCutOnceAndTheRecordingStays() {
        var cuts = 0
        val cut = { from: File, to: File ->
            cuts++
            to.writeBytes(from.readBytes().takeLast(500_000).toByteArray())
        }
        service.failNext("upload", Fault.DropsHalfWay)
        assertEquals(Outcome.TryLater, send(maxBytes = 1_000_000, cut = cut))
        assertEquals(filed, send(maxBytes = 1_000_000, cut = cut))
        assertEquals(1, cuts)
        val recording = report.content.video.readBytes()
        assertArrayEquals(recording.takeLast(500_000).toByteArray(), service.video(id))
        assertEquals(2_000_000, recording.size)
    }

    @Test
    fun longVideoThatCannotBeCutLeavesNoCopy() {
        assertEquals(Outcome.Failed(FailureReason.NoSpace), send(maxBytes = 1_000_000, freeBytes = 50_000_000))
        val broken = { _: File, to: File ->
            to.writeText("half")
            throw IOException("The video is broken")
        }
        assertEquals(Outcome.Failed(FailureReason.VideoMissing), send(maxBytes = 1_000_000, cut = broken))
        assertEquals(emptyList<String>(), folder.root.resolve("parts").list()!!.toList())
    }

    @Test
    fun stopEndsARequestThatHangs() {
        service.failNext("submit", Fault.Hangs)
        val background = Executors.newSingleThreadExecutor()
        val outcome = background.submit<Outcome> { send() }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while ("submit" !in service.requests) check(System.nanoTime() < deadline) { "No submit" }
        sender.stop()
        assertEquals(Outcome.TryLater, outcome.get(5, TimeUnit.SECONDS))
        assertTrue(service.issues.isEmpty())
        background.shutdown()
        assertEquals(filed, send())
    }

    @Test
    fun lastPartStartsWithASyncFrameAndFits() {
        // One sync frame a second of 1,000 bytes, then three frames of 100 bytes.
        val samples = (0 until 40).map { Sample(it * 250_000L, if (it % 4 == 0) 1_000 else 100, it % 4 == 0) }
        val second = 1_300 + 4 * 24L
        assertEquals(0L, startOfLastPart(samples, 10 * second))
        assertEquals(1_000_000L, startOfLastPart(samples, 10 * second - 1))
        assertEquals(7_000_000L, startOfLastPart(samples, 3 * second))
        assertTrue(runCatching { startOfLastPart(samples, second - 1) }.exceptionOrNull() is IOException)
    }
}
