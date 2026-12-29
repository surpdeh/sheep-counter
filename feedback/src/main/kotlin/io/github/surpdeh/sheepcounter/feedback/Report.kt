package io.github.surpdeh.sheepcounter.feedback

import io.github.surpdeh.sheepcounter.counting.Tally
import java.io.File
import java.time.Instant

const val MOST_COMMENT_CHARACTERS = 4_000

/** What the tester wants to send. [appVersion] and [modelVersion] are those that made the recording. */
data class NewReport(
    val comment: String,
    val video: File,
    val tally: Tally,
    val appVersion: String,
    val modelVersion: String,
)

/**
 * A report on this phone. The service knows it by [reportId], and refuses that id with anything else in the report. So
 * everything that is sent is stored here, and stays the same however often it is sent.
 */
data class Report(
    /** Also the id of its job. */
    val id: Long,
    val reportId: String,
    val createdAt: Instant,
    val content: NewReport,
    val phoneModel: String,
    /** The size of the video as it is sent, or null until it is known. */
    val videoBytes: Long?,
    val state: ReportState,
)

/** Only what is certain after a crash. Whether a report is on its way right now is in [Feedback.sending]. */
sealed interface ReportState {
    data object Waiting : ReportState

    /** [issue] is null when GitHub was away. The service then makes the issue later. */
    data class Sent(val issue: Issue?) : ReportState

    data class Failed(val reason: FailureReason) : ReportState
}

data class Issue(val number: Int, val url: String)

/** The names are in the database, so do not change them. */
enum class FailureReason {
    KeyRefused,

    /** It is gone, or cannot be read. */
    VideoMissing,

    /** For a shorter copy of a long video. */
    NoSpace,
    Refused,

    /** The service has another report with this id, so trying again needs a new one. */
    Conflict,
}
