package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Direction
import io.github.surpdeh.sheepcounter.counting.FrameTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Mobs of a hundred animals, seen by a detector that makes the mistakes of a real one. There is no picture of them.
 *
 * The mistakes are guesses at how a detector fails, not measured from video of sheep. The same seed gives the same mob.
 */
object SyntheticMobs {
    /** One way and mostly one at a time, as through a gate. */
    fun gate(seed: Int): List<SceneFrame> {
        val random = Random(seed)
        val walkers = List(ANIMALS) { index ->
            Walker(random, depth = random.between(.4, .6), speed = random.between(2.3, 2.5), start = index * .56, unevenness = .05)
        }
        return film(walkers, seconds = 60.0, random)
    }

    /** Both ways and several abreast, so that near animals hide the far ones. */
    fun twoWay(seed: Int): List<SceneFrame> {
        val random = Random(seed)
        val walkers = List(ANIMALS) {
            val forward = random.nextDouble() < .65
            val speed = random.between(1.0, 3.0)
            Walker(random, depth = random.nextDouble(), speed = if (forward) speed else -speed, start = random.between(0.0, 55.0))
        }
        return film(walkers, seconds = 60.0, random)
    }

    /** More than a hundred animals detected in each frame, small and slow. It is for timing the tracker. */
    fun paddock(seed: Int): List<SceneFrame> {
        val random = Random(seed)
        val columns = 13
        val walkers = List(10 * columns) { index ->
            Walker(
                random,
                depth = (index / columns + random.between(0.0, .5)) / 10,
                speed = random.between(-.2, .2),
                firstX = (index % columns + random.between(.3, .7)) / columns,
                scale = .25,
            )
        }
        return film(walkers, seconds = 30.0, random)
    }

    private const val ANIMALS = 100
    private const val FRAMES_PER_SECOND = 11.0

    /**
     * [depth] goes from 0, far away, to 1, close by. [speed] is in body lengths a second, and is negative to the left. An
     * animal with no [firstX] walks into view at [start].
     */
    private class Walker(
        random: Random,
        depth: Double,
        private val speed: Double,
        private val start: Double = 0.0,
        firstX: Double? = null,
        scale: Double = 1.0,
        private val unevenness: Double = .33,
    ) {
        private val height = (.18 + .16 * depth) * random.between(.85, 1.15) * scale
        private val width = height * random.between(.65, .8)
        private val firstX = firstX ?: if (speed > 0) -width / 2 else 1 + width / 2
        private val feet = .45 + .5 * depth
        private val sway = random.between(0.0, 2 * PI)
        private val pace = random.between(.5, 1.0)
        val clarity = random.between(.55, .9)

        /** It speeds up and slows down by [unevenness], and wanders a little up and down. */
        fun boxAt(seconds: Double): BoundingBox? {
            val age = seconds - start
            if (age < 0) return null
            val walked = age + unevenness / pace * (sin(pace * age + sway) - sin(sway))
            val x = firstX + speed * width * walked
            val bottom = feet + .05 * height * sin(pace * age + sway)
            return clipped(x - width / 2, bottom - height, x + width / 2, bottom)
        }
    }

    private class Sight(val box: BoundingBox, val confidence: Double)

    private fun film(walkers: List<Walker>, seconds: Double, random: Random): List<SceneFrame> {
        val frames = mutableListOf<SceneFrame>()
        var time = 0.0
        while (time < seconds) {
            val animals = buildMap {
                walkers.forEachIndexed { index, walker -> walker.boxAt(time)?.let { put(index, it) } }
            }
            val found = detect(animals.map { (index, box) -> box to walkers[index].clarity }, random)
            frames += SceneFrame(FrameTime((time * 1e9).toLong()), animals, found)
            val isLate = random.nextDouble() < .02
            time += random.between(.7, 1.3) * (if (isLate) 3 else 1) / FRAMES_PER_SECOND
        }
        return frames
    }

    private fun detect(animals: List<Pair<BoundingBox, Double>>, random: Random): List<Detection> {
        val nearestFirst = animals.sortedByDescending { (box, _) -> box.bottom }
        val sights = nearestFirst.mapIndexedNotNull { index, (box, clarity) ->
            see(box, clarity, nearestFirst.take(index).map { it.first }, random)
        }.toMutableList()
        if (random.nextDouble() < .02) sights += falseSight(random)

        val kept = mutableListOf<Sight>()
        for (sight in sights.sortedByDescending { it.confidence }) {
            val rival = kept.indexOfFirst { it.box.overlap(sight.box) > .5f }
            if (rival == -1) {
                kept += sight
            } else if (random.nextDouble() < .3) {
                kept[rival] = kept[rival].let { Sight(it.box.around(sight.box), it.confidence) }
            }
        }
        return kept.map { Detection(it.box, if (random.nextDouble() < .1) "cow" else "sheep", it.confidence.toFloat()) }
    }

    /** Animals that are nearer cover [box]. The detector then doubts it, and often draws only the part that shows. */
    private fun see(box: BoundingBox, clarity: Double, nearer: List<BoundingBox>, random: Random): Sight? {
        val covered = nearer.maxOfOrNull { box.shareUnder(it) } ?: 0f
        val confidence = (clarity - .7 * covered + .07 * random.gaussian()).coerceAtMost(.95)
        if (covered > .85 || confidence < .1 || random.nextDouble() < .03) return null
        val part = if (random.nextDouble() < .5) box.visibleBeside(nearer) ?: return null else box
        val width = part.right - part.left
        val height = part.bottom - part.top
        val jittered = clipped(
            part.left + .03 * width * random.gaussian(),
            part.top + .03 * height * random.gaussian(),
            part.right + .03 * width * random.gaussian(),
            part.bottom + .03 * height * random.gaussian(),
        )
        return jittered?.let { Sight(it, confidence) }
    }

    private fun falseSight(random: Random): Sight {
        val x = random.between(.1, .9)
        val y = random.between(.3, .9)
        val box = BoundingBox((x - .06).toFloat(), (y - .1).toFloat(), (x + .06).toFloat(), (y + .1).toFloat())
        return Sight(box, random.between(.25, .45))
    }

    private fun BoundingBox.shareUnder(other: BoundingBox): Float {
        val width = minOf(right, other.right) - maxOf(left, other.left)
        val height = minOf(bottom, other.bottom) - maxOf(top, other.top)
        return if (width <= 0 || height <= 0) 0f else width * height / area
    }

    /** What is left beside the boxes in front that cover more than 60% of the height. */
    private fun BoundingBox.visibleBeside(nearer: List<BoundingBox>): BoundingBox? {
        var left = left
        var right = right
        for (other in nearer) {
            if (minOf(bottom, other.bottom) - maxOf(top, other.top) < .6f * (bottom - top)) continue
            if (other.left <= left && other.right > left) left = other.right
            if (other.right >= right && other.left < right) right = other.left
        }
        return clipped(left.toDouble(), top.toDouble(), right.toDouble(), bottom.toDouble())
    }

    private fun BoundingBox.around(other: BoundingBox) =
        BoundingBox(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    /** Null when next to nothing is in the frame. */
    private fun clipped(left: Double, top: Double, right: Double, bottom: Double): BoundingBox? {
        val inside = listOf(left, top, right, bottom).map { it.coerceIn(0.0, 1.0).toFloat() }
        return if (inside[2] - inside[0] < .01f || inside[3] - inside[1] < .01f) null else BoundingBox(inside[0], inside[1], inside[2], inside[3])
    }

    private fun Random.between(from: Double, to: Double) = from + (to - from) * nextDouble()

    private fun Random.gaussian() = sqrt(-2 * ln(1 - nextDouble())) * cos(2 * PI * nextDouble())
}

/** An animal of a scene that passed the middle of the frame. [direction] is forward when it went to the right. */
data class ScenePassing(val time: FrameTime, val animal: Int, val box: BoundingBox, val direction: Direction)

/** An animal passes when all of its box is over the middle. */
fun List<SceneFrame>.truePassings(): List<ScenePassing> {
    val sideOf = mutableMapOf<Int, Direction>()
    return flatMap { frame ->
        frame.animals.mapNotNull { (animal, box) ->
            val side = if (box.left > .5f) Direction.FORWARD else if (box.right < .5f) Direction.BACKWARD else return@mapNotNull null
            val before = sideOf.put(animal, side)
            if (before != null && before != side) ScenePassing(frame.time, animal, box, side) else null
        }
    }
}

/** Animals that passed the middle of the frame to the right, minus those that passed it to the left. */
fun List<SceneFrame>.trueTally(): Int = truePassings().sumOf { it.direction.step }
