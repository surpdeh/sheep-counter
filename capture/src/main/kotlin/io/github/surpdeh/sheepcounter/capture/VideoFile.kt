package io.github.surpdeh.sheepcounter.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.muxer.MediaMuxerCompat
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Encodes what is drawn on [surface] into an H.264 MP4 file, with no sound and no location.
 *
 * The file can be played while it is still being written, so it survives the app being closed or crashing. The muxer
 * brings its index up to date every second for about the first ten minutes. After that it does so each time the file has
 * grown by a fifth, so a crash can cost that much of the end.
 *
 * [onStarted] gets the timestamp that the first frame had on [surface]. [onEnded] runs once, when the file is complete, with
 * the error that ended it early, if any. Both run on a background thread.
 */
@OptIn(UnstableApi::class)
internal class VideoFile(
    file: File,
    size: Size,
    turnDegrees: Int,
    private val onStarted: (nanos: Long) -> Unit,
    private val onEnded: (error: Exception?) -> Unit,
) {
    private val thread = HandlerThread("video-file").apply { start() }
    private val handler = Handler(thread.looper)
    private val codec: MediaCodec
    private val muxer: MediaMuxerCompat
    private var track: Int? = null
    private var firstMicros: Long? = null
    private var hasEnded = false

    val surface: Surface

    init {
        var created: MediaCodec? = null
        try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also { created = it }
            codec.setCallback(Output(), handler)
            codec.configure(format(size), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            muxer = MediaMuxerCompat(file.path, MediaMuxerCompat.OUTPUT_FORMAT_MP4)
            muxer.setOrientationHint(turnDegrees)
            codec.start()
        } catch (e: Exception) {
            created?.release()
            thread.quit()
            throw IOException("Cannot encode video of $size", e)
        }
    }

    /** Call this once nothing draws on [surface] any more. */
    fun finish() {
        handler.post {
            if (hasEnded) return@post
            try {
                codec.signalEndOfInputStream()
            } catch (e: IllegalStateException) {
                end(e)
            }
        }
        // Some encoders never report the end when they got no frame.
        handler.postDelayed({ end(null) }, LONGEST_FINISH_MILLIS)
    }

    private fun end(failure: Exception?) {
        if (hasEnded) return
        hasEnded = true
        var error = failure
        try {
            muxer.release()
        } catch (e: RuntimeException) {
            error = error ?: e
        }
        codec.release()
        surface.release()
        onEnded(error)
        thread.quitSafely()
    }

    private inner class Output : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) = orEnd {
            if (track == null) {
                track = muxer.addTrack(format)
                muxer.start()
            }
        }

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) = orEnd {
            val isEnd = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            val isPicture = info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            val track = track
            if (isPicture && track != null) write(track, codec, index, info)
            codec.releaseOutputBuffer(index, false)
            if (isEnd) end(null)
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) = end(e)
    }

    private fun write(track: Int, codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        val isFirst = firstMicros == null
        val first = firstMicros ?: info.presentationTimeUs.also { firstMicros = it }
        val data = checkNotNull(codec.getOutputBuffer(index))
        data.position(info.offset).limit(info.offset + info.size)
        val time = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs - first, info.flags) }
        muxer.writeSampleData(track, data.slice(), time)
        if (isFirst) onStarted(TimeUnit.MICROSECONDS.toNanos(first))
    }

    /** The muxer throws [RuntimeException] when the phone is full. */
    private fun orEnd(work: () -> Unit) {
        if (hasEnded) return
        try {
            work()
        } catch (e: RuntimeException) {
            end(e)
        }
    }

    private companion object {
        const val LONGEST_FINISH_MILLIS = 3_000L

        /** 45 MB a minute, so 500 MiB is 11 minutes. */
        const val BITS_PER_SECOND = 6_000_000

        fun format(size: Size) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BITS_PER_SECOND)
            setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
    }
}
