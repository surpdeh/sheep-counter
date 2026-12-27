package io.github.surpdeh.sheepcounter.capture

import android.media.MediaFormat

/** Converts 8-bit video colours, with the standard and range that the video declares. */
internal class YuvToRgb(kr: Double, kb: Double, fullRange: Boolean) {
    private val black = if (fullRange) 0 else 16
    private val yScale = if (fullRange) 1.0 else 255.0 / 219
    private val cScale = if (fullRange) 1.0 else 255.0 / 224
    private val kg = 1 - kr - kb

    private val yGain = fixed(yScale)
    private val redFromV = fixed(2 * (1 - kr) * cScale)
    private val blueFromU = fixed(2 * (1 - kb) * cScale)
    private val greenFromU = fixed(2 * (1 - kb) * kb / kg * cScale)
    private val greenFromV = fixed(2 * (1 - kr) * kr / kg * cScale)

    fun argb(y: Int, u: Int, v: Int): Int {
        val light = (y - black) * yGain + HALF
        val red = channel(light + (v - 128) * redFromV)
        val green = channel(light - (u - 128) * greenFromU - (v - 128) * greenFromV)
        val blue = channel(light + (u - 128) * blueFromU)
        return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private fun channel(value: Int) = (value shr BITS).coerceIn(0, 255)

    companion object {
        private const val BITS = 16
        private const val HALF = 1 shl (BITS - 1)

        private fun fixed(value: Double) = Math.round(value * (1 shl BITS)).toInt()

        fun of(format: MediaFormat): YuvToRgb {
            val fullRange = format.getInteger(MediaFormat.KEY_COLOR_RANGE, 0) == MediaFormat.COLOR_RANGE_FULL
            return when (format.getInteger(MediaFormat.KEY_COLOR_STANDARD, 0)) {
                MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC ->
                    YuvToRgb(kr = 0.299, kb = 0.114, fullRange)
                MediaFormat.COLOR_STANDARD_BT2020 -> YuvToRgb(kr = 0.2627, kb = 0.0593, fullRange)
                else -> YuvToRgb(kr = 0.2126, kb = 0.0722, fullRange)
            }
        }
    }
}
