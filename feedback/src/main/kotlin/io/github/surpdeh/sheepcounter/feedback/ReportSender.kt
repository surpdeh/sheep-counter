package io.github.surpdeh.sheepcounter.feedback

import java.io.IOException

internal sealed interface Outcome {
    data class Sent(val issue: Issue?) : Outcome

    data class Failed(val reason: FailureReason) : Outcome

    data object TryLater : Outcome
}

/** Takes one report to the service, once. Sending the same report again never makes a second issue. */
internal class ReportSender(
    private val service: FeedbackService,
    private val videos: VideosToSend,
    /** Stores the size of the video before the service hears it. */
    private val onVideoBytes: (Long) -> Unit,
) {
    @Volatile
    private var isStopped = false

    /** Waits until it is done, so call it from a background thread. */
    fun send(report: Report): Outcome = try {
        val videoBytes = report.videoBytes ?: videos.prepare(report) { isStopped }.length().also(onVideoBytes)
        when (val answer = tryOnce(report, videoBytes).let { if (it is Answer.StartAgain) tryOnce(report, videoBytes) else it }) {
            is Answer.Done -> Outcome.Sent(answer.issue)
            is Answer.Refused -> Outcome.Failed(answer.reason)
            is Answer.SendVideo, Answer.StartAgain, Answer.TryLater -> Outcome.TryLater
        }
    } catch (e: VideoProblem) {
        Outcome.Failed(e.reason)
    } catch (_: IOException) {
        Outcome.TryLater
    }

    /** Ends [send] soon. Call it from any thread. */
    fun stop() {
        isStopped = true
        service.stop()
    }

    private fun tryOnce(report: Report, videoBytes: Long): Answer {
        val opened = service.open(report, videoBytes)
        if (opened !is Answer.SendVideo) return opened
        val video = videos.prepare(report) { isStopped }
        return if (service.upload(video, opened.to)) service.submit(report.reportId) else Answer.StartAgain
    }
}
