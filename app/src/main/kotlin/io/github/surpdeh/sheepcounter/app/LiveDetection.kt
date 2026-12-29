package io.github.surpdeh.sheepcounter.app

import android.app.Application
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.surpdeh.sheepcounter.app.ui.DetectionSpeed
import io.github.surpdeh.sheepcounter.capture.CameraFrame
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Progress
import io.github.surpdeh.sheepcounter.detect.Processor
import io.github.surpdeh.sheepcounter.detect.YoloDetector
import io.github.surpdeh.sheepcounter.detect.YoloModel
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The camera, the detector that reads its frames, and the count. They outlive a rotation, because a model is slow to load.
 * The count also outlives the app's process, when Android closes it in the background.
 */
class LiveDetection(application: Application, saved: SavedStateHandle) : AndroidViewModel(application) {
    /** The camera and the screen can still hand over work while the app closes, so drop that work. */
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), ThreadPoolExecutor.DiscardPolicy())

    /** Only [worker] touches this. */
    private var detector: YoloDetector? = null

    val count = LiveCount<CameraFrame>(saved.get<Bundle>(KEY)?.toSavedCount() ?: SavedCount())

    /** Null while no frame has come from the camera since it was last away. */
    @Volatile
    var speed: DetectionSpeed? = null
        private set

    private val rate = FrameRate()

    val camera = LiveCamera(application, worker).also { it.start(::onFrame) }

    val recorder = Recorder(
        camera,
        count,
        folder = { application.getExternalFilesDir("recordings") },
        phone = object : PhoneLimits {
            private val power = application.getSystemService(PowerManager::class.java)
            override val freeBytes get() = application.getExternalFilesDir(null)?.usableSpace ?: 0
            override val thermalStatus get() = power.currentThermalStatus
        },
        detector = { DetectorName(YoloModel.YOLO26S.name.lowercase(), speed?.processor.orEmpty()) },
        appVersion = application.packageManager.getPackageInfo(application.packageName, 0).versionName.orEmpty(),
        scope = viewModelScope,
    )

    init {
        saved.setSavedStateProvider(KEY) { count.saved.toBundle() }
    }

    private fun onFrame(frame: CameraFrame) {
        try {
            count.update(frame, detect(frame))
        } catch (e: Exception) {
            count.hideBoxes()
            recover(e)
        }
    }

    private fun detect(frame: CameraFrame): List<Detection> {
        val detector = detector ?: YoloDetector.open(getApplication()).also { detector = it }
        val detections = detector.detect(frame)
        speed = DetectionSpeed(
            framesPerSecond = rate.add(frame.time),
            detectionMillis = (detector.time.totalNanos / 1_000_000).toInt(),
            processor = detector.processor.name,
        )
        return detections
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

    /**
     * Forgets the animals in the last frame, the one in progress and the one after, so that old boxes do not lie over a new
     * picture. The tally and the line stay. The camera is away, so it also ends a recording.
     */
    fun clear() {
        recorder.stop()
        camera.start(::onFrame)
        worker.execute {
            count.forgetAnimals()
            speed = null
        }
    }

    override fun onCleared() {
        camera.stop()
        worker.execute { detector?.close() }
        worker.shutdown()
    }

    private companion object {
        const val KEY = "count"
    }
}

private fun SavedCount.toBundle() = Bundle().apply {
    putInt("counted", progress.tally)
    putInt("correction", correction)
    progress.travelDegrees?.let { putFloat("travelDegrees", it) }
}

private fun Bundle.toSavedCount() = SavedCount(
    Progress(getInt("counted"), if (containsKey("travelDegrees")) getFloat("travelDegrees") else null),
    getInt("correction"),
)
