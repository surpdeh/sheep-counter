package io.github.surpdeh.sheepcounter.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class YuvToRgbTest {
    private val bt709 = YuvToRgb(kr = 0.2126, kb = 0.0722, fullRange = false)
    private val bt601Full = YuvToRgb(kr = 0.299, kb = 0.114, fullRange = true)

    @Test
    fun limitedRangeBlackAndWhiteFillTheWholeRange() {
        assertEquals(0xFF000000.toInt(), bt709.argb(16, 128, 128))
        assertEquals(0xFFFFFFFF.toInt(), bt709.argb(235, 128, 128))
    }

    @Test
    fun fullRangeGreyIsUnchanged() {
        assertEquals(0xFF808080.toInt(), bt601Full.argb(128, 128, 128))
    }

    @Test
    fun pureRedDecodesInEachStandard() {
        assertEquals(0xFFFF0000.toInt(), bt709.argb(63, 102, 240) and 0xFFFCFCFC.toInt() or 0x00030000)
        assertEquals(0xFFFE0000.toInt(), bt601Full.argb(76, 85, 255) and 0xFFFEFEFE.toInt())
    }
}
