package io.github.surpdeh.sheepcounter.counting

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sign

/** One animal followed between frames, as it was at one frame. */
data class Track(
    /** Counts from 1, and is never used again. */
    val id: Int,
    /** Smoothed, for working out how the animal moves. While the animal is hidden, it is where the animal should be. */
    val box: BoundingBox,
    /** What the detector found in this frame, for drawing. Null while the animal is hidden. */
    val seenBox: BoundingBox?,
    /** Frame widths a second. */
    val velocityX: Float,
    /** Frame heights a second. */
    val velocityY: Float,
    /** The label that most of its detections had. */
    val label: String,
    val lastSeen: FrameTime,
) {
    val isHidden get() = seenBox == null
}

/** A box length is the track's own box width across the frame, and its own box height down the frame. */
@Serializable
data class TrackerConfig(
    /** The confidence that a detection needs to start a track, or to find a hidden one again. */
    val strongConfidence: Float = 0.25f,
    /** The confidence that a detection needs to continue a track that was seen in the last frame. */
    val weakConfidence: Float = 0.10f,
    /** A track gets its number when it has been seen in this many frames in a row. */
    val confirmFrames: Int = 2,
    /** How long a track lives after it was last seen. */
    val maxHiddenSeconds: Double = 2.0,
    /** How far a whole box strays from the animal: the standard deviation, in box lengths. */
    val boxNoise: Double = 0.05,
    /** How freely an animal changes speed: the variance it gains in a second, in (box lengths a second) squared. */
    val speedNoise: Double = 1.0,
    /** The standard deviation of the speed of an animal that was seen once, in box lengths a second. */
    val firstSpeed: Double = 2.5,
    /** The time in which a track takes on 63% of a growth of its box. Short, because a box grows as the animal comes into view. */
    val growSeconds: Double = 0.05,
    /** The same for a box that shrinks. Longer, because a box shrinks when the animal is partly covered. */
    val shrinkSeconds: Double = 1.0,
    /** The furthest that a detection may be from the expected place, in standard deviations. */
    val maxDistance: Double = 4.0,
    /**
     * What a width or height that is 2.7 times too large or small adds to the cost of a match. There is no limit on the
     * difference, because an animal that comes out from behind another first shows as a sliver.
     */
    val sizeCost: Double = 1.5,
    /** A match that costs this much is no better than no match. */
    val unmatchedCost: Double = 6.0,
    /** The furthest that an animal may be from its last place, in box lengths, when it is not where it should be. */
    val turnReach: Double = 0.7,
)

/**
 * Gives each animal one number for as long as it is in view, also when it is hidden for a moment.
 *
 * It expects each animal to keep its speed, and matches the detections to the places where the tracks should be. It does
 * not compare labels, so an animal that looks like a sheep and then a cow stays one animal.
 *
 * Not safe to use on two threads at once.
 */
class Tracker(private val config: TrackerConfig = TrackerConfig()) {
    private var tracks = emptyList<MovingTrack>()
    private var lastTime: FrameTime? = null
    private var nextId = 1

    /** The tracks that the last update gave up on although they were last seen clear of the frame's edges. */
    var lost = emptySet<Int>()
        private set

    /**
     * Returns every confirmed track, in the order of their numbers. A track that is missing from the next result has
     * ended. Frame times strictly increase.
     */
    fun update(time: FrameTime, detections: List<Detection>): List<Track> {
        val seconds = lastTime?.let { (time.nanos - it.nanos) / 1e9 } ?: 0.0
        lastTime = time
        tracks.forEach { it.predict(seconds) }

        val (strong, others) = detections.partition { it.confidence >= config.strongConfidence }
        val weak = others.filter { it.confidence >= config.weakConfidence }
        val unexpected = match(tracks, strong, time) { it.motion }
        match(tracks.filter { it.isExpected }, weak, time) { it.motion }
        // An animal that turns sharply is not where it should be, but it is still close to where it was.
        val new = match(tracks.filter { it.isExpected }, unexpected, time, config.turnReach) { it.turned(seconds) }

        tracks.forEach { it.endFrame() }
        val (alive, ended) = tracks.partition { it.isAlive }
        lost = ended.filterNot { it.wasAtEdge }.mapNotNullTo(mutableSetOf()) { it.id }
        tracks = alive + new.map { MovingTrack(it, time) }
        return tracks.mapNotNull { it.snapshot() }
    }

    /** Matches at the lowest total cost, and returns the detections that are left over. */
    private fun match(
        tracks: List<MovingTrack>,
        detections: List<Detection>,
        time: FrameTime,
        reach: Double = Double.POSITIVE_INFINITY,
        motionOf: (MovingTrack) -> Motion,
    ): List<Detection> {
        val motions = tracks.map(motionOf)
        val detectionOf = assign(tracks.size, detections.size, config.unmatchedCost) { track, detection ->
            motions[track].cost(detections[detection].box, reach)
        }
        tracks.forEachIndexed { index, track ->
            if (detectionOf[index] >= 0) track.follow(motions[index], detections[detectionOf[index]], time)
        }
        val matched = detectionOf.toSet()
        return detections.filterIndexed { index, _ -> index !in matched }
    }

    private enum class Sight { EXPECTED, SEEN, HIDDEN }

    private inner class MovingTrack(first: Detection, time: FrameTime) {
        var motion = Motion(first.box)
            private set
        private var sight = Sight.SEEN
        private var lastSeen = time
        private var lastBox = first.box
        private var seenBox: BoundingBox? = first.box
        private var lastSeenBox = first.box
        private var secondsHidden = 0.0
        private var framesSeen = 1
        var id: Int? = null
            private set
        private val labels = linkedMapOf(first.label to 1)

        /** It was seen in the last frame, and not yet in this one. */
        val isExpected get() = sight == Sight.EXPECTED

        fun predict(seconds: Double) {
            if (sight == Sight.SEEN) sight = Sight.EXPECTED
            secondsHidden += seconds
            motion.predict(seconds)
        }

        /** The motion of an animal that could have gone any way since the last frame. */
        fun turned(seconds: Double) = Motion(lastBox).apply { predict(seconds) }

        fun follow(motion: Motion, detection: Detection, time: FrameTime) {
            motion.follow(detection.box, secondsHidden)
            this.motion = motion
            lastBox = motion.box
            seenBox = detection.box
            lastSeenBox = detection.box
            sight = Sight.SEEN
            lastSeen = time
            secondsHidden = 0.0
            framesSeen++
            labels.merge(detection.label, 1, Int::plus)
            if (id == null && framesSeen >= config.confirmFrames) id = nextId++
        }

        fun endFrame() {
            if (sight != Sight.EXPECTED) return
            sight = Sight.HIDDEN
            seenBox = null
        }

        val wasAtEdge: Boolean
            get() = with(lastSeenBox) { minOf(left, top) < EDGE || maxOf(right, bottom) > 1 - EDGE }

        val isAlive: Boolean
            get() = when {
                sight == Sight.SEEN -> true
                id == null -> false
                else -> secondsHidden <= config.maxHiddenSeconds && motion.isInFrame
            }

        fun snapshot(): Track? = id?.let { id ->
            Track(
                id = id,
                box = motion.box,
                seenBox = seenBox,
                velocityX = motion.x.speed.toFloat(),
                velocityY = motion.y.speed.toFloat(),
                label = labels.maxBy { it.value }.key,
                lastSeen = lastSeen,
            )
        }
    }

    /** Where a box is and how it moves. */
    private inner class Motion(box: BoundingBox) {
        val x = Axis(box.left, box.right)
        val y = Axis(box.top, box.bottom)

        val box get() = BoundingBox(x.low, y.low, x.high, y.high)
        val isInFrame get() = x.centre in 0.0..1.0 && y.centre in 0.0..1.0

        fun predict(seconds: Double) {
            x.predict(seconds)
            y.predict(seconds)
        }

        fun follow(box: BoundingBox, seconds: Double) {
            x.follow(box.left, box.right, seconds)
            y.follow(box.top, box.bottom, seconds)
        }

        /**
         * How badly [box] fits. A track with a sure place beats one that could be anywhere. Nothing further away than
         * [reach], in box lengths, fits.
         */
        fun cost(box: BoundingBox, reach: Double): Double {
            val across = x.fit(box.left, box.right)
            val down = y.fit(box.top, box.bottom)
            if (across.distance > reach || down.distance > reach) return Double.POSITIVE_INFINITY
            val distanceSquared = across.distanceSquared + down.distanceSquared
            if (distanceSquared > config.maxDistance * config.maxDistance) return Double.POSITIVE_INFINITY
            return distanceSquared + ln(across.variance) + ln(down.variance) +
                config.sizeCost * (across.sizeChange + down.sizeChange)
        }
    }

    /** [distance] is in box lengths. [sizeChange] is the logarithm of the ratio, so that half and double are alike. */
    private class Fit(val distance: Double, val variance: Double, val sizeChange: Double) {
        /** In variances. */
        val distanceSquared get() = distance * distance / variance
    }

    /**
     * The place, speed and size of a box along one side of the frame. It is a Kalman filter for constant speed, whose
     * variances are in box lengths, so that near and distant animals are treated alike.
     */
    private inner class Axis(low: Float, high: Float) {
        var centre = (low + high) / 2.0
            private set
        var speed = 0.0
            private set
        private var size = sizeOf(low, high)
        private var centreVariance = config.boxNoise * config.boxNoise
        private var covariance = 0.0
        private var speedVariance = config.firstSpeed * config.firstSpeed

        val low get() = (centre - size / 2).toFloat()
        val high get() = (centre + size / 2).toFloat()

        fun predict(seconds: Double) {
            centre += speed * seconds
            centreVariance += seconds * (2 * covariance + seconds * speedVariance) +
                config.speedNoise * seconds * seconds * seconds / 3
            covariance += seconds * speedVariance + config.speedNoise * seconds * seconds / 2
            speedVariance += config.speedNoise * seconds
        }

        fun fit(low: Float, high: Float): Fit {
            val variance = centreVariance + boxVariance(low, high)
            return Fit(abs((low + high) / 2.0 - centre) / size, variance, abs(ln(sizeOf(low, high) / size)))
        }

        fun follow(low: Float, high: Float, seconds: Double) {
            val variance = centreVariance + boxVariance(low, high)
            val centreGain = centreVariance / variance
            val speedGain = covariance / variance
            val off = unexplained((low + high) / 2.0 - centre, covered = size - sizeOf(low, high))
            centre += centreGain * off
            speed += speedGain * off
            speedVariance -= speedGain * covariance
            covariance -= centreGain * covariance
            centreVariance -= centreGain * centreVariance
            val change = sizeOf(low, high) - size
            size += change * (1 - exp(-seconds / if (change > 0) config.growSeconds else config.shrinkSeconds))
        }

        /**
         * A box that is partly covered shrinks, and its centre moves by up to half of what it lost. That part of a move
         * says nothing about the speed. Without this, an animal seems to slow down as it goes behind another.
         */
        private fun unexplained(off: Double, covered: Double): Double =
            sign(off) * maxOf(0.0, abs(off) - maxOf(0.0, covered) / 2)

        /** The less a box is like the track in size, the less it says about the place. */
        private fun boxVariance(low: Float, high: Float): Double {
            val deviation = config.boxNoise + abs(sizeOf(low, high) / size - 1) / 2
            return deviation * deviation
        }

        private fun sizeOf(low: Float, high: Float) = maxOf((high - low).toDouble(), SMALLEST_SIZE)
    }

    private companion object {
        /** A thousandth of the frame. It keeps an empty box from dividing by zero. */
        const val SMALLEST_SIZE = 1e-3

        /** A box this close to the edge of the frame may belong to an animal that is walking out. */
        const val EDGE = 0.01f
    }
}
