package io.github.surpdeh.sheepcounter.app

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
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.surpdeh.sheepcounter.app.ui.CameraState
import io.github.surpdeh.sheepcounter.app.ui.CountingActions
import io.github.surpdeh.sheepcounter.app.ui.CountingScreen
import io.github.surpdeh.sheepcounter.app.ui.CountingUiState
import io.github.surpdeh.sheepcounter.capture.CameraHealth
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import io.github.surpdeh.sheepcounter.counting.Tally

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
    val camera = remember { LiveCamera(context.applicationContext) }
    var health by remember { mutableStateOf(CameraHealth.Working) }
    var attempt by remember { mutableIntStateOf(0) }
    var tally by rememberSaveable(stateSaver = TallySaver) { mutableStateOf(Tally()) }

    if (permission.isGranted) {
        LaunchedEffect(lifecycleOwner, attempt) {
            camera.run(lifecycleOwner).collect { health = it }
        }
    }
    val cameraState = when {
        !permission.isGranted -> CameraState.PermissionRefused
        health == CameraHealth.Unavailable -> CameraState.Unavailable
        else -> CameraState.Live()
    }
    val actions = CountingActions(
        onAddOne = { tally = tally.copy(correction = tally.correction + 1) },
        onSubtractOne = { tally = tally.copy(correction = tally.correction - 1) },
        onReset = { tally = Tally() },
        onAllowCamera = permission.request,
        onRetryCamera = { attempt++ },
    )
    CountingScreen(CountingUiState(cameraState, tally), actions) {
        AndroidView(
            factory = { camera.attachView(it).apply { keepScreenOn = true } },
            modifier = Modifier.fillMaxSize(),
            onRelease = camera::detachView,
        )
    }
}
