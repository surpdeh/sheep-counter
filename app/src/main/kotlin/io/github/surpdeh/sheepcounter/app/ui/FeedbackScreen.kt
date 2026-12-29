package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R
import kotlin.time.Duration

/** The recording that goes with the feedback. */
sealed interface AttachedVideo {
    data object Reading : AttachedVideo

    /** There is no recording that can be read. */
    data object None : AttachedVideo
}

/**
 * [recordedAt] is ready to show, such as "Today, 3:46 pm". [sentMinutes] is about how much of the end is sent when the whole
 * video is too long, or null.
 */
data class FeedbackVideo(val recordedAt: String, val length: Duration, val counted: Int, val sentMinutes: Int? = null) : AttachedVideo

/** The key that is being typed. [wasRefused] says that the service did not accept the last one. */
data class KeyEntry(val text: String = "", val wasRefused: Boolean = false)

/** [recordedAt] is ready to show. */
data class RecordingRow(val name: String, val recordedAt: String, val megabytes: Int, val isChosen: Boolean)

/** [createdAt] is ready to show, and [comment] is short. */
data class ReportRow(val id: Long, val createdAt: String, val comment: String, val status: ReportStatus)

sealed interface ReportStatus {
    data class Waiting(val needsWiFi: Boolean) : ReportStatus

    data object Sending : ReportStatus

    /** [issue] is null while the service waits for GitHub. */
    data class Sent(val issue: Int?) : ReportStatus

    /** [reason] is a text. A report whose key was refused goes again by itself once there is a new key. */
    data class Failed(val reason: Int, val canRetry: Boolean = true) : ReportStatus
}

sealed interface FeedbackUiState {
    data class Editing(
        val comment: String,
        val video: AttachedVideo,
        /** Null when the phone has a key. */
        val key: KeyEntry? = null,
        val usesMobileData: Boolean = false,
        val hasOtherRecordings: Boolean = false,
        val hasReports: Boolean = false,
        /** The last tap on Send failed on this phone. */
        val couldNotStore: Boolean = false,
    ) : FeedbackUiState

    data class Choosing(val recordings: List<RecordingRow>) : FeedbackUiState

    /** What was sent, newest first. [key] is null unless a new key is needed. */
    data class Reports(val reports: List<ReportRow>, val key: KeyEntry? = null, val usesMobileData: Boolean = false) : FeedbackUiState
}

data class FeedbackActions(
    val onCommentChange: (String) -> Unit = {},
    val onKeyChange: (String) -> Unit = {},
    val onMobileDataChange: (Boolean) -> Unit = {},
    val onSend: () -> Unit = {},
    val onChooseRecording: () -> Unit = {},
    val onRecordingChosen: (name: String) -> Unit = {},
    val onShowReports: () -> Unit = {},
    val onSaveKey: () -> Unit = {},
    val onRetry: (id: Long) -> Unit = {},
    val onOpenIssue: (id: Long) -> Unit = {},
    val onBack: () -> Unit = {},
)

@Composable
fun FeedbackScreen(state: FeedbackUiState, actions: FeedbackActions) {
    when (state) {
        is FeedbackUiState.Editing -> Editing(state, actions)
        is FeedbackUiState.Choosing -> Choosing(state, actions)
        is FeedbackUiState.Reports -> Reports(state, actions)
    }
}

@Composable
private fun Editing(state: FeedbackUiState.Editing, actions: FeedbackActions) {
    Page(stringResource(R.string.send_feedback), actions.onBack) { isWide ->
        item {
            if (isWide) {
                Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(24.dp)) {
                    Words(state, actions, Modifier.weight(8f))
                    Video(state, actions, Modifier.weight(7f))
                }
            } else {
                Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(14.dp)) {
                    Words(state, actions)
                    Video(state, actions)
                }
            }
        }
    }
}

@Composable
private fun Words(state: FeedbackUiState.Editing, actions: FeedbackActions, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Field(stringResource(R.string.feedback_question), state.comment, actions.onCommentChange, minHeight = 120.dp)
            Note(stringResource(R.string.feedback_public_note))
        }
        if (state.key != null) KeyField(state.key, actions)
    }
}

@Composable
private fun KeyField(key: KeyEntry, actions: FeedbackActions) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The keyboard does not learn what is typed into a password field.
        val keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)
        Field(stringResource(R.string.tester_key), key.text, actions.onKeyChange, isSingleLine = true, keyboard = keyboard)
        Note(stringResource(if (key.wasRefused) R.string.tester_key_refused else R.string.tester_key_note))
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    minHeight: Dp = 56.dp,
    isSingleLine: Boolean = false,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    Text(label, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .semantics { contentDescription = label },
        textStyle = MaterialTheme.typography.bodyMedium,
        shape = RoundedCornerShape(8.dp),
        singleLine = isSingleLine,
        keyboardOptions = keyboard,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    )
}

@Composable
private fun Video(state: FeedbackUiState.Editing, actions: FeedbackActions, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.feedback_video), style = MaterialTheme.typography.titleSmall)
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp))
                .padding(12.dp),
        ) {
            when (val video = state.video) {
                AttachedVideo.Reading -> Note(stringResource(R.string.feedback_reading_video))
                AttachedVideo.None -> Note(stringResource(R.string.record_first))
                is FeedbackVideo -> VideoDetail(video)
            }
        }
        Note(stringResource(R.string.feedback_video_private))
        if (state.hasOtherRecordings) {
            SecondaryButton(stringResource(R.string.choose_another_recording), actions.onChooseRecording, Modifier.fillMaxWidth(), maxLines = 2)
        }
        MobileDataSwitch(state.usesMobileData, actions.onMobileDataChange)
        PrimaryButton(
            stringResource(R.string.send_feedback),
            actions.onSend,
            Modifier.padding(top = 6.dp).fillMaxWidth(),
            disabledReason = state.missing()?.let { stringResource(it) },
        )
        if (state.couldNotStore) {
            Text(
                stringResource(R.string.feedback_not_stored),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleSmall,
            )
        }
        if (state.hasReports) {
            SecondaryButton(stringResource(R.string.show_reports), actions.onShowReports, Modifier.fillMaxWidth(), maxLines = 2)
        }
    }
}

/** What has to be there before the feedback can go, as a text, or null when it is complete. */
private fun FeedbackUiState.Editing.missing(): Int? = when {
    comment.isBlank() -> R.string.feedback_write_first
    key?.text?.isBlank() == true -> R.string.feedback_key_first
    video is AttachedVideo.Reading -> R.string.feedback_reading_video
    video is AttachedVideo.None -> R.string.record_first
    else -> null
}

@Composable
private fun VideoDetail(video: FeedbackVideo) {
    Text(video.recordedAt, style = MaterialTheme.typography.titleSmall)
    Note(stringResource(R.string.feedback_video_detail, formatLength(video.length), formatCount(video.counted)))
    if (video.sentMinutes != null) {
        Text(
            stringResource(R.string.feedback_last_part, video.sentMinutes),
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Counts for all feedback that waits. */
@Composable
private fun MobileDataSwitch(isOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(isOn, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.feedback_mobile_data), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(
            isOn,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        )
    }
}

@Composable
private fun Choosing(state: FeedbackUiState.Choosing, actions: FeedbackActions) {
    Page(stringResource(R.string.choose_recording), actions.onBack, PageBack.Feedback) {
        item { Spacer(Modifier.height(10.dp)) }
        items(state.recordings, key = { it.name }) { row ->
            HorizontalDivider()
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clickable(role = Role.Button) { actions.onRecordingChosen(row.name) }
                    .padding(horizontal = 4.dp, vertical = 9.dp),
                Arrangement.Center,
            ) {
                Text(row.recordedAt, style = MaterialTheme.typography.titleMedium)
                Note(stringResource(if (row.isChosen) R.string.recording_size_chosen else R.string.recording_size, row.megabytes))
            }
        }
    }
}

@Composable
private fun Reports(state: FeedbackUiState.Reports, actions: FeedbackActions) {
    val isQueued = state.reports.any { it.status is ReportStatus.Waiting || it.status is ReportStatus.Sending }
    Page(stringResource(if (isQueued) R.string.feedback_queued else R.string.your_feedback), actions.onBack) {
        if (isQueued) {
            item {
                Text(
                    stringResource(if (state.usesMobileData) R.string.feedback_queued_any else R.string.feedback_queued_wifi),
                    Modifier.padding(top = 18.dp).widthIn(max = 520.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Column(Modifier.padding(top = 8.dp).widthIn(max = 520.dp)) {
                    MobileDataSwitch(state.usesMobileData, actions.onMobileDataChange)
                }
            }
        }
        if (state.key != null) {
            item {
                Column(Modifier.padding(top = 18.dp).widthIn(max = 520.dp), Arrangement.spacedBy(10.dp)) {
                    KeyField(state.key, actions)
                    PrimaryButton(
                        stringResource(R.string.save_key),
                        actions.onSaveKey,
                        Modifier.fillMaxWidth(),
                        disabledReason = if (state.key.text.isBlank()) stringResource(R.string.feedback_key_first) else null,
                    )
                }
            }
        }
        item { Spacer(Modifier.height(14.dp)) }
        items(state.reports, key = { it.id }) { Report(it, actions) }
    }
}

@Composable
private fun Report(row: ReportRow, actions: FeedbackActions) {
    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 9.dp)) {
        Text(row.createdAt, style = MaterialTheme.typography.titleMedium)
        Note(row.comment)
        FlowRow(
            Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(statusText(row.status), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleSmall)
            if (row.status is ReportStatus.Sent && row.status.issue != null) {
                SecondaryButton(
                    stringResource(R.string.open_issue),
                    { actions.onOpenIssue(row.id) },
                    description = stringResource(R.string.open_issue_description, row.status.issue),
                )
            }
            if (row.status is ReportStatus.Failed && row.status.canRetry) {
                SecondaryButton(stringResource(R.string.try_again), { actions.onRetry(row.id) })
            }
        }
    }
}

@Composable
private fun statusText(status: ReportStatus) = when (status) {
    is ReportStatus.Waiting -> stringResource(if (status.needsWiFi) R.string.report_waiting_wifi else R.string.report_waiting_any)
    ReportStatus.Sending -> stringResource(R.string.report_sending)
    is ReportStatus.Sent -> if (status.issue == null) stringResource(R.string.report_sent) else stringResource(R.string.report_sent_issue, status.issue)
    is ReportStatus.Failed -> stringResource(status.reason)
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun formatLength(length: Duration): String = length.toComponents { minutes, seconds, _ ->
    if (minutes > 0) {
        stringResource(R.string.duration_minutes_seconds, minutes, seconds)
    } else {
        stringResource(R.string.duration_seconds, seconds)
    }
}
