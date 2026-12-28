package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.surpdeh.sheepcounter.app.R
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import kotlin.math.cos
import kotlin.math.sin

/** An object on screen. [box] is in fractions of the camera area. */
data class ObjectMark(val box: BoundingBox, val label: String, val isCounted: Boolean)

private val PointSize = 80.dp

/**
 * The counting point, the counting line and a box around each object.
 *
 * [travelDegrees] is the direction of travel on screen, clockwise from right. The line is
 * drawn at right angles to it, and is left out while the direction is null.
 */
@Composable
fun CountingOverlay(objects: List<ObjectMark>, travelDegrees: Float?, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall
    Box(modifier.fillMaxSize().clipToBounds()) {
        Canvas(Modifier.fillMaxSize()) {
            if (travelDegrees != null) drawCountingLine(travelDegrees)
            objects.forEach { drawObject(it, measurer, labelStyle) }
            drawCountingPoint()
        }
        Text(
            stringResource(R.string.counting_point),
            Modifier
                .align(Alignment.Center)
                .layout { measurable, constraints ->
                    val label = measurable.measure(constraints)
                    layout(label.width, label.height) {
                        val gapAbovePoint = 4.dp
                        label.place(0, -(label.height / 2 + (PointSize / 2 + gapAbovePoint).roundToPx()))
                    }
                }
                .background(SignalColors.CountingMark, RoundedCornerShape(4.dp))
                .padding(horizontal = 10.dp, vertical = 2.dp),
            color = SignalColors.OnCountingMark,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

private fun DrawScope.drawCountingLine(travelDegrees: Float) {
    val alongLine = Math.toRadians(travelDegrees + 90.0)
    val reach = size.width + size.height
    val offset = Offset(cos(alongLine).toFloat(), sin(alongLine).toFloat()) * reach
    drawLine(SignalColors.Casing, center - offset, center + offset, 5.dp.toPx())
    drawLine(SignalColors.CountingMark, center - offset, center + offset, 3.dp.toPx())
}

private fun DrawScope.drawCountingPoint() {
    val side = PointSize.toPx()
    val bounds = Rect(center - Offset(side / 2, side / 2), Size(side, side))
    drawFrame(bounds, SignalColors.CountingMark, stroke = 4.dp, corner = 6.dp)
}

private fun DrawScope.drawObject(mark: ObjectMark, measurer: TextMeasurer, style: TextStyle) {
    val bounds = Rect(
        mark.box.left * size.width,
        mark.box.top * size.height,
        mark.box.right * size.width,
        mark.box.bottom * size.height,
    )
    val corner = 4.dp
    drawFrame(bounds, if (mark.isCounted) SignalColors.Counted else SignalColors.Uncounted, stroke = 2.dp, corner)

    val textColor = if (mark.isCounted) SignalColors.OnCountedLabel else SignalColors.OnUncountedLabel
    val text = measurer.measure(mark.label, style, maxLines = 1)
    val pad = 5.dp.toPx()
    val tick = if (mark.isCounted) text.size.height * .6f else 0f
    val tickGap = if (mark.isCounted) 3.dp.toPx() else 0f
    val label = Size(text.size.width + tickGap + tick + 2 * pad, text.size.height + 2.dp.toPx())
    val labelTopLeft = Offset(bounds.left.coerceAtMost(size.width - label.width).coerceAtLeast(0f), bounds.top.coerceAtLeast(0f))
    val radius = CornerRadius(corner.toPx())
    val tab = Path().apply {
        addRoundRect(RoundRect(Rect(labelTopLeft, label), topLeft = radius, bottomRight = radius))
    }
    drawPath(tab, if (mark.isCounted) SignalColors.CountedLabel else SignalColors.UncountedLabel)
    drawText(text, textColor, labelTopLeft + Offset(pad, 1.dp.toPx()))
    if (mark.isCounted) {
        val left = labelTopLeft.x + pad + text.size.width + tickGap
        val top = labelTopLeft.y + (label.height - tick) / 2
        val path = Path().apply {
            moveTo(left, top + tick * .55f)
            lineTo(left + tick * .35f, top + tick * .9f)
            lineTo(left + tick, top + tick * .15f)
        }
        drawPath(path, textColor, style = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawFrame(bounds: Rect, color: Color, stroke: Dp, corner: Dp) {
    val middle = bounds.deflate(stroke.toPx() / 2)
    val radius = CornerRadius(corner.toPx())
    drawRoundRect(SignalColors.Casing, middle.topLeft, middle.size, radius, Stroke((stroke + 2.dp).toPx()))
    drawRoundRect(color, middle.topLeft, middle.size, radius, Stroke(stroke.toPx()))
}
