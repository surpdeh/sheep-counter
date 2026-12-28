package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.surpdeh.sheepcounter.app.R
import io.github.surpdeh.sheepcounter.app.Reset
import io.github.surpdeh.sheepcounter.counting.Tally
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Duration

sealed interface CameraState {
    /** [travelDegrees] is the direction of travel, clockwise from right, or null until it is known. */
    data class Live(val objects: List<ObjectMark> = emptyList(), val travelDegrees: Float? = null) : CameraState

    data object PermissionRefused : CameraState

    data object Unavailable : CameraState
}

data class CountingUiState(
    val camera: CameraState,
    val tally: Tally,
    /** Length of the recording in progress, or null when not recording. */
    val recording: Duration? = null,
    val hasVideoForFeedback: Boolean = false,
    /** A short confirmation, such as "Saved 47". */
    val message: String? = null,
    /** The last reset, while it can be undone. */
    val undoableReset: Reset? = null,
    val vibrates: Boolean = false,
    /** Shown to testers only. */
    val speed: DetectionSpeed? = null,
)

/** How well the phone keeps up with the camera. */
data class DetectionSpeed(
    val framesPerSecond: Float,
    val detectionMillis: Int,
    val processor: String,
    val heat: Heat = Heat.None,
)

/** Android's thermal states, in the order of its status numbers. */
enum class Heat(internal val label: Int) {
    None(R.string.heat_none),
    Light(R.string.heat_light),
    Moderate(R.string.heat_moderate),
    Severe(R.string.heat_severe),
    Critical(R.string.heat_critical),
    Emergency(R.string.heat_emergency),
    Shutdown(R.string.heat_shutdown),
    ;

    companion object {
        fun of(thermalStatus: Int) = entries[thermalStatus]
    }
}

data class CountingActions(
    val onSave: () -> Unit = {},
    val onShowTallies: () -> Unit = {},
    val onToggleRecording: () -> Unit = {},
    val onFeedback: () -> Unit = {},
    val onAddOne: () -> Unit = {},
    val onSubtractOne: () -> Unit = {},
    val onReset: () -> Unit = {},
    val onUndoReset: () -> Unit = {},
    /** The time to undo the reset is over. */
    val onUndoExpired: () -> Unit = {},
    val onToggleVibration: () -> Unit = {},
    val onAllowCamera: () -> Unit = {},
    val onRetryCamera: () -> Unit = {},
)

/** The screen the app opens to. [cameraPreview] fills the area that object boxes are measured against. */
@Composable
fun CountingScreen(state: CountingUiState, actions: CountingActions, cameraPreview: @Composable () -> Unit) {
    if (state.undoableReset != null) UndoTimeout(state.undoableReset, actions.onUndoExpired)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints {
            if (maxWidth > maxHeight) {
                Row {
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        CameraArea(state.camera, cameraPreview)
                        Column {
                            CameraStatus(
                                state,
                                actions,
                                Modifier.weight(1f).windowInsetsPadding(safeSides(WindowInsetsSides.Start + WindowInsetsSides.Top)),
                            )
                            TallyPanel(
                                state.tally,
                                actions,
                                isStacked = false,
                                Modifier
                                    .background(MaterialTheme.colorScheme.background, RoundedCornerShape(topEnd = 12.dp))
                                    .windowInsetsPadding(safeSides(WindowInsetsSides.Start + WindowInsetsSides.Bottom))
                                    .widthIn(min = 400.dp)
                                    .width(IntrinsicSize.Max),
                            )
                        }
                        VibrationToggle(state, actions, Modifier.windowInsetsPadding(safeSides(WindowInsetsSides.Bottom)))
                    }
                    ControlColumn(state, actions)
                }
            } else {
                Column {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        CameraArea(state.camera, cameraPreview)
                        CameraStatus(
                            state,
                            actions,
                            Modifier.windowInsetsPadding(safeSides(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
                        )
                        VibrationToggle(state, actions, Modifier.windowInsetsPadding(safeSides(WindowInsetsSides.End)))
                    }
                    TallyPanel(
                        state.tally,
                        actions,
                        isStacked = isLargeText(),
                        Modifier.windowInsetsPadding(safeSides(WindowInsetsSides.Horizontal)).fillMaxWidth(),
                    )
                    ControlGrid(state, actions)
                }
            }
        }
    }
}

@Composable
private fun UndoTimeout(reset: Reset, onExpired: () -> Unit) {
    val accessibility = LocalAccessibilityManager.current
    val currentOnExpired by rememberUpdatedState(onExpired)
    LaunchedEffect(reset) {
        val millis = 8_000L
        delay(accessibility?.calculateRecommendedTimeoutMillis(millis, containsText = true, containsControls = true) ?: millis)
        currentOnExpired()
    }
}

@Composable
private fun safeSides(sides: WindowInsetsSides) = WindowInsets.safeDrawing.only(sides)

@Composable
private fun BoxScope.CameraArea(camera: CameraState, preview: @Composable () -> Unit) {
    if (camera is CameraState.Live) {
        Box(Modifier.matchParentSize()) {
            preview()
            CountingOverlay(camera.objects, camera.travelDegrees)
        }
    }
}

@Composable
private fun CameraStatus(state: CountingUiState, actions: CountingActions, modifier: Modifier) {
    Column(modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.camera is CameraState.Live) {
            Row {
                Box(Modifier.weight(1f)) {
                    if (state.recording != null) RecordingChip(state.recording)
                }
                // Starts just right of the counting line, which runs down the middle.
                Column(Modifier.weight(1f).padding(start = 10.dp), Arrangement.spacedBy(6.dp)) {
                    TravelChip(state.camera.travelDegrees)
                    if (state.tally.counted < 0) {
                        Chip(stringResource(R.string.more_went_back), SignalColors.Chip, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (state.message != null) Message(state.message)
        if (state.undoableReset != null) UndoNotice(state.undoableReset, actions.onUndoReset)
        if (state.speed != null) SpeedChip(state.speed)
        when (state.camera) {
            is CameraState.Live -> Unit
            CameraState.PermissionRefused -> CameraNotice(
                title = stringResource(R.string.camera_permission_title),
                body = stringResource(R.string.camera_permission_body),
                action = stringResource(R.string.camera_permission_action),
                onAction = actions.onAllowCamera,
            )
            CameraState.Unavailable -> CameraNotice(
                title = stringResource(R.string.camera_unavailable_title),
                body = stringResource(R.string.camera_unavailable_body),
                action = stringResource(R.string.camera_unavailable_action),
                onAction = actions.onRetryCamera,
            )
        }
    }
}

@Composable
private fun CameraNotice(title: String, body: String, action: String, onAction: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            body,
            Modifier.widthIn(max = 560.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        PrimaryButton(action, onAction)
    }
}

@Composable
private fun Chip(
    text: String,
    background: Color,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    style: TextStyle = MaterialTheme.typography.labelMedium,
    icon: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.background(background, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f, fill = false), color = color, style = style)
        icon?.invoke()
    }
}

@Composable
private fun RecordingChip(elapsed: Duration) {
    val time = elapsed.toComponents { minutes, seconds, _ -> "$minutes:${seconds.toString().padStart(2, '0')}" }
    Chip(stringResource(R.string.recording_time, time), SignalColors.RecordingChip)
}

/** Clockwise from right, 45 degrees apart. */
private val TravelNames = listOf(
    R.string.moving_right,
    R.string.moving_down_right,
    R.string.moving_down,
    R.string.moving_down_left,
    R.string.moving_left,
    R.string.moving_up_left,
    R.string.moving_up,
    R.string.moving_up_right,
)

@Composable
private fun TravelChip(travelDegrees: Float?) {
    val style = MaterialTheme.typography.bodySmall
    if (travelDegrees == null) {
        Chip(stringResource(R.string.waiting_for_movement), SignalColors.Chip, style = style)
        return
    }
    val name = TravelNames[(travelDegrees / 45).roundToInt().mod(TravelNames.size)]
    Chip(stringResource(name), SignalColors.Chip, style = style) {
        Icon(
            painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            Modifier.size(16.dp).rotate(travelDegrees),
            tint = Color.White,
        )
    }
}

@Composable
private fun SpeedChip(speed: DetectionSpeed) {
    val text = stringResource(
        R.string.detection_speed,
        speed.framesPerSecond.roundToInt(),
        speed.detectionMillis,
        speed.processor,
        stringResource(speed.heat.label),
    )
    Chip(text, SignalColors.Chip, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Message(text: String) {
    Chip(
        text,
        background = MaterialTheme.colorScheme.primary,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.onPrimary,
        style = MaterialTheme.typography.titleSmall,
    )
}

@Composable
private fun UndoNotice(reset: Reset, onUndo: () -> Unit) {
    Row(
        Modifier
            .background(MaterialTheme.colorScheme.primary, ControlShape)
            .padding(start = 14.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.reset_from, formatCount(reset.from.total)),
            Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        SecondaryButton(stringResource(R.string.undo), onUndo)
    }
}

@Composable
private fun BoxScope.VibrationToggle(state: CountingUiState, actions: CountingActions, modifier: Modifier) {
    if (state.camera !is CameraState.Live) return
    val description = stringResource(R.string.vibrate_on_count)
    Box(
        Modifier
            .align(Alignment.BottomEnd)
            .then(modifier)
            .padding(8.dp)
            .size(48.dp)
            .background(if (state.vibrates) MaterialTheme.colorScheme.primary else SignalColors.Chip, ControlShape)
            .toggleable(state.vibrates, role = Role.Switch) { actions.onToggleVibration() }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(if (state.vibrates) R.drawable.ic_vibration_on else R.drawable.ic_vibration_off),
            contentDescription = null,
            tint = if (state.vibrates) MaterialTheme.colorScheme.onPrimary else Color.White,
        )
    }
}

@Composable
private fun TallyPanel(tally: Tally, actions: CountingActions, isStacked: Boolean, modifier: Modifier) {
    val spacing = Arrangement.spacedBy(10.dp)
    if (isStacked) {
        Column(modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = spacing) {
            TallyTotal(tally)
            Row(horizontalArrangement = spacing) { TallyButtons(actions) }
        }
    } else {
        Row(
            modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = spacing,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TallyTotal(tally, Modifier.weight(1f))
            TallyButtons(actions)
        }
    }
}

@Composable
private fun TallyTotal(tally: Tally, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.displayLarge
    Column(modifier) {
        Text(
            formatCount(tally.total),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = style,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 32.sp, maxFontSize = style.fontSize),
        )
        Text(
            if (tally.correction == 0) {
                stringResource(R.string.objects_counted)
            } else {
                stringResource(R.string.corrected, formatCorrection(tally.correction))
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun RowScope.TallyButtons(actions: CountingActions) {
    val step = Modifier.widthIn(min = 52.dp)
    val stepStyle = MaterialTheme.typography.titleMedium
    SecondaryButton(
        stringResource(R.string.subtract_one),
        actions.onSubtractOne,
        step,
        description = stringResource(R.string.subtract_one_description),
        style = stepStyle,
    )
    SecondaryButton(
        stringResource(R.string.add_one),
        actions.onAddOne,
        step,
        description = stringResource(R.string.add_one_description),
        style = stepStyle,
    )
    SecondaryButton(stringResource(R.string.reset), actions.onReset)
}

private class Control(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean,
    val colors: ButtonColors,
    val icon: @Composable () -> Unit,
)

@Composable
private fun controls(state: CountingUiState, actions: CountingActions): List<Control> {
    val isRecording = state.recording != null
    val canRecord = isRecording || state.camera is CameraState.Live
    val plain = secondaryButtonColors()
    return listOf(
        Control(
            stringResource(R.string.save_tally),
            actions.onSave,
            enabled = true,
            ButtonDefaults.buttonColors(),
        ) { ControlIcon(R.drawable.ic_save) },
        Control(
            stringResource(R.string.tallies),
            actions.onShowTallies,
            enabled = true,
            plain,
        ) { ControlIcon(R.drawable.ic_tallies) },
        Control(
            stringResource(if (isRecording) R.string.stop_recording else R.string.record),
            actions.onToggleRecording,
            enabled = canRecord,
            if (isRecording) secondaryButtonColors(SignalColors.RecordingButton) else plain,
        ) { RecordDot(if (isRecording) RoundedCornerShape(3.dp) else CircleShape, canRecord) },
        Control(
            stringResource(R.string.feedback),
            actions.onFeedback,
            enabled = state.hasVideoForFeedback,
            plain,
        ) { ControlIcon(R.drawable.ic_feedback) },
    )
}

@Composable
private fun ControlIcon(drawable: Int) = Icon(painterResource(drawable), contentDescription = null)

@Composable
private fun RecordDot(shape: Shape, enabled: Boolean) =
    Box(Modifier.size(20.dp).alpha(if (enabled) 1f else .5f).background(SignalColors.RecordDot, shape))

@Composable
private fun ControlColumn(state: CountingUiState, actions: CountingActions) {
    Column(
        Modifier
            .windowInsetsPadding(safeSides(WindowInsetsSides.End + WindowInsetsSides.Vertical))
            .padding(8.dp)
            .fillMaxHeight()
            .widthIn(min = 88.dp)
            .width(IntrinsicSize.Min),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        controls(state, actions).forEach { ControlButton(it, Modifier.weight(1f).fillMaxWidth()) }
    }
}

@Composable
private fun ControlGrid(state: CountingUiState, actions: CountingActions) {
    val perRow = if (isLargeText()) 2 else 4
    Column(
        Modifier
            .windowInsetsPadding(safeSides(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        controls(state, actions).chunked(perRow).forEach { row ->
            Row(Modifier.heightIn(min = 88.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                row.forEach { ControlButton(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

@Composable
private fun ControlButton(control: Control, modifier: Modifier) {
    Button(
        onClick = control.onClick,
        modifier = modifier,
        enabled = control.enabled,
        shape = ControlShape,
        colors = control.colors,
        border = controlBorder(),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // At large text sizes the label needs the icon's room.
            if (!isLargeText()) control.icon()
            Text(control.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}
