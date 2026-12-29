package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameSource
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.counting.Pacer
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json

/** Three bytes a pixel: red, green, blue. The array is reused for the next frame. */
class RgbFrame(
    override val time: FrameTime,
    override val width: Int,
    override val height: Int,
    val rgb: ByteArray,
) : Frame

/**
 * Reads a video on a computer, with the `ffmpeg` and `ffprobe` commands. [start] returns when the replay ends.
 *
 * A picture whose longer side is over [longestSide] is scaled down to it.
 */
class FfmpegFrameSource(
    private val file: File,
    private val pace: Pace,
    private val longestSide: Int = Int.MAX_VALUE,
) : FrameSource<RgbFrame> {
    @Volatile
    private var running = false

    override fun start(onFrame: (RgbFrame) -> Unit) {
        running = true
        val video = probe(file).scaledTo(longestSide)
        val pacer = Pacer(pace)
        val rgb = ByteArray(video.width * video.height * 3)
        val process = ffmpeg(
            "-i", file.path, "-map", "0:v:0", "-fps_mode", "passthrough", "-s", "${video.width}x${video.height}",
            "-f", "rawvideo", "-pix_fmt", "rgb24", "-",
        ).start()
        try {
            process.outputStream.close()
            val pixels = DataInputStream(process.inputStream.buffered(rgb.size))
            var last: FrameTime? = null
            for (time in video.times) {
                pixels.readFully(rgb)
                if (last != null && time <= last) continue
                last = time
                pacer.await(time)
                if (!running) return
                onFrame(RgbFrame(time, video.width, video.height, rgb))
            }
            if (pixels.read() != -1) throw IOException("$file has more frames than timestamps")
            process.requireSuccess("ffmpeg")
        } finally {
            process.destroy()
        }
    }

    override fun stop() {
        running = false
    }
}

/** Draws the clip as an H.264 MP4 that Android can also decode. */
fun SyntheticClip.writeMp4(file: File) {
    val process = ffmpeg(
        "-y", "-f", "rawvideo", "-pix_fmt", "rgb24",
        "-s", "${SyntheticClip.WIDTH}x${SyntheticClip.HEIGHT}",
        "-r", "${SyntheticClip.FRAMES_PER_SECOND}", "-i", "-",
        "-vf", dropFilter() + "scale=out_color_matrix=bt709:out_range=tv",
        "-fps_mode", "passthrough",
        "-c:v", "libx264", "-profile:v", "baseline", "-pix_fmt", "yuv420p", "-crf", "18", "-threads", "1",
        "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv",
        "-fflags", "+bitexact", "-flags:v", "+bitexact", "-movflags", "+faststart", file.path,
    ).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    process.outputStream.buffered().use { out ->
        val frames = (seconds * SyntheticClip.FRAMES_PER_SECOND).toInt()
        for (index in 0 until frames) {
            out.write(draw(FrameTime(index * 1_000_000_000L / SyntheticClip.FRAMES_PER_SECOND)))
        }
    }
    process.requireSuccess("ffmpeg")
}

private fun SyntheticClip.dropFilter(): String =
    if (droppedFrames.isEmpty()) "" else "select='not(${droppedFrames.joinToString("+") { "eq(n,$it)" }})',"

private fun SyntheticClip.draw(time: FrameTime): ByteArray {
    val rgb = ByteArray(SyntheticClip.WIDTH * SyntheticClip.HEIGHT * 3)
    fun fill(left: Float, top: Float, right: Float, bottom: Float, colour: Int) {
        val columns = pixels(left, right, SyntheticClip.WIDTH)
        for (y in pixels(top, bottom, SyntheticClip.HEIGHT)) {
            for (x in columns) {
                val at = (y * SyntheticClip.WIDTH + x) * 3
                rgb[at] = (colour shr 16).toByte()
                rgb[at + 1] = (colour shr 8).toByte()
                rgb[at + 2] = colour.toByte()
            }
        }
    }
    fill(0f, 0f, 1f, 1f, SyntheticClip.BACKGROUND_COLOUR)
    boxes.forEachIndexed { index, moving ->
        val box = moving.boxAt(time)
        fill(box.left, box.top, box.right, box.bottom, SyntheticClip.BOX_COLOURS[index])
    }
    post?.let { fill(it.left, 0f, it.right, 1f, SyntheticClip.POST_COLOUR) }
    return rgb
}

private fun pixels(from: Float, to: Float, size: Int): IntRange =
    Math.round(from * size).coerceAtLeast(0) until Math.round(to * size).coerceAtMost(size)

private class Video(val width: Int, val height: Int, val times: List<FrameTime>) {
    fun scaledTo(longestSide: Int): Video {
        val scale = longestSide.toDouble() / maxOf(width, height)
        return if (scale >= 1) this else Video((width * scale).roundToInt(), (height * scale).roundToInt(), times)
    }
}

@Serializable
private data class Probe(val streams: List<Stream>, val frames: List<ProbedFrame>) {
    @Serializable
    data class Stream(
        val width: Int,
        val height: Int,
        @SerialName("time_base") val timeBase: String,
        @SerialName("side_data_list") val sideData: List<SideData> = emptyList(),
    )

    @Serializable
    data class SideData(val rotation: Int = 0)

    @Serializable
    data class ProbedFrame(@SerialName("best_effort_timestamp") val timestamp: Long)
}

private val probeJson = Json { ignoreUnknownKeys = true }

internal fun videoTimes(file: File): List<FrameTime> = probe(file).times

private fun probe(file: File): Video {
    val process = command(
        "ffprobe", "-v", "error", "-select_streams", "v:0",
        "-show_entries", "stream=width,height,time_base:stream_side_data=rotation:frame=best_effort_timestamp",
        "-of", "json", file.path,
    ).start()
    val output = process.inputStream.bufferedReader().readText()
    process.requireSuccess("ffprobe")
    val probe = probeJson.decodeFromString<Probe>(output)
    val stream = probe.streams.firstOrNull() ?: throw IOException("$file has no video")
    val (numerator, denominator) = stream.timeBase.split("/").map(String::toLong)
    // Android's MediaExtractor gives whole microseconds, so both sources round the same way.
    val times = probe.frames.map { FrameTime(it.timestamp * numerator * 1_000_000 / denominator * 1_000) }
    // ffmpeg turns the picture upright, which swaps the sides that ffprobe reports.
    val sideways = stream.sideData.any { abs(it.rotation) % 180 == 90 }
    return if (sideways) Video(stream.height, stream.width, times) else Video(stream.width, stream.height, times)
}

private fun ffmpeg(vararg arguments: String) = command("ffmpeg", "-v", "error", *arguments)

private fun command(vararg arguments: String): ProcessBuilder =
    ProcessBuilder(*arguments).redirectError(ProcessBuilder.Redirect.INHERIT)

private fun Process.requireSuccess(name: String) {
    val code = waitFor()
    if (code != 0) throw IOException("$name failed with exit code $code")
}
