package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import kotlin.math.abs

/** A picture, and what the desktop model finds in it. `scripts/desktop-reference.py` makes both. */
object DesktopReference {
    fun picture(): ByteArray = resource("picture.jpg")

    /** [model] is a name such as `yolo26s`. */
    fun detections(model: String): List<Detection> =
        resource("$model.csv").decodeToString().trim().lines().drop(1).map { line ->
            val cells = line.split(",")
            val (confidence, left, top, right, bottom) = cells.drop(1).map(String::toFloat)
            Detection(BoundingBox(left, top, right, bottom), cells[0], confidence)
        }

    private fun resource(name: String) =
        checkNotNull(javaClass.getResourceAsStream("/reference/$name")) { "No $name" }.use { it.readBytes() }
}

/**
 * How far the detections of a phone are from those of the desktop model.
 *
 * A detection is clear from 60% confidence. Every clear one must be in the other list, at any confidence.
 */
class Agreement(desktop: List<Detection>, phone: List<Detection>) {
    private val pairs = desktop.filter { it.isClear }.map { it to phone.nearest(it) }

    /** Labels of clear objects that only one side found. */
    val unmatched: List<String> =
        pairs.filter { it.second == null }.map { it.first.label } +
            phone.filter { it.isClear && desktop.nearest(it) == null }.map { it.label }

    /** The largest distance between two matching edges, as a fraction of the picture's width or height. */
    val worstEdge: Float = pairs.maxOfOrNull { (one, other) -> other?.let { one.box.distance(it.box) } ?: 0f } ?: 0f

    val worstConfidence: Float =
        pairs.maxOfOrNull { (one, other) -> other?.let { abs(one.confidence - it.confidence) } ?: 0f } ?: 0f

    val isWithinTolerance: Boolean
        get() = unmatched.isEmpty() && worstEdge <= EDGE_TOLERANCE && worstConfidence <= CONFIDENCE_TOLERANCE

    override fun toString() = "unmatched=$unmatched worstEdge=$worstEdge worstConfidence=$worstConfidence"

    companion object {
        const val EDGE_TOLERANCE = 0.02f
        const val CONFIDENCE_TOLERANCE = 0.1f
        private const val CLEAR = 0.6f
        private const val SAME_OBJECT = 0.2f

        private val Detection.isClear get() = confidence >= CLEAR

        private fun List<Detection>.nearest(to: Detection): Detection? =
            filter { it.label == to.label && it.box.distance(to.box) < SAME_OBJECT }.minByOrNull { it.box.distance(to.box) }

        private fun BoundingBox.distance(other: BoundingBox): Float =
            maxOf(abs(left - other.left), abs(top - other.top), abs(right - other.right), abs(bottom - other.bottom))
    }
}
