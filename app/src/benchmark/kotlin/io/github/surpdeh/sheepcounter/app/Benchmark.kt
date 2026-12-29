package io.github.surpdeh.sheepcounter.app

import android.content.Context
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import io.github.surpdeh.sheepcounter.capture.BitmapFrame
import io.github.surpdeh.sheepcounter.capture.CameraFrame
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Tracker
import io.github.surpdeh.sheepcounter.counting.TrackerConfig
import io.github.surpdeh.sheepcounter.detect.DetectionTime
import io.github.surpdeh.sheepcounter.detect.YoloDetector
import io.github.surpdeh.sheepcounter.detect.YoloModel
import io.github.surpdeh.sheepcounter.testing.Agreement
import io.github.surpdeh.sheepcounter.testing.DesktopReference
import io.github.surpdeh.sheepcounter.testing.SyntheticMobs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Times the tracker on a mob, then runs each [YoloModel] on live camera frames for ten minutes, on the GPU or else the
 * CPU. Then it does the same while recording video, which [onRecord] starts and stops. It lets the phone cool down before each run, so that all start alike.
 *
 * Call it on one thread. It moves on as frames arrive, so it needs a running camera.
 */
class Benchmark(
    private val context: Context,
    private val onProgress: (String) -> Unit,
    private val onRecord: (Boolean) -> Unit,
    private val onDone: (JSONObject) -> Unit,
) : AutoCloseable {
    private class Setup(val model: YoloModel, val isRecording: Boolean) {
        override fun toString() = if (isRecording) "$model while recording" else "$model"
    }

    private class Sample(val time: FrameTime, val cost: DetectionTime)

    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val waiting = ArrayDeque(listOf(false, true).flatMap { isRecording -> YoloModel.entries.map { Setup(it, isRecording) } })
    private var coolingSince: FrameTime? = null
    private val runs = JSONArray()
    private val picture = DesktopReference.picture().let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    private var tracker: JSONObject? = null
    private var run: Run? = null
    private var isDone = false

    /** Returns the clear objects that the detector found, to draw over the picture. */
    fun onFrame(frame: CameraFrame): List<Detection> {
        if (isDone) return emptyList()
        if (tracker == null) {
            onProgress("Timing the tracker")
            tracker = timeTracker()
        }
        val current = run
        if (current == null) {
            if (waiting.isEmpty()) {
                isDone = true
                onDone(result())
            } else if (isCool(frame.time)) {
                coolingSince = null
                run = open(waiting.removeFirst())
            }
            return emptyList()
        }
        val detections = try {
            current.add(frame)
        } catch (e: Exception) {
            fail(current.of, e)
            current.close()
            run = null
            return emptyList()
        }
        if (current.isOver) {
            finish(current)
            run = null
        }
        return detections.filter { it.confidence >= TrackerConfig().strongConfidence }
    }

    /** Waits for the phone to cool, but not for ever, because a warm place can keep it hot. */
    private fun isCool(now: FrameTime): Boolean {
        val since = coolingSince ?: now.also { coolingSince = it }
        val secondsLeft = COOLING_SECONDS - (now.nanos - since.nanos) / 1_000_000_000
        if (power.currentThermalStatus == PowerManager.THERMAL_STATUS_NONE || secondsLeft <= 0) return true
        onProgress("Letting the phone cool: at most $secondsLeft s left")
        // Most of the camera's frames are not needed here, and copying them makes heat.
        Thread.sleep(1_000)
        return false
    }

    /** Only the last passes count, because Android makes code faster while it runs. */
    private fun timeTracker(): JSONObject {
        val mob = SyntheticMobs.paddock(seed = 1)
        val costs = List(TRACKER_PASSES) {
            val tracker = Tracker()
            mob.map { frame ->
                val start = System.nanoTime()
                tracker.update(frame.time, frame.detections)
                System.nanoTime() - start
            }
        }.takeLast(TIMED_PASSES).flatten()
        return JSONObject()
            .put("frames", costs.size)
            .put("meanObjects", Math.round(mob.map { it.detections.size }.average()))
            .put("medianMs", costs.millis(.5))
            .put("slowest5PercentMs", costs.millis(.95))
    }

    private fun open(setup: Setup): Run? = try {
        onProgress("Loading $setup")
        val detector = YoloDetector.open(context, setup.model)
        try {
            Run(setup, detector).also { if (setup.isRecording) onRecord(true) }
        } catch (e: Exception) {
            detector.close()
            throw e
        }
    } catch (e: Exception) {
        fail(setup, e)
        null
    }

    /** A video that ended early makes its run worthless. */
    fun recordingFailed(failure: Exception?) {
        val current = run ?: return
        fail(current.of, failure ?: IllegalStateException("The recording stopped"))
        current.close()
        run = null
    }

    private fun fail(setup: Setup, failure: Exception) {
        runs.put(JSONObject().put("setup", setup.toString()).put("error", failure.toString()))
    }

    private fun finish(run: Run) {
        run.close()
        runs.put(run.result())
    }

    private fun result() = JSONObject()
        .put("phone", "${Build.MANUFACTURER} ${Build.MODEL}")
        .put("chip", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE)
        .put("android", Build.VERSION.SDK_INT)
        .put("build", Build.DISPLAY)
        .put("isCharging", battery.isCharging)
        .put("tracker", tracker)
        .put("runs", runs)

    override fun close() {
        isDone = true
        run?.close()
        run = null
    }

    private inner class Run(val of: Setup, private val detector: YoloDetector) : AutoCloseable {
        private val agreement: Agreement
        private val setup = "${of.model.name} on the ${detector.processor}" + if (of.isRecording) ", recording" else ""
        private val startHeat = power.currentThermalStatus
        private val samples = mutableListOf<Sample>()
        private var early = EARLY_FRAMES
        private val buckets = JSONArray()
        private var frameSize = ""
        private val isWhollyOnGpu = detector.isWhollyOnGpu

        init {
            detector.detect(BitmapFrame(FrameTime(0), picture))
            agreement = Agreement(
                DesktopReference.detections(of.model.name.lowercase()),
                detector.detect(BitmapFrame(FrameTime(0), picture)),
            )
        }

        private var first: FrameTime? = null
        private var bucketStart = 0

        private fun age(time: FrameTime) = (time.nanos - (first ?: time).nanos) / 1e9f

        val isOver get() = samples.isNotEmpty() && age(samples.last().time) >= RUN_SECONDS

        fun add(frame: CameraFrame): List<Detection> {
            val detections = detector.detect(frame)
            if (early > 0) {
                early--
                return detections
            }
            val start = first ?: frame.time.also { first = it }
            samples += Sample(frame.time, detector.time)
            frameSize = "${frame.width}x${frame.height}"
            if (age(frame.time) - age(samples[bucketStart].time) >= BUCKET_SECONDS || isOver) {
                buckets.put(
                    summary(samples.subList(bucketStart, samples.size))
                        .put("atSeconds", ((frame.time.nanos - start.nanos) / 1_000_000_000).toInt())
                        .put("heat", power.currentThermalStatus)
                        .put("heatForecast", if (Build.VERSION.SDK_INT >= 30) power.getThermalHeadroom(10).toString() else null),
                )
                bucketStart = samples.lastIndex
                onProgress("$setup: ${(RUN_SECONDS - age(frame.time)).toInt().coerceAtLeast(0)} s left")
            }
            return detections
        }

        fun result(): JSONObject = summary(samples)
            .put("setup", setup)
            .put("startHeat", startHeat)
            .put("frameSize", frameSize)
            .put("isWhollyOnGpu", isWhollyOnGpu)
            .put("matchesDesktop", agreement.isWithinTolerance)
            .put("desktopDifference", agreement.toString())
            .put("overTime", buckets)

        private fun summary(samples: List<Sample>): JSONObject {
            val span = (samples.last().time.nanos - samples.first().time.nanos) / 1e9
            fun millis(share: Double, part: DetectionTime.() -> Long) = samples.map { it.cost.part() }.millis(share)
            return JSONObject()
                .put("frames", samples.size)
                .put("framesPerSecond", if (span == 0.0) 0.0 else Math.round((samples.size - 1) / span * 10) / 10.0)
                .put("medianMs", millis(.5) { totalNanos })
                .put("slowest5PercentMs", millis(.95) { totalNanos })
                .put("medianPrepareMs", millis(.5) { prepareNanos })
                .put("medianModelMs", millis(.5) { modelNanos })
                .put("medianReadMs", millis(.5) { readNanos })
        }

        override fun close() {
            if (of.isRecording) onRecord(false)
            detector.close()
        }
    }

    private companion object {
        const val RUN_SECONDS = 600
        const val COOLING_SECONDS = 300
        const val BUCKET_SECONDS = 10f

        /** The camera took the first frames while the model was loading, so they are too old to time. */
        const val EARLY_FRAMES = 3

        const val TRACKER_PASSES = 20
        const val TIMED_PASSES = 5

        /** The time in milliseconds that this [share] of the times, in nanoseconds, does not exceed. */
        fun List<Long>.millis(share: Double): Double = Math.round(sorted()[(share * lastIndex).toInt()] / 1e5) / 10.0
    }
}
