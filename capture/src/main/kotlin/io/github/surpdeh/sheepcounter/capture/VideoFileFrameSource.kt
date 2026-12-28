package io.github.surpdeh.sheepcounter.capture

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameSource
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.counting.Pacer
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** A frame as an upright picture. Each frame has its own [bitmap], which stays valid after `onFrame` returns. */
open class BitmapFrame(override val time: FrameTime, val bitmap: Bitmap) : Frame {
    override val width: Int get() = bitmap.width
    override val height: Int get() = bitmap.height
}

/**
 * Reads the frames of a video file, with the timestamps stored in it. It never drops a
 * frame to keep up, so every replay of a file delivers the same frames. It skips a frame
 * whose timestamp does not increase, because [FrameSource] does not allow one.
 *
 * `onFrame` and [onEnd] run on a background thread. [onEnd] runs once, after the last frame
 * or with the error that ended the replay. It does not run after [stop].
 */
class VideoFileFrameSource(
    private val file: File,
    private val pace: Pace,
    private val onEnd: (error: Exception?) -> Unit = {},
) : FrameSource<BitmapFrame> {
    private var worker: Thread? = null

    override fun start(onFrame: (BitmapFrame) -> Unit) {
        check(worker == null) { "Already started" }
        worker = thread(name = "video-replay") {
            val error = try {
                decode(onFrame)
                null
            } catch (_: InterruptedException) {
                return@thread
            } catch (e: Exception) {
                e
            }
            if (!Thread.currentThread().isInterrupted) onEnd(error)
        }
    }

    /** No frame arrives after this returns, unless `onFrame` itself is the caller. */
    override fun stop() {
        val stopping = worker ?: return
        worker = null
        stopping.interrupt()
        if (stopping != Thread.currentThread()) stopping.join()
    }

    private fun decode(onFrame: (BitmapFrame) -> Unit) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: throw IOException("$file has no video")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val rotation = format.getInteger(MediaFormat.KEY_ROTATION, 0)
            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            )
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                codec.deliverFrames(extractor, rotation, onFrame)
            } finally {
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    private fun MediaCodec.deliverFrames(extractor: MediaExtractor, rotation: Int, onFrame: (BitmapFrame) -> Unit) {
        val pacer = Pacer(pace)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var last: FrameTime? = null
        while (true) {
            if (Thread.interrupted()) throw InterruptedException()
            if (!inputDone) inputDone = feed(extractor)
            val index = dequeueOutputBuffer(info, WAIT_MICROS)
            if (index < 0) continue
            val time = FrameTime(info.presentationTimeUs * 1_000)
            val isNewFrame = info.size > 0 && last.let { it == null || time > it }
            val bitmap = if (isNewFrame) {
                val image = getOutputImage(index) ?: throw IOException("The decoder gave no readable picture")
                image.use { it.toBitmap(YuvToRgb.of(getOutputFormat(index))).turned(rotation) }
            } else {
                null
            }
            releaseOutputBuffer(index, false)
            if (bitmap != null) {
                last = time
                pacer.await(time)
                onFrame(BitmapFrame(time, bitmap))
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** Returns true once the end of the file has been queued. */
    private fun MediaCodec.feed(extractor: MediaExtractor): Boolean {
        val index = dequeueInputBuffer(0)
        if (index < 0) return false
        val size = extractor.readSampleData(getInputBuffer(index)!!, 0)
        if (size < 0) {
            queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return true
        }
        queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
        extractor.advance()
        return false
    }

    private companion object {
        const val WAIT_MICROS = 10_000L
    }
}

internal fun Bitmap.turned(degrees: Int): Bitmap =
    if (degrees == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(degrees.toFloat()) }, true)

private fun Image.toBitmap(colours: YuvToRgb): Bitmap {
    if (format != ImageFormat.YUV_420_888) throw IOException("Unsupported picture format $format, such as 10-bit HDR")
    val crop = cropRect
    val (yPlane, uPlane, vPlane) = planes.map { plane ->
        ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
    }
    val yStride = planes[0].rowStride
    val yStep = planes[0].pixelStride
    val uvStride = planes[1].rowStride
    val uvStep = planes[1].pixelStride
    val pixels = IntArray(crop.width() * crop.height())
    var out = 0
    for (row in crop.top until crop.bottom) {
        for (column in crop.left until crop.right) {
            val uv = row / 2 * uvStride + column / 2 * uvStep
            pixels[out++] = colours.argb(
                y = yPlane[row * yStride + column * yStep].toInt() and 0xFF,
                u = uPlane[uv].toInt() and 0xFF,
                v = vPlane[uv].toInt() and 0xFF,
            )
        }
    }
    return Bitmap.createBitmap(pixels, crop.width(), crop.height(), Bitmap.Config.ARGB_8888)
}
