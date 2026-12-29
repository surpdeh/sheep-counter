package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.surpdeh.sheepcounter.app.Reset
import io.github.surpdeh.sheepcounter.counting.Tally
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w384dp-h823dp-port-xhdpi")
class CountingActionsTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = CountingActions(
        onSave = { calls += "Save tally" },
        onShowTallies = { calls += "Tallies" },
        onToggleRecording = { calls += "Record" },
        onFeedback = { calls += "Feedback" },
        onAddOne = { calls += "Add one" },
        onSubtractOne = { calls += "Subtract one" },
        onReset = { calls += "Reset" },
        onUndoReset = { calls += "Undo" },
        onUndoExpired = { calls += "Undo expired" },
        onAllowCamera = { calls += "Allow camera" },
        onRetryCamera = { calls += "Try again" },
    )

    @Test
    fun eachControlRunsItsOwnAction() {
        show(CountingUiState(CameraState.Live(), Tally(), hasVideoForFeedback = true, undoableReset = Reset(Tally(47))))
        val controls = listOf("Save tally", "Tallies", "Record", "Feedback", "Add one", "Subtract one", "Reset", "Undo")
        controls.forEach { control(it).performClick() }
        assertEquals(controls, calls)
    }

    @Test
    fun feedbackWithoutAVideoTellsScreenReadersWhy() {
        var hasVideo by mutableStateOf(false)
        compose.setContent {
            SheepCounterTheme { CountingScreen(CountingUiState(CameraState.Live(), Tally(), hasVideoForFeedback = hasVideo), actions) {} }
        }
        control("Feedback").assertIsNotEnabled().assert(hasStateDescription("Record a video first"))
        hasVideo = true
        control("Feedback").assertIsEnabled().assert(!hasStateDescription("Record a video first"))
    }

    @Test
    fun refusedCameraCanBeAllowedButNotRecorded() {
        show(CountingUiState(CameraState.PermissionRefused, Tally()))
        control("Record").assertIsNotEnabled()
        control("Feedback").assertIsNotEnabled()
        control("Allow camera").performClick()
        assertEquals(listOf("Allow camera"), calls)
    }

    @Test
    fun unavailableCameraCanBeRetried() {
        show(CountingUiState(CameraState.Unavailable, Tally()))
        control("Try again").performClick()
        assertEquals(listOf("Try again"), calls)
    }

    @Test
    fun undoIsOfferedForEightSeconds() {
        compose.mainClock.autoAdvance = false
        show(CountingUiState(CameraState.Live(), Tally(), undoableReset = Reset(Tally(47))))
        compose.mainClock.advanceTimeBy(7_900)
        assertEquals(emptyList<String>(), calls)
        compose.mainClock.advanceTimeBy(200)
        assertEquals(listOf("Undo expired"), calls)
    }

    @Test
    fun negativeCountIsExplainedButNotANegativeCorrection() {
        var tally by mutableStateOf(Tally(-3, 5))
        compose.setContent { SheepCounterTheme { CountingScreen(CountingUiState(CameraState.Live(), tally), actions) {} } }
        val explanation = compose.onNodeWithText("More went back than forward")
        explanation.assertExists()
        tally = Tally(3, -5)
        explanation.assertDoesNotExist()
    }

    private fun show(state: CountingUiState) =
        compose.setContent { SheepCounterTheme { CountingScreen(state, actions) {} } }

    private fun control(name: String) =
        compose.onNode(hasClickAction() and (hasText(name) or hasContentDescription(name)))
}
