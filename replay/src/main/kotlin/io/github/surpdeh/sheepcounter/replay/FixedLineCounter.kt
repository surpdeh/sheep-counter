package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Counter
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Direction
import io.github.surpdeh.sheepcounter.counting.FrameTime
import kotlin.math.hypot

/**
 * A stand-in until the counting engine (#12) exists. It does not use the tracker. It joins each box to
 * the nearest one in the last frame, and counts over an upright line in the middle, with left to right as forward.
 * It forgets a box as soon as it is hidden, so it miscounts the harder clips.
 */
class FixedLineCounter : Counter {
    private class Track(val id: Int, var box: BoundingBox, var side: Direction?)

    private var tracks = emptyList<Track>()
    private var nextId = 0

    override var tally = 0
        private set

    override fun update(time: FrameTime, detections: List<Detection>): List<Crossing> {
        val pairs = tracks
            .flatMap { track -> detections.map { track to it } }
            .filter { (track, detection) -> distance(track.box, detection.box) <= MAX_STEP }
            .sortedBy { (track, detection) -> distance(track.box, detection.box) }
        val matches = LinkedHashMap<Detection, Track>()
        for ((track, detection) in pairs) {
            if (detection !in matches && track !in matches.values) matches[detection] = track
        }

        val crossings = mutableListOf<Crossing>()
        tracks = detections.map { detection ->
            val track = matches[detection] ?: Track(nextId++, detection.box, side = null)
            track.box = detection.box
            val side = sideOf(detection.box)
            if (side != null) {
                if (track.side != null && track.side != side) crossings += Crossing(time, track.id, side)
                track.side = side
            }
            track
        }
        tally += crossings.sumOf { it.direction.step }
        return crossings
    }

    private fun sideOf(box: BoundingBox): Direction? = when {
        box.left > 0.5f -> Direction.FORWARD
        box.right < 0.5f -> Direction.BACKWARD
        else -> null
    }

    private fun distance(a: BoundingBox, b: BoundingBox): Float =
        hypot(a.left + a.right - b.left - b.right, a.top + a.bottom - b.top - b.bottom) / 2

    private companion object {
        const val MAX_STEP = 0.1f
    }
}
