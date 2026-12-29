package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Track
import io.github.surpdeh.sheepcounter.counting.Tracker

/** One frame of a scene whose truth is known. */
data class SceneFrame(
    val time: FrameTime,
    /** The true box of each animal in view, by its number in the scene. */
    val animals: Map<Int, BoundingBox>,
    /** What the detector reports. */
    val detections: List<Detection>,
)

/** Drops frames so that no more than [framesPerSecond] are left, as a slow phone does. */
fun List<SceneFrame>.thinnedTo(framesPerSecond: Double): List<SceneFrame> {
    var kept = 0
    return filter { frame -> isDue(frame.time, first().time, kept, framesPerSecond).also { if (it) kept++ } }
}

/** Whether a phone that has done [kept] frames since [start] is ready for the frame at [time]. */
fun isDue(time: FrameTime, start: FrameTime, kept: Int, framesPerSecond: Double): Boolean =
    (time.nanos - start.nanos) / 1e9 * framesPerSecond >= kept - 1e-6

/**
 * How well tracks stay with the true animals.
 *
 * In each frame it pairs animals with visible tracks whose boxes overlap by half, as the MOT benchmarks do. A pair from the
 * last frame stays together while it still overlaps. The other pairs form in order of overlap.
 */
data class IdentityScore(
    val animals: Int,
    /** Track numbers in use, hidden or not. */
    val tracks: Int,
    /** How often an animal went on with another track number than it had before. */
    val switches: Int,
    /** Track numbers that covered more than one animal. */
    val sharedTracks: Int,
    /** Frames in which an animal was in view with no track on it, summed over the animals. */
    val missedFrames: Int,
    /** Frames in which an animal was in view, summed over the animals. */
    val animalFrames: Int,
) {
    companion object {
        fun of(scene: List<SceneFrame>, update: (FrameTime, List<Detection>) -> List<Track> = Tracker()::update): IdentityScore {
            val tracks = mutableSetOf<Int>()
            val trackOf = mutableMapOf<Int, Int>()
            val animalsOf = mutableMapOf<Int, MutableSet<Int>>()
            var switches = 0
            var missed = 0
            for (frame in scene) {
                val result = update(frame.time, frame.detections)
                result.mapTo(tracks) { it.id }
                val pairs = pair(frame.animals, result.filterNot { it.isHidden }, trackOf)
                for ((animal, track) in pairs) {
                    val before = trackOf.put(animal, track)
                    if (before != null && before != track) switches++
                    animalsOf.getOrPut(track) { mutableSetOf() } += animal
                }
                missed += frame.animals.size - pairs.size
            }
            return IdentityScore(
                animals = scene.flatMapTo(mutableSetOf()) { it.animals.keys }.size,
                tracks = tracks.size,
                switches = switches,
                sharedTracks = animalsOf.values.count { it.size > 1 },
                missedFrames = missed,
                animalFrames = scene.sumOf { it.animals.size },
            )
        }

        private const val SAME_ANIMAL = 0.5f

        private fun pair(animals: Map<Int, BoundingBox>, tracks: List<Track>, before: Map<Int, Int>): Map<Int, Int> {
            val candidates = animals.flatMap { (animal, box) ->
                tracks.map { Triple(animal, it.id, box.overlap(it.box)) }
            }.filter { it.third >= SAME_ANIMAL }
                .sortedWith(compareBy({ before[it.first] != it.second }, { -it.third }))
            val pairs = mutableMapOf<Int, Int>()
            val taken = mutableSetOf<Int>()
            for ((animal, track) in candidates) {
                if (animal !in pairs && taken.add(track)) pairs[animal] = track
            }
            return pairs
        }
    }
}

/** The shared area of two boxes over their joint area. */
internal fun BoundingBox.overlap(other: BoundingBox): Float {
    val width = minOf(right, other.right) - maxOf(left, other.left)
    val height = minOf(bottom, other.bottom) - maxOf(top, other.top)
    if (width <= 0 || height <= 0) return 0f
    val shared = width * height
    return shared / (area + other.area - shared)
}

internal val BoundingBox.area get() = (right - left) * (bottom - top)
