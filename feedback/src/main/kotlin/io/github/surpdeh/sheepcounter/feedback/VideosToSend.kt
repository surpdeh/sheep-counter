package io.github.surpdeh.sheepcounter.feedback

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer

/** The service takes no more than this. It is about 11 minutes of video. */
const val MOST_VIDEO_BYTES = 500L * 1024 * 1024

/** The video cannot be sent, and trying again by itself does not help. */
internal class VideoProblem(val reason: FailureReason, cause: Exception? = null) : Exception(cause)

/** Finds the video of a report. For one that is too long, it keeps a copy of the last part in [folder] until [forget]. */
internal class VideosToSend(
    private val folder: File,
    private val maxBytes: Long = MOST_VIDEO_BYTES,
    private val freeBytes: () -> Long = { folder.usableSpace },
    private val cut: (from: File, to: File, maxBytes: Long, isStopped: () -> Boolean) -> Unit = ::copyLastPart,
) {
    /** Throws a [VideoProblem] when there is no video to send. */
    fun prepare(report: Report, isStopped: () -> Boolean): File {
        val video = report.content.video
        val size = video.length()
        if (size == 0L) throw VideoProblem(FailureReason.VideoMissing)
        if (size <= maxBytes) return video
        val part = part(report.id)
        if (part.exists()) return part
        folder.mkdirs()
        val unfinished = unfinished(report.id)
        unfinished.delete()
        if (freeBytes() < maxBytes + SPARE_BYTES) throw VideoProblem(FailureReason.NoSpace)
        try {
            cut(video, unfinished, maxBytes, isStopped)
            if (!unfinished.renameTo(part)) throw IOException("Cannot rename $unfinished")
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: IOException) {
            val reason = if (freeBytes() < SPARE_BYTES) FailureReason.NoSpace else FailureReason.VideoMissing
            unfinished.delete()
            throw VideoProblem(reason, e)
        }
        return part
    }

    /** The recording itself stays. */
    fun forget(id: Long) {
        part(id).delete()
        unfinished(id).delete()
    }

    private fun part(id: Long) = folder.resolve("$id.mp4")

    private fun unfinished(id: Long) = folder.resolve("$id.unfinished")

    internal companion object {
        /** Leaves room for the saved tallies and the rest of the phone. */
        const val SPARE_BYTES = 100_000_000L
    }
}

/**
 * Copies the last part of the video in [from] that fits in [maxBytes], without encoding it again. It starts with a frame that needs
 * no earlier one, at time zero.
 */
internal fun copyLastPart(from: File, to: File, maxBytes: Long, isStopped: () -> Boolean) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(from.path)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
        } ?: throw IOException("$from has no video")
        extractor.selectTrack(track)
        val samples = extractor.samples(isStopped)
        var budget = maxBytes
        do {
            extractor.copyTo(to, extractor.getTrackFormat(track), startOfLastPart(samples, budget), isStopped)
            // The size of the index is a guess until the file is complete.
            budget -= to.length() - maxBytes
        } while (to.length() > maxBytes)
    } catch (e: RuntimeException) {
        // Android throws these for a broken file and for a full phone.
        throw IOException("Cannot cut $from", e)
    } finally {
        extractor.release()
    }
}

internal class Sample(val micros: Long, val bytes: Long, val isSync: Boolean)

/** The time of the first sync frame from which the rest of the [samples] fits in [maxBytes]. */
internal fun startOfLastPart(samples: List<Sample>, maxBytes: Long): Long {
    var left = samples.sumOf { it.bytes + INDEX_BYTES_PER_FRAME }
    for (sample in samples) {
        if (sample.isSync && left <= maxBytes) return sample.micros
        left -= sample.bytes + INDEX_BYTES_PER_FRAME
    }
    throw IOException("No part of the video fits in $maxBytes bytes")
}

private const val INDEX_BYTES_PER_FRAME = 24

private fun MediaExtractor.samples(isStopped: () -> Boolean): List<Sample> = buildList {
    while (sampleTime >= 0) {
        if (isStopped()) throw InterruptedIOException()
        add(Sample(sampleTime, sampleSize, sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0))
        advance()
    }
}

private fun MediaExtractor.copyTo(file: File, format: MediaFormat, startMicros: Long, isStopped: () -> Boolean) {
    seekTo(startMicros, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
    val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        muxer.setOrientationHint(format.getInteger(MediaFormat.KEY_ROTATION, 0))
        val track = muxer.addTrack(format)
        muxer.start()
        var buffer = ByteBuffer.allocateDirect(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (sampleTime >= 0) {
            if (isStopped()) throw InterruptedIOException()
            if (sampleSize > buffer.capacity()) buffer = ByteBuffer.allocateDirect(sampleSize.toInt())
            val size = readSampleData(buffer, 0)
            val flags = if (sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, size, sampleTime - startMicros, flags)
            // A frame that is shown before the first one cannot be drawn without the part that was cut away.
            if (info.presentationTimeUs >= 0) muxer.writeSampleData(track, buffer, info)
            advance()
        }
        muxer.stop()
    } finally {
        muxer.release()
    }
}
