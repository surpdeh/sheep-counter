package io.github.surpdeh.sheepcounter.detect

import io.github.surpdeh.sheepcounter.counting.BoundingBox

/** Where a frame lies in the model's square input: scaled to fit, and centred between grey bars. */
internal class Letterbox(frameWidth: Int, frameHeight: Int, inputSize: Int) {
    private val scale = minOf(inputSize.toFloat() / frameWidth, inputSize.toFloat() / frameHeight)
    val width = frameWidth * scale
    val height = frameHeight * scale
    val left = (inputSize - width) / 2
    val top = (inputSize - height) / 2

    /** Edges in pixels of the model's input, returned as fractions of the frame and cut off at its edges. */
    fun toFrame(left: Float, top: Float, right: Float, bottom: Float) = BoundingBox(
        ((left - this.left) / width).coerceIn(0f, 1f),
        ((top - this.top) / height).coerceIn(0f, 1f),
        ((right - this.left) / width).coerceIn(0f, 1f),
        ((bottom - this.top) / height).coerceIn(0f, 1f),
    )
}
