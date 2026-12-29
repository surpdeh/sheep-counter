package io.github.surpdeh.sheepcounter.app

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.surpdeh.sheepcounter.app.ui.CountingOverlay
import io.github.surpdeh.sheepcounter.app.ui.ObjectMark
import io.github.surpdeh.sheepcounter.app.ui.SheepCounterTheme
import io.github.surpdeh.sheepcounter.capture.CameraHealth
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import io.github.surpdeh.sheepcounter.capture.VideoListener
import io.github.surpdeh.sheepcounter.counting.FrameTime
import org.json.JSONObject
import java.util.concurrent.Executors

private sealed interface Step {
    data class Ready(val note: String) : Step
    data class Running(val progress: String) : Step
    data class Finished(val file: Uri) : Step
}

/** Runs [Benchmark] on the live camera and saves the result to the Downloads folder. Only the benchmark build has it. */
class BenchmarkActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var camera: LiveCamera
    private var step by mutableStateOf<Step>(Step.Ready("Takes 20 to 35 minutes, and 500 MB of space for a while. Keep this app open, and the phone unplugged and still."))
    private var marks by mutableStateOf(emptyList<ObjectMark>())
    private var hasCamera by mutableStateOf(true)
    private var benchmark: Benchmark? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        camera = LiveCamera(applicationContext, worker)
        setContent { SheepCounterTheme { Screen() } }
    }

    private fun begin() {
        lateinit var benchmark: Benchmark
        fun show(next: () -> Unit) = runOnUiThread { if (this.benchmark === benchmark) next() }
        benchmark = Benchmark(
            this,
            onProgress = { show { step = Step.Running(it) } },
            onRecord = { start -> show { if (start) record(benchmark) else camera.stopVideo() } },
            onDone = { result ->
                val end = try {
                    Step.Finished(save(result))
                } catch (e: Exception) {
                    Step.Ready("The result could not be saved: $e")
                }
                show { step = end }
            },
        )
        this.benchmark = benchmark
        step = Step.Running("Starting")
        camera.start { frame ->
            val found = benchmark.onFrame(frame)
            show {
                marks = found.mapNotNull { camera.boxInView(frame, it.box)?.let { box -> ObjectMark(box, it.label, isCounted = false) } }
            }
        }
    }

    private fun record(benchmark: Benchmark) {
        val file = cacheDir.resolve("benchmark.mp4")
        val listener = object : VideoListener {
            override fun onStarted(firstFrame: FrameTime) = Unit

            override fun onEnded(error: Exception?) {
                file.delete()
                // Too late to matter when the run is over.
                if (!worker.isShutdown) worker.execute { benchmark.recordingFailed(error) }
            }
        }
        camera.startVideo(file, listener)
    }

    override fun onStop() {
        super.onStop()
        if (step is Step.Running) {
            camera.stop()
            camera.stopVideo()
            benchmark?.let { worker.execute(it::close) }
            benchmark = null
            marks = emptyList()
            step = Step.Ready("Stopped, because the app was closed or hidden. Tap Start to begin again.")
        }
    }

    override fun onDestroy() {
        camera.stop()
        worker.shutdown()
        super.onDestroy()
    }

    private fun save(result: JSONObject): Uri {
        val details = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "sheep-benchmark.json")
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
        }
        val file = checkNotNull(contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, details))
        checkNotNull(contentResolver.openOutputStream(file)).use { it.write(result.toString(2).toByteArray()) }
        return file
    }

    private fun share(file: Uri) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/json")
            .putExtra(Intent.EXTRA_STREAM, file)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, null))
    }

    @Composable
    private fun Screen() {
        val permission = rememberCameraPermission()
        if (permission.isGranted) LaunchedEffect(Unit) { camera.run(this@BenchmarkActivity).collect { hasCamera = it == CameraHealth.Working } }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (permission.isGranted) {
                        AndroidView(camera::attachView, Modifier.fillMaxSize(), onRelease = camera::detachView)
                        CountingOverlay(marks, travelDegrees = null)
                    }
                }
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    if (!hasCamera) Text("The camera is unavailable. Close other apps that use it, then open this app again.")
                    if (permission.isGranted) Controls(step) else Button(permission.request) { Text("Allow camera") }
                }
            }
        }
    }

    @Composable
    private fun Controls(step: Step) = when (step) {
        is Step.Ready -> {
            Text(step.note)
            Button(::begin) { Text("Start") }
        }
        is Step.Running -> Text(step.progress)
        is Step.Finished -> {
            Text("Finished. The result is in Downloads as sheep-benchmark.json.")
            Button({ share(step.file) }) { Text("Share the result") }
        }
    }
}
