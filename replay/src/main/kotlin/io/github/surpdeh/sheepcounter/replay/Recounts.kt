package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.CrossingEvent
import io.github.surpdeh.sheepcounter.counting.EventRecord
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.recount
import java.io.File
import kotlin.math.abs
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** What [recount] says about one recording. [isSame] is false when the recount differs in any event or in the tally. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RecountReport(
    val input: String,
    val startedAt: String,
    val isSame: Boolean,
    val recordedTally: Int,
    val recountedTally: Int,
    val recordedCrossings: Int,
    val recountedCrossings: Int,
    /** Only when they differ. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val recorded: List<EventRecord>? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val recounted: List<EventRecord>? = null,
    /** Null when the video is not beside the data file. */
    val video: VideoMatch?,
)

/** How well a data file and its video belong together. */
@Serializable
data class VideoMatch(
    val frames: Int,
    val seconds: Double,
    /** Frames in the data file that were taken while the video ran. */
    val analysedFrames: Int,
    /** How many of those are in the video too, at the same time to within 2 ms. */
    val foundInVideo: Int,
)

fun recountFile(file: File): RecountReport {
    val lines = LogLine.decodeAll(file.readText())
    val about = lines.firstNotNullOf { it as? LogLine.About }
    val result = recount(lines)
    val video = file.resolveSibling("${file.nameWithoutExtension}.mp4").takeIf(File::exists)
    return RecountReport(
        input = file.name,
        startedAt = about.startedAt,
        isSame = result.isSame,
        recordedTally = result.recordedTally.total,
        recountedTally = result.recountedTally.total,
        recordedCrossings = result.recorded.count { it is CrossingEvent },
        recountedCrossings = result.recounted.count { it is CrossingEvent },
        recorded = result.recorded.takeUnless { result.isSame },
        recounted = result.recounted.takeUnless { result.isSame },
        video = video?.let { matchVideo(videoTimes(it), lines) },
    )
}

internal fun matchVideo(times: List<FrameTime>, lines: List<LogLine>): VideoMatch {
    val last = times.lastOrNull()?.nanos ?: -1
    val analysed = lines.filterIsInstance<LogLine.AnalysedFrame>().map { it.timeNanos }.filter { it in 0..last }
    val found = analysed.count { nanos ->
        val next = times.binarySearchBy(nanos) { it.nanos }.let { if (it < 0) -it - 1 else it }
        listOfNotNull(times.getOrNull(next - 1), times.getOrNull(next)).any { abs(it.nanos - nanos) <= 2_000_000 }
    }
    return VideoMatch(times.size, last / 1e9, analysed.size, found)
}
