package io.github.surpdeh.sheepcounter.counting

import kotlinx.serialization.Serializable
import java.util.SortedMap
import kotlin.math.IEEErem
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** A body length is the square root of the area of an animal's box, so that near and distant animals are treated alike. */
@Serializable
data class CountingConfig(
    /** How far the middle of an animal has to be from the line to be on one side of it, in body lengths. */
    val deadBand: Double = 0.25,
    /** An animal slower than this, in body lengths a second, says nothing about the direction of travel. */
    val slowestWalk: Double = 0.3,
    /** How near the counting point an animal has to be to count for much: a standard deviation, in frame heights. */
    val pointReach: Double = 0.3,
    /** The time after which a movement counts for 37% of a new one. */
    val memorySeconds: Double = 3.0,
    /** The direction is known once the animals have walked this far, in body lengths at the counting point. */
    val leastWalk: Double = 0.5,
    /** How well the animals have to agree on the axis they walk along: 1 is wholly, and 0 is all ways alike. */
    val leastAgreement: Double = 0.5,
    /** The line locks when the direction has stayed within this angle, whichever end of it is forward. */
    val steadyDegrees: Double = 15.0,
    /** For how long it has to stay there. */
    val steadySeconds: Double = 0.75,
    /** How much of the past is counted when the line locks. */
    val historySeconds: Double = 60.0,
)

/** What a new engine needs to go on with a count. [travelDegrees] is null until the line is locked. */
data class Progress(val tally: Int = 0, val travelDegrees: Float? = null)

/** The state of the count at one frame. */
data class CountedFrame(
    val tracks: List<Track>,
    /** The animals that the tally includes: they went forward over the line, and have not come back. */
    val countedTracks: Set<Int>,
    /**
     * The direction of travel in the picture, clockwise from right, or null while it is unknown. The line is at right
     * angles to it, through the middle of the frame.
     */
    val travelDegrees: Float?,
    /** Nothing is counted before the line is locked. */
    val isLocked: Boolean,
    /** Forward crossings minus backward crossings, so it can be negative. */
    val tally: Int,
    /** What this frame settled, usually nothing. The frame that locks the line also reports earlier crossings. */
    val events: List<CountEvent>,
)

/**
 * Counts the animals that pass a line through the counting point, which is the middle of the frame.
 *
 * It first finds the direction in which the animals near the counting point walk, and locks the line at right angles to
 * it. Then it counts, starting with the animals that passed before the line was locked.
 *
 * An animal passes when it is seen on one side of the line and later on the other. It does not matter whether it was seen
 * on the line.
 *
 * Not safe to use on two threads at once.
 */
class CountingEngine(private val config: CountingConfig = CountingConfig(), saved: Progress = Progress()) {
    private var tracker = Tracker()
    private var count = Count(saved)

    /** Goes on counting as if there had been no reset, so that [undoReset] also has what passed since. */
    private var beforeReset: Count? = null
    private var lastTime: FrameTime? = null

    /** The state after the last call. */
    var current = count.at(emptyList(), emptyList())
        private set

    val progress get() = count.progress()

    /** Frame times strictly increase. */
    fun update(frame: Frame, detections: List<Detection>): CountedFrame {
        val time = frame.time
        val seconds = lastTime?.let { time.secondsSince(it) } ?: 0.0
        lastTime = time
        val tracks = tracker.update(time, detections)
        val sightings = tracks.filterNot { it.isHidden }.associate { it.id to Sighting(it, frame) }
        val ids = tracks.mapTo(mutableSetOf()) { it.id }
        beforeReset?.update(time, seconds, sightings, ids)
        return show(tracks, count.update(time, seconds, sightings, ids))
    }

    /**
     * Sets the tally to zero and finds the direction again. An animal that has not passed yet can still be counted.
     * [undoReset] takes it back, unless [canUndo] is false. In that case an earlier reset can still be undone.
     */
    fun reset(canUndo: Boolean = true) {
        val old = count
        count = old.startOver()
        if (canUndo) beforeReset = old
        show(current.tracks)
    }

    /** Makes it as if the last reset had not happened. Does nothing when there is none to undo. */
    fun undoReset() {
        count = beforeReset ?: return
        beforeReset = null
        show(current.tracks)
    }

    fun forgetReset() {
        beforeReset = null
    }

    /** Call this when the camera was away, because the animals it shows next are not the ones it showed last. */
    fun forgetAnimals() {
        tracker = Tracker()
        lastTime = null
        count = Count(count.progress())
        beforeReset = beforeReset?.let { Count(it.progress()) }
        show(emptyList())
    }

    private fun show(tracks: List<Track>, events: List<CountEvent> = emptyList()) =
        count.at(tracks, events).also { current = it }

    private inner class Count(saved: Progress, private val paths: SortedMap<Int, Path> = sortedMapOf()) {
        var tally = saved.tally
            private set
        var line = saved.travelDegrees?.let { Line(it.toDouble()) }
            private set
        private val travel = Travel()

        fun progress() = Progress(tally, line?.travelDegrees)

        fun startOver() = Count(Progress(), paths.filterValues { !it.hasEnded }.mapValuesTo(sortedMapOf()) { it.value.startOver() })

        fun update(time: FrameTime, seconds: Double, sightings: Map<Int, Sighting>, ids: Set<Int>): List<CountEvent> {
            val events = mutableListOf<CountEvent>()
            for ((id, sighting) in sightings) events += paths.getOrPut(id) { Path(id, time) }.see(sighting, line)
            for (path in paths.values) if (path.id !in ids) events += path.end(time, isLost = path.id in tracker.lost, line)
            if (line == null) {
                travel.follow(sightings.values, time, seconds)
                if (travel.isSteady(time)) events += lock(time)
            }
            paths.values.removeIf { it.isForgotten(time, line) }
            events.forEach { if (it is Crossing) tally += it.direction.step }
            return events
        }

        private fun lock(time: FrameTime): List<CountEvent> {
            val locked = Line(checkNotNull(travel.degrees))
            line = locked
            return paths.values.flatMap { it.replay(locked) }.sortedBy { it.time } + LineLocked(time, locked.travelDegrees)
        }

        fun at(tracks: List<Track>, events: List<CountEvent>) = CountedFrame(
            tracks = tracks,
            countedTracks = tracks.mapNotNullTo(mutableSetOf()) { track -> track.id.takeIf { id -> (paths[id]?.net ?: 0) > 0 } },
            travelDegrees = line?.travelDegrees ?: travel.degrees?.toFloat(),
            isLocked = line != null,
            tally = tally,
            events = events,
        )
    }

    /** Where an animal was seen, in frame heights from the counting point. */
    private class Sighting(track: Track, frame: Frame) {
        private val aspect = frame.width.toDouble() / frame.height
        val time = frame.time
        val x = ((track.box.left + track.box.right) / 2 - .5) * aspect
        val y = (track.box.top + track.box.bottom) / 2 - .5
        val bodyLength = sqrt((track.box.right - track.box.left) * aspect * (track.box.bottom - track.box.top))

        /** In body lengths a second. */
        val velocityX = track.velocityX * aspect / bodyLength
        val velocityY = track.velocityY / bodyLength
    }

    private inner class Line(degrees: Double) {
        val travelDegrees = degrees.toFloat()
        private val forwardX = cos(Math.toRadians(degrees))
        private val forwardY = sin(Math.toRadians(degrees))

        /** The side of the line that the animal is on, named after the way that leads there. Null close to the line. */
        fun sideOf(sighting: Sighting): Direction? {
            val past = (sighting.x * forwardX + sighting.y * forwardY) / sighting.bodyLength
            return when {
                past > config.deadBand -> Direction.FORWARD
                past < -config.deadBand -> Direction.BACKWARD
                else -> null
            }
        }
    }

    /** The way of one animal over the line, or, while there is no line, all that is needed to work it out later. */
    private inner class Path(val id: Int, private var lastSeen: FrameTime) {
        /** With a line, only the last sighting that was clear of it. */
        private val sightings = ArrayDeque<Sighting>()

        /** See [Tracker.lost]. */
        private var lostAt: FrameTime? = null
        private var side: Direction? = null

        var net = 0
            private set

        var hasEnded = false
            private set

        fun see(sighting: Sighting, line: Line?): List<Crossing> {
            lastSeen = sighting.time
            if (line == null) {
                sightings += sighting
                return emptyList()
            }
            val newSide = line.sideOf(sighting) ?: return emptyList()
            val oldSide = side
            side = newSide
            sightings.clear()
            sightings += sighting
            if (oldSide == null || oldSide == newSide) return emptyList()
            net += newSide.step
            return listOf(Crossing(sighting.time, id, newSide))
        }

        fun end(time: FrameTime, isLost: Boolean, line: Line?): List<Unresolved> {
            if (hasEnded) return emptyList()
            hasEnded = true
            if (isLost) lostAt = time
            return if (line == null) emptyList() else unresolved()
        }

        /** Goes over the sightings from before there was a line. */
        fun replay(line: Line): List<CountEvent> {
            val past = sightings.toList()
            sightings.clear()
            return past.flatMap { see(it, line) } + unresolved()
        }

        private fun unresolved(): List<Unresolved> {
            val time = lostAt ?: return emptyList()
            return if (side == Direction.BACKWARD) listOf(Unresolved(time, id, lastSeen)) else emptyList()
        }

        fun isForgotten(time: FrameTime, line: Line?): Boolean {
            if (line != null) return hasEnded
            while (sightings.size > 1 && time.secondsSince(sightings.first().time) > config.historySeconds) sightings.removeFirst()
            return hasEnded && time.secondsSince(lastSeen) > config.historySeconds
        }

        /** The same animal for a new count, which knows only where it was last. */
        fun startOver(): Path {
            val last = sightings.lastOrNull()
            return Path(id, lastSeen).also { if (last != null) it.sightings += last }
        }
    }

    /**
     * The direction in which the animals walk, on average.
     *
     * Animals that walk opposite ways cancel out in that average, but agree on where the line goes. So the line follows
     * from the axis that they share, and only the choice of its forward end follows from the average.
     */
    private inner class Travel {
        /** In body lengths, weighted towards the counting point and the present. */
        private var walked = 0.0

        /** The average direction, times [walked]. */
        private var netX = 0.0
        private var netY = 0.0

        /** The same with each angle doubled, which makes opposite ways equal. */
        private var axisX = 0.0
        private var axisY = 0.0

        private var steadyDegrees = 0.0
        private var steadySince: FrameTime? = null

        /** Clockwise from right, or null while it is unknown. */
        var degrees: Double? = null
            private set

        fun follow(sightings: Collection<Sighting>, time: FrameTime, seconds: Double) {
            val kept = exp(-seconds / config.memorySeconds)
            walked *= kept
            netX *= kept
            netY *= kept
            axisX *= kept
            axisY *= kept
            for (sighting in sightings) {
                val speed = hypot(sighting.velocityX, sighting.velocityY)
                if (speed < config.slowestWalk) continue
                val distance = hypot(sighting.x, sighting.y) / config.pointReach
                val length = speed * seconds * exp(-distance * distance / 2)
                val angle = atan2(sighting.velocityY, sighting.velocityX)
                walked += length
                netX += length * cos(angle)
                netY += length * sin(angle)
                axisX += length * cos(2 * angle)
                axisY += length * sin(2 * angle)
            }
            degrees = if (walked >= config.leastWalk && hypot(axisX, axisY) >= config.leastAgreement * walked) forward() else null
            val now = degrees
            if (now == null) {
                steadySince = null
            } else if (steadySince == null || abs((now - steadyDegrees).IEEErem(180.0)) > config.steadyDegrees) {
                steadyDegrees = now
                steadySince = time
            }
        }

        private fun forward(): Double {
            val axis = atan2(axisY, axisX) / 2
            val isForward = netX * cos(axis) + netY * sin(axis) >= 0
            return Math.toDegrees(if (isForward) axis else axis + PI).mod(360.0)
        }

        fun isSteady(time: FrameTime) = steadySince?.let { time.secondsSince(it) >= config.steadySeconds } ?: false
    }

    private fun FrameTime.secondsSince(earlier: FrameTime) = (nanos - earlier.nanos) / 1e9
}
