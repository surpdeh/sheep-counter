package io.github.surpdeh.sheepcounter.detect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.LiteRtException
import com.google.ai.edge.litert.TensorBuffer
import io.github.surpdeh.sheepcounter.capture.BitmapFrame
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Detector

/** The stock models, which know the 80 COCO labels. `detect/build.gradle.kts` fetches them. */
enum class YoloModel(internal val asset: String, val title: String) {
    YOLO26S("yolo26s_w8a32.tflite", "YOLO26s"),
    ;

    val maker get() = "Ultralytics"
    val licence get() = "AGPL-3.0"
    val labelCount get() = 80
    val inputSize get() = 640
}

enum class Processor(internal val accelerator: Accelerator) {
    GPU(Accelerator.GPU),
    CPU(Accelerator.CPU),
}

data class DetectionTime(val prepareNanos: Long, val modelNanos: Long, val readNanos: Long) {
    val totalNanos: Long get() = prepareNanos + modelNanos + readNanos
}

/** Runs a YOLO model with LiteRT. Not safe to use on two threads at once. */
class YoloDetector private constructor(
    val processor: Processor,
    private val inputSize: Int,
    labels: List<String>,
    private val compiled: CompiledModel,
) : Detector<BitmapFrame>, AutoCloseable {
    private val inputs = compiled.createInputBuffers()
    private val outputs = compiled.createOutputBuffers()
    private val output = YoloOutput(labels, inputSize)

    private val picture = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(picture)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixels = IntArray(inputSize * inputSize)
    private val channels = FloatArray(3 * pixels.size)

    /** False when the CPU runs some steps that the GPU cannot, which costs time. */
    val isWhollyOnGpu: Boolean get() = compiled.isNonCpuFullyAccelerated()

    /** For the latest call of [detect]. */
    var time = DetectionTime(0, 0, 0)
        private set

    override fun detect(frame: BitmapFrame): List<Detection> {
        val start = System.nanoTime()
        val letterbox = Letterbox(frame.width, frame.height, inputSize)
        prepare(frame.bitmap, letterbox)
        val prepared = System.nanoTime()
        inputs.single().writeFloat(channels)
        compiled.run(inputs, outputs)
        val values = outputs.single().readFloat()
        val ran = System.nanoTime()
        val detections = output.detections(values, letterbox)
        time = DetectionTime(prepared - start, ran - prepared, System.nanoTime() - ran)
        return detections
    }

    /** The model takes all the red values, then all the green, then all the blue, each from 0 to 1. */
    private fun prepare(bitmap: Bitmap, letterbox: Letterbox) {
        canvas.drawColor(BAR_COLOUR)
        val area = RectF(letterbox.left, letterbox.top, letterbox.left + letterbox.width, letterbox.top + letterbox.height)
        canvas.drawBitmap(bitmap, null, area, smooth)
        picture.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        val green = pixels.size
        val blue = 2 * pixels.size
        for (i in pixels.indices) {
            val pixel = pixels[i]
            channels[i] = (pixel shr 16 and 0xFF) / 255f
            channels[green + i] = (pixel shr 8 and 0xFF) / 255f
            channels[blue + i] = (pixel and 0xFF) / 255f
        }
    }

    override fun close() {
        (inputs + outputs).forEach(TensorBuffer::close)
        compiled.close()
        picture.recycle()
    }

    companion object {
        private const val TAG = "YoloDetector"
        private val BAR_COLOUR = Color.rgb(114, 114, 114)

        /** Uses the GPU when the phone's GPU can run the model, and the CPU otherwise. Takes up to a few seconds. */
        fun open(context: Context, model: YoloModel = YoloModel.YOLO26S): YoloDetector = try {
            open(context, model, Processor.GPU)
        } catch (e: LiteRtException) {
            Log.w(TAG, "The GPU cannot run ${model.asset}, so the CPU will", e)
            open(context, model, Processor.CPU)
        }

        /** Throws [LiteRtException] if [processor] cannot run the model. */
        fun open(context: Context, model: YoloModel, processor: Processor): YoloDetector {
            val options = CompiledModel.Options(processor.accelerator)
            when (processor) {
                Processor.GPU -> options.gpuOptions = CompiledModel.GpuOptions(
                    serializationDir = context.codeCacheDir.path,
                    modelCacheKey = model.asset,
                    serializeProgramCache = true,
                )
                Processor.CPU -> options.cpuOptions = CompiledModel.CpuOptions(
                    // Leaves a core for the camera and the screen.
                    numThreads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4),
                )
            }
            val labels = context.assets.open("${model.asset}.labels.txt").bufferedReader().use { it.readLines() }
            val compiled = CompiledModel.create(context.assets, model.asset, options)
            val detector = try {
                YoloDetector(processor, model.inputSize, labels, compiled)
            } catch (e: LiteRtException) {
                compiled.close()
                throw e
            }
            try {
                // Some GPU drivers accept a model and then fail to run it.
                detector.compiled.run(detector.inputs, detector.outputs)
            } catch (e: LiteRtException) {
                detector.close()
                throw e
            }
            Log.i(TAG, "${model.asset} runs on the $processor")
            return detector
        }
    }
}
