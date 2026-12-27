package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Detector
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import kotlin.math.abs

/** Finds the coloured boxes of a synthetic clip. It cannot find sheep. */
object ColourBoxDetector : Detector<RgbFrame> {
    private const val TOLERANCE = 40

    override fun detect(frame: RgbFrame): List<Detection> = SyntheticClip.BOX_COLOURS.mapNotNull { colour ->
        val columns = IntArray(frame.width)
        val rows = IntArray(frame.height)
        for (y in 0 until frame.height) {
            for (x in 0 until frame.width) {
                if (frame.isNear(x, y, colour)) {
                    columns[x]++
                    rows[y]++
                }
            }
        }
        val across = extent(columns)
        val down = extent(rows)
        if (across == null || down == null) return@mapNotNull null
        val box = BoundingBox(
            left = across.first.toFloat() / frame.width,
            top = down.first.toFloat() / frame.height,
            right = (across.last + 1).toFloat() / frame.width,
            bottom = (down.last + 1).toFloat() / frame.height,
        )
        Detection(box, "sheep", 1f)
    }

    private fun extent(counts: IntArray): IntRange? {
        val first = counts.indexOfFirst { it >= SyntheticClip.MIN_VISIBLE_PIXELS / 2 }
        val last = counts.indexOfLast { it >= SyntheticClip.MIN_VISIBLE_PIXELS / 2 }
        return if (first == -1) null else first..last
    }

    private fun RgbFrame.isNear(x: Int, y: Int, colour: Int): Boolean {
        val at = (y * width + x) * 3
        return abs((rgb[at].toInt() and 0xFF) - (colour shr 16 and 0xFF)) <= TOLERANCE &&
            abs((rgb[at + 1].toInt() and 0xFF) - (colour shr 8 and 0xFF)) <= TOLERANCE &&
            abs((rgb[at + 2].toInt() and 0xFF) - (colour and 0xFF)) <= TOLERANCE
    }
}
