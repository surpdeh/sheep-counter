package io.github.surpdeh.sheepcounter.capture

import android.graphics.Matrix
import android.graphics.RectF
import android.util.Size
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sensor is 4000 by 3000. A frame shows all of it, turned upright. A view crops it to fill. */
@RunWith(RobolectricTestRunner::class)
class BoxMappingTest {
    private val sensor = RectF(0f, 0f, 4000f, 3000f)

    private fun sensorTo(size: Size, turned: Float): Matrix {
        val matrix = Matrix().apply { setRotate(turned) }
        val area = RectF(sensor).also(matrix::mapRect)
        val scale = maxOf(size.width / area.width(), size.height / area.height())
        matrix.postTranslate(-area.centerX(), -area.centerY())
        matrix.postScale(scale, scale)
        matrix.postTranslate(size.width / 2f, size.height / 2f)
        return matrix
    }

    @Test
    fun `boxes follow the picture in every rotation and crop`() {
        // A sheep on the sensor, away from the centre so that a wrong turn or flip shows.
        val sheep = RectF(1500f, 1000f, 1900f, 1200f)
        for (turned in listOf(0f, 90f, 180f, 270f)) {
            val isSideways = turned % 180 == 0f
            val frame = if (isSideways) Size(1280, 960) else Size(960, 1280)
            for (view in listOf(Size(1000, 1700), Size(2200, 900), Size(1100, 1100))) {
                val toFrame = sensorTo(frame, turned)
                val toView = sensorTo(view, turned)
                val inFrame = RectF(sheep).also(toFrame::mapRect).fractionOf(frame)
                val expected = RectF(sheep).also(toView::mapRect).fractionOf(view)
                val actual = inFrame.moved(frame, toFrame, view, toView)!!
                val name = "turned $turned in $view"
                assertEquals(name, expected.left, actual.left, 1e-4f)
                assertEquals(name, expected.top, actual.top, 1e-4f)
                assertEquals(name, expected.right, actual.right, 1e-4f)
                assertEquals(name, expected.bottom, actual.bottom, 1e-4f)
            }
        }
    }

    /** The frame is smaller than the sensor, so turning before scaling would put boxes in the wrong place. */
    @Test
    fun `a turned frame keeps its place on the sensor`() {
        val buffer = Size(1280, 960)
        val sheep = RectF(1500f, 1000f, 1900f, 1200f)
        for (degrees in listOf(0, 90, 180, 270)) {
            val frame = if (degrees % 180 == 0) buffer else Size(960, 1280)
            val sensorToFrame = sensorTo(buffer, 0f).apply { postConcat(turnUpright(buffer, degrees)) }
            val actual = RectF(sheep).also(sensorToFrame::mapRect)
            val expected = RectF(sheep).also(sensorTo(frame, degrees.toFloat())::mapRect)
            assertEquals("turned $degrees", expected.left, actual.left, 1e-2f)
            assertEquals("turned $degrees", expected.top, actual.top, 1e-2f)
            assertEquals("turned $degrees", expected.right, actual.right, 1e-2f)
            assertEquals("turned $degrees", expected.bottom, actual.bottom, 1e-2f)
        }
    }

    @Test
    fun `a box beside the visible part of the picture is left out`() {
        val frame = Size(1280, 960)
        val view = Size(900, 1700)
        val box = BoundingBox(0f, .4f, .05f, .6f)
        assertNull(box.moved(frame, sensorTo(frame, 0f), view, sensorTo(view, 0f)))
    }

    private fun RectF.fractionOf(size: Size) =
        BoundingBox(left / size.width, top / size.height, right / size.width, bottom / size.height)
}
