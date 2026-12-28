package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.Counter
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Detector
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameSource
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.counting.Pacer
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CrossingRecord(val timeNanos: Long, val track: Int, val direction: String) {
    constructor(crossing: Crossing) : this(crossing.time.nanos, crossing.trackId, crossing.direction.name.lowercase())
}

/** What one run prints. [framesSha256] covers every frame time and pixel, so equal hashes mean equal frames. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RunReport(
    val input: String,
    val counter: String,
    val frames: Int,
    val firstFrameNanos: Long?,
    val lastFrameNanos: Long?,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val framesSha256: String? = null,
    val tally: Int,
    val expectedTally: Int?,
    val events: List<CrossingRecord>,
)

val json = Json {
    prettyPrint = true
    encodeDefaults = true
}

/** Counts a clip. An `.mp4` takes its true tally from the box list of the same name beside it, if there is one. */
fun run(input: File, pace: Pace, counter: Counter = FixedLineCounter()): RunReport {
    if (input.extension == "json") {
        val list = json.decodeFromString<BoxList>(input.readText())
        return count(input, BoxListSource(list, pace), { it.detections }, counter, list.expectedTally)
    }
    val digest = MessageDigest.getInstance("SHA-256")
    val detector = Detector<RgbFrame> { frame ->
        digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(frame.time.nanos).array())
        digest.update(frame.rgb)
        ColourBoxDetector.detect(frame)
    }
    val report = count(input, FfmpegFrameSource(input, pace), detector, counter, boxListBeside(input)?.expectedTally)
    return report.copy(framesSha256 = digest.digest().joinToString("") { "%02x".format(it) })
}

internal fun boxListBeside(video: File): BoxList? = video.resolveSibling("${video.nameWithoutExtension}.json")
    .takeIf(File::exists)
    ?.let { json.decodeFromString<BoxList>(it.readText()) }

private fun <F : Frame> count(
    input: File,
    source: FrameSource<F>,
    detector: Detector<F>,
    counter: Counter,
    expectedTally: Int?,
): RunReport {
    val times = mutableListOf<FrameTime>()
    val events = mutableListOf<CrossingRecord>()
    source.start { frame ->
        times += frame.time
        events += counter.update(frame.time, detector.detect(frame)).map(::CrossingRecord)
    }
    return RunReport(
        input = input.name,
        counter = counter::class.simpleName.orEmpty(),
        frames = times.size,
        firstFrameNanos = times.firstOrNull()?.nanos,
        lastFrameNanos = times.lastOrNull()?.nanos,
        tally = counter.tally,
        expectedTally = expectedTally,
        events = events,
    )
}

private class DetectedFrame(override val time: FrameTime, val detections: List<Detection>) : Frame {
    override val width = 1
    override val height = 1
}

private class BoxListSource(private val list: BoxList, private val pace: Pace) : FrameSource<DetectedFrame> {
    private var running = false

    init {
        require(list.frames.zipWithNext().all { (a, b) -> a.timeNanos < b.timeNanos }) {
            "${list.clip}: frame times must strictly increase"
        }
    }

    override fun start(onFrame: (DetectedFrame) -> Unit) {
        running = true
        val pacer = Pacer(pace)
        for (frame in list.frames) {
            val time = FrameTime(frame.timeNanos)
            pacer.await(time)
            if (!running) return
            onFrame(DetectedFrame(time, frame.boxes.map(Box::toDetection)))
        }
    }

    override fun stop() {
        running = false
    }
}
