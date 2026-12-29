package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R
import kotlin.time.Duration

/** [recordedAt] is ready to show, such as "Today, 3:46 pm". */
data class FeedbackVideo(val recordedAt: String, val length: Duration, val counted: Int)

sealed interface FeedbackUiState {
    data class Editing(val comment: String, val video: FeedbackVideo) : FeedbackUiState

    /** Waiting to upload. */
    data object Queued : FeedbackUiState
}

@Composable
fun FeedbackScreen(
    state: FeedbackUiState,
    onCommentChange: (String) -> Unit,
    onSend: () -> Unit,
    onBack: () -> Unit,
) {
    when (state) {
        is FeedbackUiState.Editing -> Page(stringResource(R.string.send_feedback), onBack) { isWide ->
            item {
                if (isWide) {
                    Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(24.dp)) {
                        Comment(state.comment, onCommentChange, Modifier.weight(8f))
                        Video(state.video, onSend, Modifier.weight(7f))
                    }
                } else {
                    Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(14.dp)) {
                        Comment(state.comment, onCommentChange)
                        Video(state.video, onSend)
                    }
                }
            }
        }
        FeedbackUiState.Queued -> Page(stringResource(R.string.feedback_queued), onBack) {
            item {
                Text(
                    stringResource(R.string.feedback_queued_body),
                    Modifier.padding(top = 18.dp).widthIn(max = 520.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun Comment(comment: String, onCommentChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val question = stringResource(R.string.feedback_question)
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        Text(question, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = comment,
            onValueChange = onCommentChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .semantics { contentDescription = question },
            textStyle = MaterialTheme.typography.bodyMedium,
            shape = RoundedCornerShape(8.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        )
        Note(stringResource(R.string.feedback_public_note))
    }
}

@Composable
private fun Video(video: FeedbackVideo, onSend: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.feedback_video), style = MaterialTheme.typography.titleSmall)
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp))
                .padding(12.dp),
        ) {
            Text(video.recordedAt, style = MaterialTheme.typography.titleSmall)
            Note(
                stringResource(
                    R.string.feedback_video_detail,
                    formatLength(video.length),
                    formatCount(video.counted),
                ),
            )
        }
        Note(stringResource(R.string.feedback_video_private))
        PrimaryButton(stringResource(R.string.send_feedback), onSend, Modifier.padding(top = 6.dp).fillMaxWidth())
    }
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
