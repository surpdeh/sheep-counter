package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.surpdeh.sheepcounter.app.R
import io.github.surpdeh.sheepcounter.app.Reset
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Tally
import kotlin.time.Duration.Companion.seconds

private fun sheep(left: Float, top: Float, right: Float, bottom: Float, isCounted: Boolean) =
    ObjectMark(BoundingBox(left, top, right, bottom), "sheep", isCounted)

private val MovingRight = CameraState.Live(
    objects = listOf(
        sheep(.02f, .30f, .18f, .52f, isCounted = false),
        sheep(.20f, .33f, .37f, .56f, isCounted = false),
        sheep(.39f, .31f, .55f, .59f, isCounted = false),
        sheep(.57f, .34f, .72f, .60f, isCounted = true),
        sheep(.74f, .31f, .86f, .52f, isCounted = true),
        sheep(.88f, .33f, .98f, .50f, isCounted = true),
    ),
    travelDegrees = 0f,
)

private val MovingDownLeft = CameraState.Live(
    objects = listOf(
        sheep(.72f, .27f, .88f, .47f, isCounted = false),
        sheep(.50f, .34f, .66f, .56f, isCounted = false),
        sheep(.26f, .44f, .42f, .66f, isCounted = true),
        sheep(.04f, .48f, .20f, .70f, isCounted = true),
    ),
    travelDegrees = 150f,
)

private val CountingFortySeven = CountingUiState(camera = MovingRight, tally = Tally(47))

private val SavedTallies = listOf(
    SavedTallyRow(4, "Today, 3:12 pm", Tally(101, 1)),
    SavedTallyRow(3, "Today, 2:40 pm", Tally(88)),
    SavedTallyRow(2, "Fri 25 Dec, 7:55 am", Tally(216, -2)),
    SavedTallyRow(1, "Wed 23 Dec, 5:20 pm", Tally(97)),
)

/** Every state of every screen. The previews and the screenshot tests both run over this list. */
enum class SampleScreen(internal val content: @Composable () -> Unit) {
    Counting({ SampleCounting(CountingFortySeven) }),
    CountingEmpty({ SampleCounting(CountingUiState(CameraState.Live(), Tally())) }),
    CountingTurnedLine({ SampleCounting(CountingFortySeven.copy(camera = MovingDownLeft)) }),
    CountingRecording({
        SampleCounting(CountingFortySeven.copy(tally = Tally(1286, -2), recording = 754.seconds, hasVideoForFeedback = true))
    }),
    CountingRecordingEnded({
        SampleCounting(CountingFortySeven.copy(message = stringResource(R.string.recording_saved_storage_full), hasVideoForFeedback = true))
    }),
    CountingMessage({
        SampleCounting(CountingFortySeven.copy(tally = Tally(), message = "Saved 47", hasVideoForFeedback = true))
    }),
    CountingUndo({
        SampleCounting(
            CountingUiState(CameraState.Live(MovingRight.objects.map { it.copy(isCounted = false) }), Tally(), undoableReset = Reset(Tally(1286, -2))),
        )
    }),
    CountingBelowZero({
        SampleCounting(CountingFortySeven.copy(tally = Tally(-31), undoableReset = Reset(Tally(47))))
    }),
    CountingSpeed({
        SampleCounting(CountingFortySeven.copy(speed = DetectionSpeed(24.4f, 38, "GPU", Heat.Light)))
    }),
    CameraPermissionRefused({ SampleCounting(CountingUiState(CameraState.PermissionRefused, Tally())) }),
    CameraUnavailable({ SampleCounting(CountingUiState(CameraState.Unavailable, Tally(47))) }),
    Tallies({ SampleTallies(TalliesUiState(SavedTallies)) }),
    TalliesUndo({
        SampleTallies(TalliesUiState(SavedTallies.map { if (it.id == 3L) it.copy(tally = Tally(-14, 2)) else it }, deleted = Tally(1286, -2)))
    }),
    TalliesEmpty({ SampleTallies(TalliesUiState(emptyList())) }),
    Feedback({
        SampleFeedback(
            FeedbackUiState.Editing(
                comment = "Two sheep went through together and it added one.",
                video = FeedbackVideo("Today, 3:46 pm", 72.seconds, counted = 47),
            ),
        )
    }),
    FeedbackQueued({ SampleFeedback(FeedbackUiState.Queued) }),
}

@Composable
private fun SampleCounting(state: CountingUiState) {
    val objects = (state.camera as? CameraState.Live)?.objects.orEmpty()
    CountingScreen(state, CountingActions()) { SampleScene(objects.map { it.box }) }
}

@Composable
private fun SampleTallies(state: TalliesUiState) {
    TalliesScreen(state, onDelete = {}, onUndoDelete = {}, onBack = {})
}

@Composable
private fun SampleFeedback(state: FeedbackUiState) {
    FeedbackScreen(state, onCommentChange = {}, onSend = {}, onBack = {})
}
