package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Turns a scene from a picture of [width] by [height] about its middle, clockwise. The new picture is a square that
 * holds all of the old one at any angle. As in a real picture, the boxes stay upright, so they grow to hold their animals.
 */
fun List<SceneFrame>.turned(degrees: Double, width: Int, height: Int): List<SceneFrame> {
    val side = hypot(width.toDouble(), height.toDouble())
    val cos = cos(Math.toRadians(degrees))
    val sin = sin(Math.toRadians(degrees))
    fun turn(box: BoundingBox): BoundingBox {
        val x = ((box.left + box.right) / 2 - .5) * width
        val y = ((box.top + box.bottom) / 2 - .5) * height
        val across = (box.right - box.left) * width / 2
        val down = (box.bottom - box.top) * height / 2
        val newX = .5 + (x * cos - y * sin) / side
        val newY = .5 + (x * sin + y * cos) / side
        val newAcross = (across * abs(cos) + down * abs(sin)) / side
        val newDown = (across * abs(sin) + down * abs(cos)) / side
        return BoundingBox(
            (newX - newAcross).toFloat(),
            (newY - newDown).toFloat(),
            (newX + newAcross).toFloat(),
            (newY + newDown).toFloat(),
        )
    }
    return map { frame ->
        SceneFrame(frame.time, frame.animals.mapValues { turn(it.value) }, frame.detections.map { it.copy(box = turn(it.box)) })
    }
}

/** Moves each detected box by up to [share] of its own width and height, a different way in each frame. */
fun List<SceneFrame>.shaken(share: Double, seed: Int): List<SceneFrame> {
    val random = Random(seed)
    return map { frame ->
        frame.copy(detections = frame.detections.map { detection ->
            val box = detection.box
            val across = (random.nextDouble(-share, share) * (box.right - box.left)).toFloat()
            val down = (random.nextDouble(-share, share) * (box.bottom - box.top)).toFloat()
            detection.copy(box = BoundingBox(box.left + across, box.top + down, box.right + across, box.bottom + down))
        })
    }
}
