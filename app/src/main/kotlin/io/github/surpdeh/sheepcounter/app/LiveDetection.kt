package io.github.surpdeh.sheepcounter.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import io.github.surpdeh.sheepcounter.app.ui.DetectionSpeed
import io.github.surpdeh.sheepcounter.capture.CameraFrame
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.detect.YoloDetector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/** What the detector found in one camera frame. */
class DetectedFrame(val frame: CameraFrame, val detections: List<Detection>, val speed: DetectionSpeed)

/** The camera and the detector that reads its frames. Both outlive a rotation, because a model is slow to load. */
class LiveDetection(application: Application) : AndroidViewModel(application) {
    private val worker = Executors.newSingleThreadExecutor()

    /** Only [worker] touches this. */
    private var detector: YoloDetector? = null

    private val newest = MutableStateFlow<DetectedFrame?>(null)
    val latest: StateFlow<DetectedFrame?> = newest.asStateFlow()

    val camera = LiveCamera(application, worker).also { camera ->
        val rate = FrameRate()
        camera.start { frame ->
            val detector = detector ?: YoloDetector.open(application).also { detector = it }
            val detections = detector.detect(frame)
            val speed = DetectionSpeed(
                framesPerSecond = rate.add(frame.time),
                detectionMillis = (detector.time.totalNanos / 1_000_000).toInt(),
                processor = detector.processor.name,
            )
            newest.value = DetectedFrame(frame, detections, speed)
        }
    }

    /** Forgets the last frame, so that old boxes do not lie over a new picture. */
    fun clear() {
        newest.value = null
    }

    override fun onCleared() {
        camera.stop()
        worker.execute { detector?.close() }
        worker.shutdown()
    }
}
