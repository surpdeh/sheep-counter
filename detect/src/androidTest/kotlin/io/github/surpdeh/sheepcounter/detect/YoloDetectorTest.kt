package io.github.surpdeh.sheepcounter.detect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.surpdeh.sheepcounter.capture.BitmapFrame
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.testing.Agreement
import io.github.surpdeh.sheepcounter.testing.DesktopReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YoloDetectorTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val picture = DesktopReference.picture().let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    @Test
    fun everyModelAgreesWithTheDesktop() {
        for (model in YoloModel.entries) {
            YoloDetector.open(context, model).use { detector ->
                val found = detector.detect(BitmapFrame(FrameTime(0), picture))
                assertAgrees("$model on ${detector.processor}", DesktopReference.detections(model.name.lowercase()), found)
            }
        }
    }

    /** Upright and sideways frames have their grey bars on different sides. */
    @Test
    fun boxesFitFramesOfAnyShape() {
        YoloDetector.open(context, YoloModel.YOLO26S, Processor.CPU).use { detector ->
            for ((width, height) in listOf(1280 to 960, 1706 to 960, 1280 to 1706)) {
                val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                Canvas(frame).apply {
                    drawColor(Color.GRAY)
                    drawBitmap(picture, 0f, 0f, null)
                }
                val expected = DesktopReference.detections("yolo26s").map {
                    val x = picture.width.toFloat() / width
                    val y = picture.height.toFloat() / height
                    it.copy(box = it.box.run { BoundingBox(left * x, top * y, right * x, bottom * y) })
                }
                val agreement = Agreement(expected, detector.detect(BitmapFrame(FrameTime(0), frame)))
                Log.i("YoloDetectorTest", "${width}x$height: $agreement")
                assertEquals(emptyList<String>(), agreement.unmatched)
                assertTrue("${width}x$height: $agreement", agreement.worstEdge <= Agreement.EDGE_TOLERANCE)
            }
        }
    }

    private fun assertAgrees(name: String, desktop: List<Detection>, phone: List<Detection>) {
        val agreement = Agreement(desktop, phone)
        Log.i("YoloDetectorTest", "$name: $agreement")
        assertTrue("$name: $agreement", agreement.isWithinTolerance)
    }
}
