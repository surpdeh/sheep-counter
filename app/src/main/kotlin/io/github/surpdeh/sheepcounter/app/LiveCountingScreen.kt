package io.github.surpdeh.sheepcounter.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.surpdeh.sheepcounter.app.ui.CameraState
import io.github.surpdeh.sheepcounter.app.ui.CountingActions
import io.github.surpdeh.sheepcounter.app.ui.CountingScreen
import io.github.surpdeh.sheepcounter.app.ui.CountingUiState
import io.github.surpdeh.sheepcounter.app.ui.DetectionSpeed
import io.github.surpdeh.sheepcounter.app.ui.Heat
import io.github.surpdeh.sheepcounter.app.ui.ObjectMark
import io.github.surpdeh.sheepcounter.capture.CameraHealth
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Frame
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/** The counting screen with the phone's camera behind it. */
@Composable
fun LiveCountingScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val permission = rememberCameraPermission()
    val detection = viewModel<LiveDetection>()
    val camera = detection.camera
    val power = remember { context.getSystemService(PowerManager::class.java) }
    val isDebugging = remember { context.isDebuggable }
    val state by detection.count.state.collectAsState()
    val objects = remember(state) { state.marks(isDebugging, camera::boxInView) }
    val vibrates by detection.vibration.isOn.collectAsState()
    var speed by remember { mutableStateOf<DetectionSpeed?>(null) }
    var health by remember { mutableStateOf(CameraHealth.Working) }
    var attempt by remember { mutableIntStateOf(0) }

    if (permission.isGranted) {
        LaunchedEffect(lifecycleOwner, attempt) {
            camera.run(lifecycleOwner).collect {
                health = it
                if (it == CameraHealth.Unavailable) detection.clear()
            }
        }
        LifecycleStartEffect(detection) {
            onStopOrDispose { detection.clear() }
        }
        if (isDebugging) {
            LaunchedEffect(detection) {
                while (true) {
                    speed = detection.speed?.copy(heat = Heat.of(power.currentThermalStatus))
                    delay(1.seconds)
                }
            }
        }
    }
    val cameraState = when {
        !permission.isGranted -> CameraState.PermissionRefused
        health == CameraHealth.Unavailable -> CameraState.Unavailable
        else -> CameraState.Live(objects, state.count.travelDegrees)
    }
    val actions = countingActions(detection.count, detection.vibration).copy(
        onAllowCamera = permission.request,
        onRetryCamera = { attempt++ },
    )
    CountingScreen(
        CountingUiState(cameraState, state.tally, undoableReset = state.reset, vibrates = vibrates, speed = speed),
        actions,
    ) {
        AndroidView(
            factory = { camera.attachView(it).apply { keepScreenOn = true } },
            modifier = Modifier.fillMaxSize(),
            onRelease = camera::detachView,
        )
    }
}

private val Context.isDebuggable get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

internal fun countingActions(count: LiveCount<*>, vibration: CountVibration) = CountingActions(
    onAddOne = { count.correct(1) },
    onSubtractOne = { count.correct(-1) },
    onReset = count::reset,
    onUndoReset = count::undoReset,
    onUndoExpired = count::forgetReset,
    onToggleVibration = vibration::toggle,
)

/**
 * The objects in view, placed by [place] on the view that shows the picture. It returns null for a box outside that view.
 * Numbers are for debugging, so users see only the label.
 */
internal fun <F : Frame> CountState<F>.marks(isNumbered: Boolean, place: (F, BoundingBox) -> BoundingBox?): List<ObjectMark> {
    val frame = frame ?: return emptyList()
    return count.tracks.mapNotNull { track ->
        val box = track.seenBox?.let { place(frame, it) } ?: return@mapNotNull null
        ObjectMark(box, if (isNumbered) "${track.label} ${track.id}" else track.label, track.id in count.countedTracks)
    }
}
