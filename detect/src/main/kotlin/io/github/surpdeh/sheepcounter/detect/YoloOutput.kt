package io.github.surpdeh.sheepcounter.detect

import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.TrackerConfig

/**
 * Reads the output of a YOLO model: a row of box centres x, then rows of centre y, width, height and one
 * score for each label. Each column is one candidate box. Sizes are fractions of the model's input.
 *
 * An object gets one box, even when the model gives it two labels, because each box may be counted.
 *
 * Faint boxes are kept for the tracker, which knows if an animal was there a moment ago. Do not draw or count them.
 */
internal class YoloOutput(
    private val labels: List<String>,
    private val inputSize: Int,
    private val minConfidence: Float = TrackerConfig().weakConfidence,
    private val maxOverlap: Float = 0.5f,
) {
    private class Candidate(val label: Int, val confidence: Float, val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val area = (right - left) * (bottom - top)

        fun overlap(other: Candidate): Float {
            val width = minOf(right, other.right) - maxOf(left, other.left)
            val height = minOf(bottom, other.bottom) - maxOf(top, other.top)
            if (width <= 0 || height <= 0) return 0f
            val shared = width * height
            return shared / (area + other.area - shared)
        }
    }

    fun detections(output: FloatArray, letterbox: Letterbox): List<Detection> {
        val kept = mutableListOf<Candidate>()
        for (candidate in candidates(output).sortedByDescending { it.confidence }) {
            if (kept.none { it.overlap(candidate) > maxOverlap }) kept += candidate
        }
        return kept.map { Detection(letterbox.toFrame(it.left, it.top, it.right, it.bottom), labels[it.label], it.confidence) }
    }

    private fun candidates(output: FloatArray): List<Candidate> {
        val columns = output.size / (4 + labels.size)
        val best = FloatArray(columns) { minConfidence }
        val bestLabel = IntArray(columns) { NONE }
        for (label in labels.indices) {
            val row = (4 + label) * columns
            for (column in 0 until columns) {
                val score = output[row + column]
                if (score > best[column]) {
                    best[column] = score
                    bestLabel[column] = label
                }
            }
        }
        return (0 until columns).filter { bestLabel[it] != NONE }.map { column ->
            val x = output[column] * inputSize
            val y = output[columns + column] * inputSize
            val halfWidth = output[2 * columns + column] * inputSize / 2
            val halfHeight = output[3 * columns + column] * inputSize / 2
            Candidate(bestLabel[column], best[column], x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
        }
    }

    private companion object {
        const val NONE = -1
    }
}
