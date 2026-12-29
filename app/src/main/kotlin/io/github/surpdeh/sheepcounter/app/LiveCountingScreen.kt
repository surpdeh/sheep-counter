package io.github.surpdeh.sheepcounter.app

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.surpdeh.sheepcounter.app.ui.CameraState
import io.github.surpdeh.sheepcounter.app.ui.CountingActions
import io.github.surpdeh.sheepcounter.app.ui.CountingScreen
import io.github.surpdeh.sheepcounter.app.ui.CountingUiState
import io.github.surpdeh.sheepcounter.app.ui.DetectionSpeed
import io.github.surpdeh.sheepcounter.app.ui.Heat
import io.github.surpdeh.sheepcounter.app.ui.ObjectMark
import io.github.surpdeh.sheepcounter.app.ui.Timeout
import io.github.surpdeh.sheepcounter.capture.CameraHealth
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Frame
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark

/** The counting screen with the phone's camera behind it. The camera runs only while this is shown. */
@Composable
internal fun LiveCountingScreen(detection: LiveDetection, message: String?, hasVideoForFeedback: Boolean, actions: CountingActions) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val permission = rememberCameraPermission()
    val camera = detection.camera
    val power = remember { context.getSystemService(PowerManager::class.java) }
    val isDebugging = remember { context.isDebuggable }
    val recorder = detection.recorder
    val recording by recorder.state.collectAsState()
    val notice = (recording as? RecordingState.Idle)?.notice
    val state by detection.count.state.collectAsState()
    val objects = remember(state) { state.marks(isDebugging, camera::boxInView) }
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
    if (notice != null) Timeout(notice, 4.seconds, hasControls = false, recorder::forgetNotice)
    (recording as? RecordingState.Running)?.let { KeepRotation() }
    val cameraState = when {
        !permission.isGranted -> CameraState.PermissionRefused
        health == CameraHealth.Unavailable -> CameraState.Unavailable
        else -> CameraState.Live(objects, state.count.travelDegrees)
    }
    CountingScreen(
        CountingUiState(
            cameraState,
            state.tally,
            recording = (recording as? RecordingState.Running)?.let { rememberElapsed(it.since) },
            hasVideoForFeedback = hasVideoForFeedback,
            message = message ?: notice?.let { stringResource(it.end.message) },
            undoableReset = state.reset,
            speed = speed,
        ),
        actions.copy(onAllowCamera = permission.request, onRetryCamera = { attempt++ }, onToggleRecording = recorder::toggle),
    ) {
        AndroidView(
            factory = { camera.attachView(it).apply { keepScreenOn = true } },
            modifier = Modifier.fillMaxSize(),
            onRelease = camera::detachView,
        )
    }
}

/** The time since [since] in whole seconds, or zero while that is null. */
@Composable
private fun rememberElapsed(since: TimeMark?): Duration {
    val elapsed by produceState(Duration.ZERO, since) {
        while (since != null) {
            value = since.elapsedNow().inWholeSeconds.seconds
            delay(value + 1.seconds - since.elapsedNow())
        }
    }
    return elapsed
}

/** A video cannot turn halfway, and turning the screen restarts the camera, which would end the video. */
@Composable
private fun KeepRotation() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { activity.requestedOrientation = before }
    }
}

private val Context.isDebuggable get() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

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
