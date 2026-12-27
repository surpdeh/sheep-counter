package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import io.github.surpdeh.sheepcounter.app.R

private val Ink = Color(0xFF12161C)

private val Colors = darkColorScheme(
    primary = Color.White,
    onPrimary = Ink,
    background = Ink,
    onBackground = Color.White,
    surface = Ink,
    onSurface = Color.White,
    surfaceContainerLow = Color(0xFF1C222A),
    surfaceContainerHigh = Color(0xFF262D37),
    onSurfaceVariant = Color(0xFFC3CBD6),
    outline = Color(0xFF7D8897),
    outlineVariant = Color(0xFF333C48),
)

/** Colours drawn over the camera picture, plus the recording reds. */
internal object SignalColors {
    val CountingMark = Color(0xFFFF7A1A)
    val OnCountingMark = Ink
    val Chip = Ink.copy(alpha = .82f)

    val Uncounted = Color.White
    val UncountedLabel = Color.White
    val OnUncountedLabel = Color(0xFF111111)
    val Counted = Color(0xFF5AA2FF)
    val CountedLabel = Color(0xFF0B57C4)
    val OnCountedLabel = Color.White

    /** Drawn around marks so they show against bright grass as well as shade. */
    val Casing = Color.Black.copy(alpha = .75f)

    val RecordingChip = Color(0xFFB3200F)
    val RecordingButton = Color(0xFF5A1410)
    val RecordDot = Color(0xFFFF4D3D)
}

private val Barlow = FontFamily(
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_bold, FontWeight.Bold),
)

private fun barlow(size: TextUnit, weight: FontWeight, lineHeight: TextUnit = size * 1.25f) =
    TextStyle(fontFamily = Barlow, fontSize = size, fontWeight = weight, lineHeight = lineHeight)

private fun TextStyle.withEqualWidthDigits() = copy(fontFeatureSettings = "tnum")

private val Type = Typography(
    displayLarge = barlow(72.sp, FontWeight.Bold, lineHeight = 64.sp).withEqualWidthDigits(),
    displaySmall = barlow(36.sp, FontWeight.Bold).withEqualWidthDigits(),
    headlineSmall = barlow(26.sp, FontWeight.Bold),
    titleMedium = barlow(18.sp, FontWeight.SemiBold),
    titleSmall = barlow(16.sp, FontWeight.SemiBold),
    bodyLarge = barlow(18.sp, FontWeight.Medium, lineHeight = 27.sp),
    bodyMedium = barlow(16.sp, FontWeight.Medium),
    bodySmall = barlow(14.sp, FontWeight.Medium),
    labelLarge = barlow(14.sp, FontWeight.SemiBold),
    labelMedium = barlow(14.sp, FontWeight.Bold),
    labelSmall = barlow(12.sp, FontWeight.SemiBold),
)

@Composable
fun SheepCounterTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = Type, content = content)
}

/** True when the system font size needs the roomier layouts. */
@Composable
internal fun isLargeText(): Boolean = LocalDensity.current.fontScale >= 1.3f
