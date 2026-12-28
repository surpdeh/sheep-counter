package io.github.surpdeh.sheepcounter.app

import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import io.github.surpdeh.sheepcounter.app.ui.CameraState
import io.github.surpdeh.sheepcounter.app.ui.CountingScreen
import io.github.surpdeh.sheepcounter.app.ui.CountingUiState
import io.github.surpdeh.sheepcounter.app.ui.SheepCounterTheme
import io.github.surpdeh.sheepcounter.capture.BitmapFrame
import io.github.surpdeh.sheepcounter.capture.VideoFileFrameSource
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.detect.YoloDetector

/**
 * The counting screen with a video file in place of the camera. Its boxes are numbered. Only debug builds have it.
 *
 * Start it with `scripts/replay-on-device.sh`. Intent extras: `clip` is a file name in the
 * app's private files folder, and `fast` turns off real-time pacing.
 */
class ReplayActivity : ComponentActivity() {
    private var count by mutableStateOf(LiveCount<BitmapFrame>())
    private var status by mutableStateOf<String?>(null)
    private val vibration by lazy { CountVibration(this) }
    private var detector: YoloDetector? = null
    private var source: VideoFileFrameSource? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent {
            SheepCounterTheme {
                ReplayScreen(count, vibration, status)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val name = intent.getStringExtra("clip").orEmpty()
        val pace = if (intent.getBooleanExtra("fast", false)) Pace.AS_FAST_AS_POSSIBLE else Pace.REAL_TIME
        val count = LiveCount<BitmapFrame>().also { count = it }
        status = null
        var frames = 0
        val labels = sortedSetOf<String>()
        var tracks = 0
        source = VideoFileFrameSource(filesDir.resolve(name), pace) { error ->
            val found = labels.joinToString().ifEmpty { "nothing" }
            val tally = count.state.value.tally.counted
            report(if (error == null) "Replay of $name finished: $frames frames, found $found, $tracks tracks, tally $tally" else "Replay of $name failed: $error")
        }.also { source ->
            source.start {
                val open = detector ?: YoloDetector.open(this).also { opened -> detector = opened }
                val counted = count.update(it, open.detect(it))
                vibration.follow(counted)
                val seen = counted.tracks.filterNot { track -> track.isHidden }
                seen.mapTo(labels) { track -> track.label }
                tracks = maxOf(tracks, seen.maxOfOrNull { track -> track.id } ?: 0)
                frames++
            }
        }
    }

    override fun onStop() {
        source?.stop()
        source = null
        detector?.close()
        detector = null
        super.onStop()
    }

    private fun report(message: String) {
        status = message
        Log.i("Replay", message)
    }
}

@Composable
private fun ReplayScreen(count: LiveCount<BitmapFrame>, vibration: CountVibration, status: String?) {
    val state by count.state.collectAsState()
    val vibrates by vibration.isOn.collectAsState()
    var area by remember { mutableStateOf(IntSize.Zero) }
    val objects = state.marks(isNumbered = true) { frame, box -> box.inside(frame, area) }
    CountingScreen(
        CountingUiState(
            CameraState.Live(objects, state.count.travelDegrees),
            state.tally,
            message = status,
            undoableReset = state.reset,
            vibrates = vibrates,
        ),
        countingActions(count, vibration),
    ) {
        Box(Modifier.fillMaxSize().onSizeChanged { area = it }) {
            state.frame?.let { Image(it.bitmap.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize()) }
        }
    }
}

/** Moves a box from fractions of a frame to fractions of the [area] that shows the whole frame in its middle. */
private fun BoundingBox.inside(frame: Frame, area: IntSize): BoundingBox? {
    if (area == IntSize.Zero) return null
    val scale = minOf(area.width.toFloat() / frame.width, area.height.toFloat() / frame.height)
    val width = frame.width * scale / area.width
    val height = frame.height * scale / area.height
    fun x(at: Float) = .5f + (at - .5f) * width
    fun y(at: Float) = .5f + (at - .5f) * height
    return BoundingBox(x(left), y(top), x(right), y(bottom))
}
