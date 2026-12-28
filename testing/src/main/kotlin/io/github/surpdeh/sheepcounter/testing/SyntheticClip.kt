package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Direction
import io.github.surpdeh.sheepcounter.counting.FrameTime

/** Where a box's centre is at a moment, as fractions of the frame. */
data class Waypoint(val seconds: Double, val x: Double, val y: Double)

/** A box that moves in straight lines between waypoints, and rests before the first and after the last. */
data class MovingBox(val width: Double, val height: Double, val path: List<Waypoint>) {
    init {
        require(path.isNotEmpty() && path.zipWithNext().all { (a, b) -> a.seconds < b.seconds }) {
            "Waypoints must be in time order"
        }
    }

    fun boxAt(time: FrameTime): BoundingBox {
        val (x, y) = centreAt(time.nanos / 1e9)
        return BoundingBox(
            left = (x - width / 2).toFloat(),
            top = (y - height / 2).toFloat(),
            right = (x + width / 2).toFloat(),
            bottom = (y + height / 2).toFloat(),
        )
    }

    private fun centreAt(seconds: Double): Pair<Double, Double> {
        val next = path.indexOfFirst { it.seconds > seconds }
        if (next == 0) return path.first().let { it.x to it.y }
        if (next == -1) return path.last().let { it.x to it.y }
        val a = path[next - 1]
        val b = path[next]
        val done = (seconds - a.seconds) / (b.seconds - a.seconds)
        return (a.x + (b.x - a.x) * done) to (a.y + (b.y - a.y) * done)
    }
}

/** An upright post, as tall as the frame, that hides whatever is behind it. It must be wider than the boxes. */
data class Post(val left: Float, val right: Float)

/**
 * A scene of moving boxes with a known tally, so counting can be tested without a camera or sheep.
 *
 * The counting line passes through the middle of the frame at right angles to
 * ([forwardX], [forwardY]), a direction in pixels.
 */
data class SyntheticClip(
    val name: String,
    val expectedTally: Int,
    val seconds: Double,
    val boxes: List<MovingBox>,
    val forwardX: Double = 1.0,
    val forwardY: Double = 0.0,
    val post: Post? = null,
    val droppedFrames: Set<Int> = emptySet(),
) {
    init {
        require(post == null || boxes.all { it.width < post.right - post.left }) { "The post must be wider than the boxes" }
        require(boxes.size <= BOX_COLOURS.size) { "Each box needs its own colour" }
    }

    val frameTimes: List<FrameTime> =
        (0 until (seconds * FRAMES_PER_SECOND).toInt())
            .filter { it !in droppedFrames }
            .map { FrameTime(it * 1_000_000_000L / FRAMES_PER_SECOND) }

    /** The visible part of each box, by its index in the clip. A box behind the post shows only the part that sticks out. */
    fun animalsAt(time: FrameTime): Map<Int, BoundingBox> = buildMap {
        boxes.forEachIndexed { index, box -> visiblePart(box.boxAt(time))?.let { put(index, it) } }
    }

    /** What a perfect detector reports. */
    fun detectionsAt(time: FrameTime): List<Detection> = animalsAt(time).values.map { Detection(it, "sheep", 1f) }

    val scene: List<SceneFrame> get() = frameTimes.map { SceneFrame(it, animalsAt(it), detectionsAt(it)) }

    /** True crossings, in time order. A box crosses when all of it is over the line. `trackId` is its index. */
    fun trueCrossings(): List<Crossing> {
        val lastSide = arrayOfNulls<Direction>(boxes.size)
        return frameTimes.flatMap { time ->
            boxes.mapIndexedNotNull { index, box ->
                val side = sideOf(box.boxAt(time))
                val before = lastSide[index]
                if (side != null) lastSide[index] = side
                if (side != null && before != null && side != before) Crossing(time, index, side) else null
            }
        }
    }

    private fun sideOf(box: BoundingBox): Direction? {
        val distances = listOf(box.left, box.right).flatMap { x ->
            listOf(box.top, box.bottom).map { y ->
                (x - 0.5) * WIDTH * forwardX + (y - 0.5) * HEIGHT * forwardY
            }
        }
        return when {
            distances.all { it > 0 } -> Direction.FORWARD
            distances.all { it < 0 } -> Direction.BACKWARD
            else -> null
        }
    }

    private fun visiblePart(box: BoundingBox): BoundingBox? {
        var left = maxOf(box.left, 0f)
        var right = minOf(box.right, 1f)
        val top = maxOf(box.top, 0f)
        val bottom = minOf(box.bottom, 1f)
        if (post != null) {
            if (left >= post.left && left < post.right) left = post.right
            if (right > post.left && right <= post.right) right = post.left
        }
        val bigEnough = (right - left) * WIDTH >= MIN_VISIBLE_PIXELS && (bottom - top) * HEIGHT >= MIN_VISIBLE_PIXELS
        return if (bigEnough) BoundingBox(left, top, right, bottom) else null
    }

    companion object {
        const val WIDTH = 640
        const val HEIGHT = 360
        const val FRAMES_PER_SECOND = 25
        const val MIN_VISIBLE_PIXELS = 4
        const val BACKGROUND_COLOUR = 0x808080
        const val POST_COLOUR = 0x202020

        /** RGB colour of each box, by its index in the clip. */
        val BOX_COLOURS = listOf(0xD02020, 0x2040D0, 0xE0D020, 0xD020D0, 0x20D0D0)
    }
}
