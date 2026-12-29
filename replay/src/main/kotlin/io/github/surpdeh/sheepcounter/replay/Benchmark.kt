package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.CountingEngine
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Direction
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Unresolved
import io.github.surpdeh.sheepcounter.testing.CountMistakes
import io.github.surpdeh.sheepcounter.testing.CountedPassing
import io.github.surpdeh.sheepcounter.testing.IdentityScore
import io.github.surpdeh.sheepcounter.testing.Passing
import io.github.surpdeh.sheepcounter.testing.SceneFrame
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import io.github.surpdeh.sheepcounter.testing.SyntheticMobs
import io.github.surpdeh.sheepcounter.testing.truePassings
import java.io.File
import kotlin.math.IEEErem
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/** A line of the set that `score` reads. */
@Serializable
private data class SetEntry(
    val clip: String,
    val place: String,
    /** The box list, in the folder of the set. */
    val boxes: String,
    /** The way that counts as forward, clockwise from right. */
    val forwardDegrees: Double,
    val trueTally: Int,
    /** Null when only the total is known. */
    val passings: List<MarkedPassing>? = null,
)

/** Where and when a person saw an animal pass. [x] and [y] are fractions of the picture. */
@Serializable
data class MarkedPassing(val seconds: Double, val x: Double, val y: Double, val direction: String)

/** A clip, what a detector found in it, and the truth about it. */
class BenchmarkClip(
    val name: String,
    val place: String,
    val width: Int,
    val height: Int,
    val scene: List<SceneFrame>,
    val forwardDegrees: Double,
    val trueTally: Int,
    val passings: List<MarkedPassing>?,
) {
    init {
        require(trueTally != 0) { "$name: the true count is 0, so an error cannot be a share of it" }
        require(passings == null || passings.sumOf { it.way().step } == trueTally) { "$name: the marks do not add up to the true count" }
    }
}

/** Numbers only, so that it can be shown in public. The same input gives the same report. */
@Serializable
data class BenchmarkReport(val summaries: List<Summary>, val clips: List<ClipScore>)

@Serializable
data class Summary(
    val place: String,
    val clips: Int,
    /** The size of the error in each clip, as a share of its true count, averaged over the clips. */
    val averageErrorPercent: Double,
    val within1Percent: Int,
    val within1PercentShare: Double,
)

@Serializable
data class ClipScore(
    val clip: String,
    val place: String,
    val frames: Int,
    val trueTally: Int,
    /** In the forward direction of the truth. */
    val tally: Int,
    /** The app took the other way for forward, so it showed this tally with the opposite sign. */
    val isReversed: Boolean,
    val error: Int,
    val errorPercent: Double,
    /** These four are null when only the true total is known. See [CountMistakes]. */
    val missed: Int?,
    val doubleCounts: Int?,
    val falseCounts: Int?,
    val wrongDirection: Int?,
    /** Null when the animals have no names in the box list, as in every real clip. */
    val identitySwitches: Int?,
    /** Lost from view before the line, and so not counted. */
    val unresolved: Int,
)

fun readClips(set: File): List<BenchmarkClip> = json.decodeFromString<List<SetEntry>>(set.readText()).map { entry ->
    val boxes = json.decodeFromString<BoxList>(set.resolveSibling(entry.boxes).readText())
    with(entry) { BenchmarkClip(clip, place, boxes.width, boxes.height, boxes.scene(), forwardDegrees, trueTally, passings) }
}

fun mobClips(seeds: List<Int>): List<BenchmarkClip> = seeds.flatMap { seed ->
    listOf(
        mobClip("gate mob, seed $seed", "gate", SyntheticMobs.gate(seed)),
        mobClip("two-way mob, seed $seed", "paddock", SyntheticMobs.twoWay(seed)),
    )
}

private fun mobClip(name: String, place: String, scene: List<SceneFrame>): BenchmarkClip {
    val passings = scene.truePassings().map {
        val (x, y) = it.box.middle()
        MarkedPassing(it.time.nanos / 1e9, x, y, it.direction.name.lowercase())
    }
    return BenchmarkClip(
        name, place, SyntheticClip.WIDTH, SyntheticClip.HEIGHT, scene,
        forwardDegrees = 0.0, trueTally = passings.sumOf { it.way().step }, passings,
    )
}

fun benchmark(clips: List<BenchmarkClip>): BenchmarkReport {
    require(clips.isNotEmpty()) { "There are no clips to score" }
    val scores = clips.map(::score)
    val places = scores.groupBy { it.place }.toSortedMap().map { (place, scores) -> summarise(place, scores) }
    return BenchmarkReport(listOf(summarise("all", scores)) + places, scores)
}

private fun summarise(place: String, scores: List<ClipScore>): Summary {
    val good = scores.count { abs(it.error) * 100 <= abs(it.trueTally) }
    val average = scores.map { abs(it.error) * 100.0 / abs(it.trueTally) }.average()
    return Summary(place, scores.size, rounded(average), good, rounded(good * 100.0 / scores.size))
}

private fun score(clip: BenchmarkClip): ClipScore {
    val line = Axes(clip)
    val engine = CountingEngine()
    val boxes = mutableMapOf<Pair<Int, FrameTime>, BoundingBox>()
    val crossings = mutableListOf<Crossing>()
    var unresolved = 0
    for (sceneFrame in clip.scene) {
        val frame = object : Frame {
            override val time = sceneFrame.time
            override val width = clip.width
            override val height = clip.height
        }
        val result = engine.update(frame, sceneFrame.detections)
        result.tracks.associateTo(boxes) { (it.id to frame.time) to it.box }
        result.events.filterIsInstanceTo(crossings)
        unresolved += result.events.count { it is Unresolved }
    }

    val isReversed = engine.progress.travelDegrees?.let { abs((it - clip.forwardDegrees).IEEErem(360.0)) > 90 } ?: false
    val tally = engine.current.tally * if (isReversed) -1 else 1
    val mistakes = clip.passings?.let { passings ->
        val counted = crossings.map { crossing ->
            val direction = if (isReversed) crossing.direction.opposite() else crossing.direction
            val box = boxes.getValue(crossing.trackId to crossing.time)
            val (x, y) = box.middle()
            CountedPassing(Passing(crossing.time, line.along(x, y), direction), line.bodyLength(box))
        }
        CountMistakes.of(passings.map { Passing(FrameTime((it.seconds * 1e9).toLong()), line.along(it.x, it.y), it.way()) }, counted)
    }
    return ClipScore(
        clip = clip.name,
        place = clip.place,
        frames = clip.scene.size,
        trueTally = clip.trueTally,
        tally = tally,
        isReversed = isReversed,
        error = tally - clip.trueTally,
        errorPercent = rounded((tally - clip.trueTally) * 100.0 / abs(clip.trueTally)),
        missed = mistakes?.missed,
        doubleCounts = mistakes?.doubleCounts,
        falseCounts = mistakes?.falseCounts,
        wrongDirection = mistakes?.wrongDirection,
        identitySwitches = IdentityScore.of(clip.scene).takeIf { it.animals > 0 }?.switches,
        unresolved = unresolved,
    )
}

/** Turns places in the picture into places on the true line, in frame heights. */
private class Axes(clip: BenchmarkClip) {
    private val aspect = clip.width.toDouble() / clip.height
    private val lineX = -sin(Math.toRadians(clip.forwardDegrees))
    private val lineY = cos(Math.toRadians(clip.forwardDegrees))

    fun along(x: Double, y: Double) = (x - .5) * aspect * lineX + (y - .5) * lineY

    fun bodyLength(box: BoundingBox) = sqrt((box.right - box.left) * aspect * (box.bottom - box.top))
}

private fun MarkedPassing.way() = Direction.valueOf(direction.uppercase())

private fun Direction.opposite() = if (this == Direction.FORWARD) Direction.BACKWARD else Direction.FORWARD

private fun BoundingBox.middle() = (left + right) / 2.0 to (top + bottom) / 2.0

private fun rounded(value: Double) = (value * 100).roundToInt() / 100.0
