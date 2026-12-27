package io.github.surpdeh.sheepcounter.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import io.github.surpdeh.sheepcounter.counting.BoundingBox

/** Stands in for the camera picture: a drawn paddock with a drawn sheep in each box. */
@Composable
internal fun SampleScene(sheep: List<BoundingBox>) {
    Canvas(Modifier.fillMaxSize()) {
        val horizon = size.height * .24f
        drawRect(Color(0xFFBFD9EC), size = Size(size.width, horizon))
        drawRect(Color(0xFF9DB36B), Offset(0f, horizon), Size(size.width, size.height - horizon))
        for (rail in listOf(.16f, .20f)) {
            drawLine(Color(0xFF6F5B45), Offset(0f, size.height * rail), Offset(size.width, size.height * rail), 4f)
        }
        sheep.forEach(::drawSheep)
    }
}

private fun DrawScope.drawSheep(box: BoundingBox) {
    val topLeft = Offset(box.left * size.width, box.top * size.height)
    val area = Size((box.right - box.left) * size.width, (box.bottom - box.top) * size.height)
    fun at(x: Float, y: Float) = topLeft + Offset(area.width * x, area.height * y)
    fun part(width: Float, height: Float) = Size(area.width * width, area.height * height)

    val dark = Color(0xFF3B342E)
    for (leg in listOf(.2f, .32f, .56f, .68f)) drawRect(dark, at(leg, .6f), part(.06f, .36f))
    drawOval(Color(0xFFEFE8DA), at(.06f, .2f), part(.76f, .56f))
    drawOval(dark, at(.72f, .12f), part(.24f, .34f))
}
