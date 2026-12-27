package io.github.surpdeh.sheepcounter.app

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import io.github.surpdeh.sheepcounter.app.ui.DetectionSpeed
import io.github.surpdeh.sheepcounter.capture.CameraFrame
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.detect.Processor
import io.github.surpdeh.sheepcounter.detect.YoloDetector
import io.github.surpdeh.sheepcounter.detect.YoloModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** What the detector found in one camera frame. */
class DetectedFrame(val frame: CameraFrame, val detections: List<Detection>, val speed: DetectionSpeed)

/** The camera and the detector that reads its frames. Both outlive a rotation, because a model is slow to load. */
class LiveDetection(application: Application) : AndroidViewModel(application) {
    /** The camera and the screen can still hand over work while the app closes, so drop that work. */
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), ThreadPoolExecutor.DiscardPolicy())

    /** Only [worker] touches this. */
    private var detector: YoloDetector? = null

    private val newest = MutableStateFlow<DetectedFrame?>(null)
    val latest: StateFlow<DetectedFrame?> = newest.asStateFlow()

    private val rate = FrameRate()

    val camera = LiveCamera(application, worker).also { camera ->
        camera.start { frame ->
            // CameraX hides an Exception that a frame causes, and carries on.
            try {
                newest.value = detect(frame)
            } catch (e: Exception) {
                newest.value = null
                recover(e)
            }
        }
    }

    private fun detect(frame: CameraFrame): DetectedFrame {
        val detector = detector ?: YoloDetector.open(getApplication()).also { detector = it }
        val detections = detector.detect(frame)
        val speed = DetectionSpeed(
            framesPerSecond = rate.add(frame.time),
            detectionMillis = (detector.time.totalNanos / 1_000_000).toInt(),
            processor = detector.processor.name,
        )
        return DetectedFrame(frame, detections, speed)
    }

    /** Moves from a GPU that stopped working to the CPU. Nothing is left to try after the CPU, so the app stops. */
    private fun recover(failure: Exception) {
        val failed = detector
        if (failed?.processor != Processor.GPU) throw Error("No processor can run the detector", failure)
        Log.w("LiveDetection", "The GPU stopped working, so the CPU takes over", failure)
        detector = null
        failed.close()
        detector = YoloDetector.open(getApplication(), YoloModel.YOLO26S, Processor.CPU)
    }

    /** Forgets the last frame, and the one in progress, so that old boxes do not lie over a new picture. */
    fun clear() = worker.execute { newest.value = null }

    override fun onCleared() {
        camera.stop()
        worker.execute { detector?.close() }
        worker.shutdown()
    }
}
