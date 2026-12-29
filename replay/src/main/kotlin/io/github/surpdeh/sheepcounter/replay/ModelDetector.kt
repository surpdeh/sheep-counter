package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Detector
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.detect.Letterbox
import io.github.surpdeh.sheepcounter.detect.YoloOutput
import io.github.surpdeh.sheepcounter.testing.isDue
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val INPUT_SIZE = 640
private const val BAR_COLOUR = 114 / 255f

/** The longer side of the pictures that the app's camera gives the detector. */
private const val CAMERA_LONGEST_SIDE = 1280

/**
 * Runs a phone's model file on a computer. `scripts/run_model.py` does the arithmetic, on the CPU. The picture is laid out
 * as in the app's `YoloDetector`, and the app's own code reads the result.
 */
class ModelDetector(model: File) : Detector<RgbFrame>, AutoCloseable {
    private val labels = readLabels(model)
    private val process = ProcessBuilder(System.getenv("PYTHON") ?: "python3", script().path, model.path)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start()
    private val results = DataInputStream(process.inputStream.buffered())
    private val output = YoloOutput(labels, INPUT_SIZE)

    override fun detect(frame: RgbFrame): List<Detection> {
        val letterbox = Letterbox(frame.width, frame.height, INPUT_SIZE)
        process.outputStream.write(prepare(frame, letterbox))
        process.outputStream.flush()
        val bytes = ByteArray(Integer.reverseBytes(results.readInt()))
        results.readFully(bytes)
        val values = FloatArray(bytes.size / Float.SIZE_BYTES)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(values)
        return output.detections(values, letterbox)
    }

    override fun close() {
        process.outputStream.close()
        process.waitFor()
    }

    private companion object {
        fun script() = File(checkNotNull(System.getenv("SHEEP_SCRIPTS")) { "Start this with scripts/replay.sh" }, "run_model.py")
    }
}

@Serializable
private data class ModelMetadata(val names: Map<String, String>)

private val metadataJson = Json { ignoreUnknownKeys = true }

/** Ultralytics appends a zip that holds metadata.json to its models. */
private fun readLabels(model: File): List<String> = ZipFile(model).use { zip ->
    val text = zip.getInputStream(zip.getEntry("metadata.json")).reader().readText()
    val names = metadataJson.decodeFromString<ModelMetadata>(text).names
    List(names.size) { names.getValue(it.toString()) }
}

/** All the red values, then all the green, then all the blue. Android blends the four nearest pixels in the same way. */
private fun prepare(frame: RgbFrame, letterbox: Letterbox): ByteArray {
    val bytes = ByteArray(3 * INPUT_SIZE * INPUT_SIZE * Float.SIZE_BYTES)
    val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    fun covered(start: Float, length: Float) = ceil(start - .5f).toInt() until ceil(start + length - .5f).toInt()
    val columns = covered(letterbox.left, letterbox.width)
    val rows = covered(letterbox.top, letterbox.height)
    val across = Blend(columns, letterbox.left, frame.width / letterbox.width, frame.width)
    val down = Blend(rows, letterbox.top, frame.height / letterbox.height, frame.height)
    for (channel in 0 until 3) {
        fun value(x: Int, y: Int) = (frame.rgb[(y * frame.width + x) * 3 + channel].toInt() and 0xFF) / 255f
        for (row in 0 until INPUT_SIZE) {
            for (column in 0 until INPUT_SIZE) {
                val blended = if (row !in rows || column !in columns) {
                    BAR_COLOUR
                } else {
                    val i = column - columns.first
                    val j = row - rows.first
                    val top = value(across.near[i], down.near[j]) * (1 - across.share[i]) + value(across.far[i], down.near[j]) * across.share[i]
                    val bottom = value(across.near[i], down.far[j]) * (1 - across.share[i]) + value(across.far[i], down.far[j]) * across.share[i]
                    top * (1 - down.share[j]) + bottom * down.share[j]
                }
                floats.put(blended)
            }
        }
    }
    return bytes
}

/** For each output pixel along one side: the two source pixels it lies between, and the share of the [far] one. */
private class Blend(pixels: IntRange, start: Float, scale: Float, size: Int) {
    private val at = pixels.map { (it + .5f - start) * scale - .5f }
    val near = IntArray(at.size) { floor(at[it]).toInt().coerceIn(0, size - 1) }
    val far = IntArray(at.size) { (floor(at[it]).toInt() + 1).coerceIn(0, size - 1) }
    val share = FloatArray(at.size) { at[it] - floor(at[it]) }
}

/** Finds the objects of a clip in the frames that a phone would have time for. */
fun detect(model: File, framesPerSecond: Double, clip: File): BoxList {
    val frames = mutableListOf<BoxFrame>()
    var first: FrameTime? = null
    var size = 0 to 0
    ModelDetector(model).use { detector ->
        FfmpegFrameSource(clip, Pace.AS_FAST_AS_POSSIBLE, CAMERA_LONGEST_SIDE).start { frame ->
            val start = first ?: frame.time.also { first = it }
            size = frame.width to frame.height
            if (isDue(frame.time, start, frames.size, framesPerSecond)) {
                frames += BoxFrame(frame.time.nanos, detector.detect(frame).map { Box(it) })
            }
        }
    }
    return BoxList(clip.nameWithoutExtension, size.first, size.second, frames = frames)
}
