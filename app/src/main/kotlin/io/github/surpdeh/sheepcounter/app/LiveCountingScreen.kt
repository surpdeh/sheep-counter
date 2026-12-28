package io.github.surpdeh.sheepcounter.app

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Tally
import io.github.surpdeh.sheepcounter.counting.Track
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

private val TallySaver = listSaver(
    save = { listOf(it.counted, it.correction) },
    restore = { (counted, correction) -> Tally(counted, correction) },
)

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
    var objects by remember { mutableStateOf(emptyList<ObjectMark>()) }
    var speed by remember { mutableStateOf<DetectionSpeed?>(null) }
    var health by remember { mutableStateOf(CameraHealth.Working) }
    var attempt by remember { mutableIntStateOf(0) }
    var tally by rememberSaveable(stateSaver = TallySaver) { mutableStateOf(Tally()) }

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
        LaunchedEffect(detection) {
            detection.latest.collect { latest ->
                objects = latest?.let { camera.marks(it, isDebugging) }.orEmpty()
            }
        }
        if (isDebugging) {
            LaunchedEffect(detection) {
                while (true) {
                    speed = detection.latest.value?.speed?.copy(heat = Heat.of(power.currentThermalStatus))
                    delay(1.seconds)
                }
            }
        }
    }
    val cameraState = when {
        !permission.isGranted -> CameraState.PermissionRefused
        health == CameraHealth.Unavailable -> CameraState.Unavailable
        else -> CameraState.Live(objects)
    }
    val actions = CountingActions(
        onAddOne = { tally = tally.copy(correction = tally.correction + 1) },
        onSubtractOne = { tally = tally.copy(correction = tally.correction - 1) },
        onReset = { tally = Tally() },
        onAllowCamera = permission.request,
        onRetryCamera = { attempt++ },
    )
    CountingScreen(CountingUiState(cameraState, tally, speed = speed), actions) {
        AndroidView(
            factory = { camera.attachView(it).apply { keepScreenOn = true } },
            modifier = Modifier.fillMaxSize(),
            onRelease = camera::detachView,
        )
    }
}

private val Context.isDebuggable get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

/** The visible objects of a frame, placed on the view that shows the camera's picture. */
private fun LiveCamera.marks(latest: DetectedFrame, isNumbered: Boolean): List<ObjectMark> =
    latest.tracks.filterNot { it.isHidden }.mapNotNull { track ->
        boxInView(latest.frame, track.box)?.let { track.mark(it, isNumbered) }
    }

/** Numbers are for debugging, so users see only the label. */
internal fun Track.mark(box: BoundingBox, isNumbered: Boolean) =
    ObjectMark(box, if (isNumbered) "$label $id" else label, isCounted = false)
