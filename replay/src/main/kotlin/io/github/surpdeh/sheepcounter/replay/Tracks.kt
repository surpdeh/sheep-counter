package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.counting.Track
import io.github.surpdeh.sheepcounter.counting.Tracker
import io.github.surpdeh.sheepcounter.testing.IdentityScore
import io.github.surpdeh.sheepcounter.testing.SceneFrame
import io.github.surpdeh.sheepcounter.testing.SyntheticMobs
import java.io.File
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** What `track` prints for one clip. It has [truth] when the true animals are known, and [lengths] when they are not. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TrackReport(
    val input: String,
    val frames: Int,
    val tracks: Int,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val truth: Truth? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val lengths: List<TrackLength>? = null,
)

/** See [IdentityScore]. */
@Serializable
data class Truth(
    val animals: Int,
    val identitySwitches: Int,
    val sharedTracks: Int,
    val missedFrames: Int,
    val animalFrames: Int,
)

/** From the frame in which the track got its number to the last in which its animal was seen. */
@Serializable
data class TrackLength(val track: Int, val label: String, val fromNanos: Long, val toNanos: Long)

/** Follows the animals of a clip. An `.mp4` takes its true animals from the box list of the same name beside it. */
fun track(input: File): TrackReport {
    if (input.extension == "json") return track(input.name, json.decodeFromString<BoxList>(input.readText()).scene())
    val truth = boxListBeside(input)?.scene().orEmpty().associateBy { it.time }
    val scene = mutableListOf<SceneFrame>()
    FfmpegFrameSource(input, Pace.AS_FAST_AS_POSSIBLE).start { frame ->
        scene += SceneFrame(frame.time, truth[frame.time]?.animals.orEmpty(), ColourBoxDetector.detect(frame))
    }
    return track(input.name, scene)
}

fun trackMobs(seeds: List<Int>): List<TrackReport> = seeds.flatMap { seed ->
    listOf(track("gate mob, seed $seed", SyntheticMobs.gate(seed)), track("two-way mob, seed $seed", SyntheticMobs.twoWay(seed)))
}

internal fun BoxList.scene() = frames.map { frame ->
    SceneFrame(
        time = FrameTime(frame.timeNanos),
        animals = frame.boxes.filter { it.animal != null }.associate { it.animal!! to it.toDetection().box },
        detections = frame.boxes.map(Box::toDetection),
    )
}

private fun track(name: String, scene: List<SceneFrame>): TrackReport {
    val tracker = Tracker()
    val lengths = sortedMapOf<Int, TrackLength>()
    fun update(time: FrameTime, detections: List<Detection>): List<Track> = tracker.update(time, detections).onEach {
        val from = lengths[it.id]?.fromNanos ?: time.nanos
        lengths[it.id] = TrackLength(it.id, it.label, from, it.lastSeen.nanos)
    }
    val score = IdentityScore.of(scene, ::update)
    val truth = Truth(score.animals, score.switches, score.sharedTracks, score.missedFrames, score.animalFrames)
    val isTruthKnown = score.animals > 0
    return TrackReport(
        input = name,
        frames = scene.size,
        tracks = score.tracks,
        truth = truth.takeIf { isTruthKnown },
        lengths = lengths.values.toList().takeUnless { isTruthKnown },
    )
}
