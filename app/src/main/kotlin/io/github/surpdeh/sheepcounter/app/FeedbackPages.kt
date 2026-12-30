package io.github.surpdeh.sheepcounter.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import io.github.surpdeh.sheepcounter.app.ui.AttachedVideo
import io.github.surpdeh.sheepcounter.app.ui.FeedbackActions
import io.github.surpdeh.sheepcounter.app.ui.FeedbackScreen
import io.github.surpdeh.sheepcounter.app.ui.FeedbackUiState
import io.github.surpdeh.sheepcounter.app.ui.FeedbackVideo
import io.github.surpdeh.sheepcounter.app.ui.KeyEntry
import io.github.surpdeh.sheepcounter.app.ui.RecordingRow
import io.github.surpdeh.sheepcounter.app.ui.ReportRow
import io.github.surpdeh.sheepcounter.app.ui.ReportStatus
import io.github.surpdeh.sheepcounter.feedback.FailureReason
import io.github.surpdeh.sheepcounter.feedback.Feedback
import io.github.surpdeh.sheepcounter.feedback.MOST_VIDEO_BYTES
import io.github.surpdeh.sheepcounter.feedback.Report
import io.github.surpdeh.sheepcounter.feedback.ReportState
import java.time.Instant

@Composable
internal fun FeedbackPage(form: FeedbackForm, feedback: Feedback, onChooseRecording: () -> Unit, onShowReports: () -> Unit, onBack: () -> Unit) {
    val reports by feedback.reports.collectAsState()
    val key by feedback.key.collectAsState()
    val usesMobileData by feedback.usesMobileData.collectAsState()
    val timeText = rememberTimeText()
    val recording = form.chosen
    val content = form.content
    LaunchedEffect(recording) { recording?.let(form::read) }
    val video = when {
        form.hasNoRecording -> AttachedVideo.None
        recording == null || content == null -> AttachedVideo.Reading
        else -> FeedbackVideo(timeText(recording.startedAt), content.length, content.tally.total, sentMinutes(recording, content))
    }
    FeedbackScreen(
        FeedbackUiState.Editing(
            form.comment,
            video,
            if (key == null) KeyEntry(form.keyText, reports.any { it.lacksKey }) else null,
            usesMobileData,
            hasOtherRecordings = form.recordings.size > 1,
            hasReports = reports.isNotEmpty(),
            form.couldNotStore,
        ),
        FeedbackActions(
            onCommentChange = form::changeComment,
            onKeyChange = form::changeKey,
            onMobileDataChange = feedback::setUsesMobileData,
            onSend = { if (form.send()) onShowReports() },
            onChooseRecording = onChooseRecording,
            onShowReports = onShowReports,
            onBack = onBack,
        ),
    )
}

@Composable
internal fun ChooseRecordingPage(form: FeedbackForm, onBack: () -> Unit) {
    val timeText = rememberTimeText()
    val rows = form.recordings.map {
        RecordingRow(it.name, timeText(it.startedAt), (it.video.length() / 1_000_000).toInt().coerceAtLeast(1), isChosen = it == form.chosen)
    }
    FeedbackScreen(
        FeedbackUiState.Choosing(rows),
        FeedbackActions(
            onRecordingChosen = {
                form.choose(it)
                onBack()
            },
            onBack = onBack,
        ),
    )
}

@Composable
internal fun ReportsPage(form: FeedbackForm, feedback: Feedback, onBack: () -> Unit) {
    val context = LocalContext.current
    val reports by feedback.reports.collectAsState()
    val sending by feedback.sending.collectAsState()
    val key by feedback.key.collectAsState()
    val usesMobileData by feedback.usesMobileData.collectAsState()
    val timeText = rememberTimeText()
    val rows = reports.map {
        val comment = it.content.comment.replace(Regex("\\s+"), " ")
        ReportRow(
            it.id,
            timeText(it.createdAt),
            if (comment.length > SHORT_COMMENT) comment.take(SHORT_COMMENT).substringBeforeLast(' ') + "…" else comment,
            it.status(it.id in sending, usesMobileData, hasKey = key != null),
        )
    }
    FeedbackScreen(
        FeedbackUiState.Reports(rows, if (key == null && reports.any { it.lacksKey }) KeyEntry(form.keyText, wasRefused = true) else null, usesMobileData),
        FeedbackActions(
            onKeyChange = form::changeKey,
            onMobileDataChange = feedback::setUsesMobileData,
            onSaveKey = { form.saveKey() },
            onRetry = form::retry,
            onOpenIssue = { id -> reports.find { it.id == id }?.issueUrl?.let(context::openPage) },
            onBack = onBack,
        ),
    )
}

private const val SHORT_COMMENT = 100

private val Report.lacksKey get() = state == ReportState.Failed(FailureReason.KeyRefused)

private val Report.issueUrl get() = (state as? ReportState.Sent)?.issue?.url

private fun Report.status(isSending: Boolean, usesMobileData: Boolean, hasKey: Boolean) = when (val state = state) {
    ReportState.Waiting -> if (isSending) ReportStatus.Sending else ReportStatus.Waiting(needsWiFi = !usesMobileData)
    is ReportState.Sent -> ReportStatus.Sent(state.issue?.number)
    is ReportState.Failed -> when (state.reason) {
        FailureReason.KeyRefused -> ReportStatus.Failed(R.string.report_key_refused, canRetry = hasKey)
        FailureReason.VideoMissing -> ReportStatus.Failed(R.string.report_video_missing)
        FailureReason.NoSpace -> ReportStatus.Failed(R.string.report_no_space)
        FailureReason.Refused, FailureReason.Conflict -> ReportStatus.Failed(R.string.report_refused)
    }
}

/** About how many minutes of a video are sent, or null when all of it is. */
internal fun sentMinutes(recording: SavedRecording, content: RecordingContent): Int? {
    val bytes = recording.video.length()
    return if (bytes <= MOST_VIDEO_BYTES) null else (content.length * (MOST_VIDEO_BYTES.toDouble() / bytes)).inWholeMinutes.toInt()
}

@Composable
private fun rememberTimeText(): (Instant) -> String {
    val now = rememberNow()
    val context = LocalContext.current
    return remember(now) {
        val is24Hour = DateFormat.is24HourFormat(context)
        return@remember { savedAtText(it, now, is24Hour) }
    }
}

internal fun Context.openPage(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (e: ActivityNotFoundException) {
        Log.w("FeedbackPages", "The phone has no browser", e)
    }
}
