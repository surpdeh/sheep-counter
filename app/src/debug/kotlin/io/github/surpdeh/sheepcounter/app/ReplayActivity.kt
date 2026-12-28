package io.github.surpdeh.sheepcounter.app

import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.ui.CountingOverlay
import io.github.surpdeh.sheepcounter.app.ui.ObjectMark
import io.github.surpdeh.sheepcounter.app.ui.SheepCounterTheme
import io.github.surpdeh.sheepcounter.capture.BitmapFrame
import io.github.surpdeh.sheepcounter.capture.VideoFileFrameSource
import io.github.surpdeh.sheepcounter.counting.CountedFrame
import io.github.surpdeh.sheepcounter.counting.CountingEngine
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.detect.YoloDetector

/**
 * Counts a video file in place of the camera. It shows a numbered box around each object, the counting line and the tally.
 * Only debug builds have it.
 *
 * Start it with `scripts/replay-on-device.sh`. Intent extras: `clip` is a file name in the
 * app's private files folder, and `fast` turns off real-time pacing.
 */
class ReplayActivity : ComponentActivity() {
    private var frame by mutableStateOf<BitmapFrame?>(null)
    private var count by mutableStateOf<CountedFrame?>(null)
    private var status by mutableStateOf("")
    private var detector: YoloDetector? = null
    private var source: VideoFileFrameSource? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent {
            SheepCounterTheme {
                ReplayScreen(frame, count, status)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val name = intent.getStringExtra("clip").orEmpty()
        val pace = if (intent.getBooleanExtra("fast", false)) Pace.AS_FAST_AS_POSSIBLE else Pace.REAL_TIME
        count = null
        var frames = 0
        val labels = sortedSetOf<String>()
        var tracks = 0
        val engine = CountingEngine()
        source = VideoFileFrameSource(filesDir.resolve(name), pace) { error ->
            val found = labels.joinToString().ifEmpty { "nothing" }
            report(if (error == null) "Replay of $name finished: $frames frames, found $found, $tracks tracks, tally ${count?.tally ?: 0}" else "Replay of $name failed: $error")
        }.also { source ->
            source.start {
                val open = detector ?: YoloDetector.open(this).also { opened -> detector = opened }
                val counted = engine.update(it, open.detect(it))
                val seen = counted.tracks.filterNot { track -> track.isHidden }
                seen.mapTo(labels) { track -> track.label }
                tracks = maxOf(tracks, seen.maxOfOrNull { track -> track.id } ?: 0)
                count = counted
                frames++
                frame = it
                status = "Tally ${counted.tally}  $name  frame $frames  %.2f s".format(it.time.nanos / 1e9)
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
private fun ReplayScreen(frame: BitmapFrame?, count: CountedFrame?, status: String) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center) {
            if (frame != null) {
                Box(Modifier.aspectRatio(frame.width.toFloat() / frame.height)) {
                    Image(frame.bitmap.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize())
                    CountingOverlay(count?.marks().orEmpty(), count?.travelDegrees)
                }
            }
            Text(
                text = status,
                modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp),
            )
        }
    }
}

private fun CountedFrame.marks(): List<ObjectMark> = tracks.mapNotNull { track ->
    track.seenBox?.let { track.mark(it, isNumbered = true).copy(isCounted = track.id in countedTracks) }
}
