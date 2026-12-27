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
import io.github.surpdeh.sheepcounter.detect.DetectionTime
import io.github.surpdeh.sheepcounter.detect.Processor
import io.github.surpdeh.sheepcounter.detect.YoloDetector
import io.github.surpdeh.sheepcounter.detect.YoloModel
import io.github.surpdeh.sheepcounter.testing.Agreement
import io.github.surpdeh.sheepcounter.testing.DesktopReference
import org.json.JSONArray
import org.json.JSONObject

/** A model on a processor. */
data class Setup(val model: YoloModel, val processor: Processor) {
    override fun toString() = "${model.name} on the $processor"
}

/**
 * Tries each [Setup] on live camera frames, then runs one of them for ten buckets. The long run uses the first setup
 * that reaches [TARGET_RATE], or the fastest when none does.
 *
 * Call it on one thread. It moves on as frames arrive, so it needs a running camera.
 */
class Benchmark(private val context: Context, private val onProgress: (String) -> Unit, private val onDone: (JSONObject) -> Unit) :
    AutoCloseable {
    private class Sample(val time: FrameTime, val cost: DetectionTime)

    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val waiting = ArrayDeque(SETUPS)
    private val rates = mutableMapOf<Setup, Float>()
    private val runs = JSONArray()
    private val picture = DesktopReference.picture().let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    private var run: Run? = null
    private var isDone = false

    /** Returns what the detector found, to draw over the picture. */
    fun onFrame(frame: CameraFrame): List<Detection> {
        if (isDone) return emptyList()
        val current = run
        if (current == null) {
            // The model takes a while to load, so this frame is too old to time.
            run = next()
            return emptyList()
        }
        val detections = try {
            current.add(frame)
        } catch (e: Exception) {
            fail(current.setup, current.seconds, e)
            current.close()
            run = null
            return emptyList()
        }
        if (current.isOver) {
            finish(current)
            run = null
        }
        return detections
    }

    /** Opens the next setup that works, or returns null after the last one. */
    private fun next(): Run? {
        while (waiting.isNotEmpty()) {
            val setup = waiting.removeFirst()
            open(setup, SHORT_SECONDS)?.let { return it }
        }
        val chosen = SETUPS.firstOrNull { (rates[it] ?: 0f) >= TARGET_RATE } ?: rates.maxByOrNull { it.value }?.key
        val hasLongRun = (0 until runs.length()).any { runs.getJSONObject(it).optInt("seconds") == LONG_SECONDS }
        if (chosen != null && !hasLongRun) open(chosen, LONG_SECONDS)?.let { return it }
        isDone = true
        onDone(result())
        return null
    }

    private fun open(setup: Setup, seconds: Int): Run? = try {
        onProgress("Loading $setup")
        val detector = YoloDetector.open(context, setup.model, setup.processor)
        try {
            Run(setup, seconds, detector)
        } catch (e: Exception) {
            detector.close()
            throw e
        }
    } catch (e: Exception) {
        fail(setup, seconds, e)
        null
    }

    private fun fail(setup: Setup, seconds: Int, failure: Exception) {
        runs.put(JSONObject().put("setup", setup.toString()).put("seconds", seconds).put("error", failure.toString()))
    }

    private fun finish(run: Run) {
        run.close()
        runs.put(run.result())
        rates[run.setup] = run.rate()
    }

    private fun result() = JSONObject()
        .put("phone", "${Build.MANUFACTURER} ${Build.MODEL}")
        .put("chip", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE)
        .put("android", Build.VERSION.SDK_INT)
        .put("build", Build.DISPLAY)
        .put("isCharging", battery.isCharging)
        .put("runs", runs)

    override fun close() {
        isDone = true
        run?.close()
        run = null
    }

    private inner class Run(val setup: Setup, val seconds: Int, private val detector: YoloDetector) : AutoCloseable {
        private val agreement: Agreement
        private val samples = mutableListOf<Sample>()
        private val buckets = JSONArray()
        private var frameSize = ""
        private val isWhollyOnGpu = detector.isWhollyOnGpu

        init {
            detector.detect(BitmapFrame(FrameTime(0), picture))
            agreement = Agreement(
                DesktopReference.detections(setup.model.name.lowercase()),
                detector.detect(BitmapFrame(FrameTime(0), picture)),
            )
        }

        private var first: FrameTime? = null
        private var bucketStart = 0

        private fun age(time: FrameTime) = (time.nanos - (first ?: time).nanos) / 1e9f

        val isOver get() = samples.isNotEmpty() && age(samples.last().time) >= seconds

        fun add(frame: CameraFrame): List<Detection> {
            val start = first ?: frame.time.also { first = it }
            val detections = detector.detect(frame)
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
                onProgress("$setup: ${(seconds - age(frame.time)).toInt().coerceAtLeast(0)} s left")
            }
            return detections
        }

        fun rate() = summary(samples).getDouble("framesPerSecond").toFloat()

        fun result(): JSONObject = summary(samples)
            .put("setup", setup.toString())
            .put("seconds", seconds)
            .put("frameSize", frameSize)
            .put("isWhollyOnGpu", isWhollyOnGpu)
            .put("matchesDesktop", agreement.isWithinTolerance)
            .put("desktopDifference", agreement.toString())
            .put("overTime", buckets)

        private fun summary(samples: List<Sample>): JSONObject {
            val span = (samples.last().time.nanos - samples.first().time.nanos) / 1e9
            fun millis(share: Double, part: DetectionTime.() -> Long): Double {
                val sorted = samples.map { it.cost.part() }.sorted()
                return Math.round(sorted[(share * sorted.lastIndex).toInt()] / 1e5) / 10.0
            }
            return JSONObject()
                .put("frames", samples.size)
                .put("framesPerSecond", if (span == 0.0) 0.0 else Math.round((samples.size - 1) / span * 10) / 10.0)
                .put("medianMs", millis(.5) { totalNanos })
                .put("slowest5PercentMs", millis(.95) { totalNanos })
                .put("medianPrepareMs", millis(.5) { prepareNanos })
                .put("medianModelMs", millis(.5) { modelNanos })
                .put("medianReadMs", millis(.5) { readNanos })
        }

        override fun close() = detector.close()
    }

    companion object {
        const val TARGET_RATE = 15f
        private const val SHORT_SECONDS = 30
        private const val LONG_SECONDS = 600
        private const val BUCKET_SECONDS = 10f

        /** In order of preference. */
        private val SETUPS = Processor.entries.flatMap { processor -> YoloModel.entries.map { Setup(it, processor) } }
    }
}
