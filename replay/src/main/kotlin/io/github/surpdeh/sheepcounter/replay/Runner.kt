package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.CountEvent
import io.github.surpdeh.sheepcounter.counting.CountingEngine
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Detector
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameSource
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.LineLocked
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.counting.Pacer
import io.github.surpdeh.sheepcounter.counting.Unresolved
import io.github.surpdeh.sheepcounter.testing.ListFrameSource
import io.github.surpdeh.sheepcounter.testing.SceneFrame
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import io.github.surpdeh.sheepcounter.testing.SyntheticMobs
import io.github.surpdeh.sheepcounter.testing.trueTally
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CrossingRecord(val timeNanos: Long, val track: Int, val direction: String) {
    constructor(crossing: Crossing) : this(crossing.time.nanos, crossing.trackId, crossing.direction.name.lowercase())
}

@Serializable
sealed interface EventRecord {
    val timeNanos: Long
}

@Serializable
@SerialName("crossing")
data class CrossingEvent(override val timeNanos: Long, val track: Int, val direction: String) : EventRecord

@Serializable
@SerialName("line-locked")
data class LineLockedEvent(override val timeNanos: Long, val travelDegrees: Float) : EventRecord

@Serializable
@SerialName("unresolved")
data class UnresolvedEvent(override val timeNanos: Long, val track: Int, val lastSeenNanos: Long) : EventRecord

private fun CountEvent.toRecord(): EventRecord = when (this) {
    is Crossing -> CrossingEvent(time.nanos, trackId, direction.name.lowercase())
    is LineLocked -> LineLockedEvent(time.nanos, travelDegrees)
    is Unresolved -> UnresolvedEvent(time.nanos, trackId, lastSeen.nanos)
}

/** What one run prints. [framesSha256] covers every frame time and pixel, so equal hashes mean equal frames. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RunReport(
    val input: String,
    val frames: Int,
    val firstFrameNanos: Long?,
    val lastFrameNanos: Long?,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val framesSha256: String? = null,
    val tally: Int,
    val expectedTally: Int?,
    val events: List<EventRecord>,
)

val json = Json {
    prettyPrint = true
    encodeDefaults = true
}

/** Counts a clip. An `.mp4` takes its true tally from the box list of the same name beside it, if there is one. */
fun run(input: File, pace: Pace): RunReport {
    if (input.extension == "json") {
        val list = json.decodeFromString<BoxList>(input.readText())
        return count(input.name, BoxListSource(list, pace), { it.detections }, list.expectedTally)
    }
    val digest = MessageDigest.getInstance("SHA-256")
    val detector = Detector<RgbFrame> { frame ->
        digest.update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(frame.time.nanos).array())
        digest.update(frame.rgb)
        ColourBoxDetector.detect(frame)
    }
    val report = count(input.name, FfmpegFrameSource(input, pace), detector, boxListBeside(input)?.expectedTally)
    return report.copy(framesSha256 = digest.digest().joinToString("") { "%02x".format(it) })
}

/** Counts made-up mobs. In both kinds most animals walk to the right, so that is forward in the true tally. */
fun countMobs(seeds: List<Int>): List<RunReport> = seeds.flatMap { seed ->
    listOf(countMob("gate mob, seed $seed", SyntheticMobs.gate(seed)), countMob("two-way mob, seed $seed", SyntheticMobs.twoWay(seed)))
}

private fun countMob(name: String, scene: List<SceneFrame>): RunReport {
    val frames = scene.map { DetectedFrame(it.time, SyntheticClip.WIDTH, SyntheticClip.HEIGHT, it.detections) }
    return count(name, ListFrameSource(frames), { it.detections }, scene.trueTally())
}

internal fun boxListBeside(video: File): BoxList? = video.resolveSibling("${video.nameWithoutExtension}.json")
    .takeIf(File::exists)
    ?.let { json.decodeFromString<BoxList>(it.readText()) }

private fun <F : Frame> count(
    input: String,
    source: FrameSource<F>,
    detector: Detector<F>,
    expectedTally: Int?,
): RunReport {
    val times = mutableListOf<FrameTime>()
    val events = mutableListOf<EventRecord>()
    val engine = CountingEngine()
    var tally = 0
    source.start { frame ->
        times += frame.time
        val result = engine.update(frame, detector.detect(frame))
        events += result.events.map { it.toRecord() }
        tally = result.tally
    }
    return RunReport(
        input = input,
        frames = times.size,
        firstFrameNanos = times.firstOrNull()?.nanos,
        lastFrameNanos = times.lastOrNull()?.nanos,
        tally = tally,
        expectedTally = expectedTally,
        events = events,
    )
}

private class DetectedFrame(
    override val time: FrameTime,
    override val width: Int,
    override val height: Int,
    val detections: List<Detection>,
) : Frame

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
            onFrame(DetectedFrame(time, list.width, list.height, frame.boxes.map(Box::toDetection)))
        }
    }

    override fun stop() {
        running = false
    }
}
