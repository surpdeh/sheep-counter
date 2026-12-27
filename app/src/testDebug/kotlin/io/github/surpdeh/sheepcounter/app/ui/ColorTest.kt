package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Colours that [ScreenTest] cannot see because they are not text nodes. */
@RunWith(RobolectricTestRunner::class)
class ColorTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun objectLabelsMeetAaTextContrast() {
        assertContrast(4.5, SignalColors.OnUncountedLabel, SignalColors.UncountedLabel)
        assertContrast(4.5, SignalColors.OnCountedLabel, SignalColors.CountedLabel)
    }

    @Test
    fun controlAndFieldOutlinesMeetAaControlContrast() {
        compose.setContent {
            SheepCounterTheme {
                val colors = MaterialTheme.colorScheme
                assertContrast(3.0, colors.outline, colors.background)
                assertContrast(3.0, colors.outline, colors.surfaceContainerLow)
                assertContrast(3.0, SignalColors.RecordDot, colors.surfaceContainerHigh)
                assertContrast(3.0, SignalColors.RecordDot, SignalColors.RecordingButton)
            }
        }
    }

    @Test
    fun marksStandOutFromTheirCasingOverAnyPicture() {
        for (picture in listOf(Color.White, Color(0xFF9DB36B), Color.Black)) {
            val casing = SignalColors.Casing.compositeOver(picture)
            for (mark in listOf(SignalColors.CountingMark, SignalColors.Uncounted, SignalColors.Counted)) {
                val best = maxOf(contrast(mark.toArgb(), casing.toArgb()), contrast(mark.toArgb(), picture.toArgb()))
                assertTrue("$mark over $picture is $best", best >= 3.0)
            }
        }
    }

    private fun assertContrast(minimum: Double, a: Color, b: Color) {
        val ratio = contrast(a.toArgb(), b.toArgb())
        assertTrue("$a on $b is $ratio", ratio >= minimum)
    }
}
