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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.capture.BitmapFrame
import io.github.surpdeh.sheepcounter.capture.VideoFileFrameSource
import io.github.surpdeh.sheepcounter.counting.Pace

/**
 * Shows a video file in place of the camera. Only debug builds have it.
 *
 * Start it with `scripts/replay-on-device.sh`. Intent extras: `clip` is a file name in the
 * app's private files folder, and `fast` turns off real-time pacing.
 */
class ReplayActivity : ComponentActivity() {
    private var frame by mutableStateOf<BitmapFrame?>(null)
    private var status by mutableStateOf("")
    private var source: VideoFileFrameSource? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                ReplayScreen(frame, status)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val name = intent.getStringExtra("clip").orEmpty()
        val pace = if (intent.getBooleanExtra("fast", false)) Pace.AS_FAST_AS_POSSIBLE else Pace.REAL_TIME
        var frames = 0
        source = VideoFileFrameSource(filesDir.resolve(name), pace) { error ->
            report(if (error == null) "Replay of $name finished: $frames frames" else "Replay of $name failed: $error")
        }.also { source ->
            source.start {
                frames++
                frame = it
                status = "$name  frame $frames  %.2f s".format(it.time.nanos / 1e9)
            }
        }
    }

    override fun onStop() {
        source?.stop()
        source = null
        super.onStop()
    }

    private fun report(message: String) {
        status = message
        Log.i("Replay", message)
    }
}

@Composable
private fun ReplayScreen(frame: BitmapFrame?, status: String) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center) {
            if (frame != null) {
                Image(
                    bitmap = frame.bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                text = status,
                modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp),
            )
        }
    }
}
