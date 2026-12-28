package io.github.surpdeh.sheepcounter.app

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.camera.view.PreviewView
import androidx.core.view.children
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.surpdeh.sheepcounter.counting.BoundingBox
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Needs an emulator that shows the reference picture to the back camera, or a phone held still in front of objects.
 * `.github/workflows/build.yml` starts such an emulator.
 */
@RunWith(AndroidJUnit4::class)
class LiveDetectionTest {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    /** The picture on the screen, the frame that the detector got, and where points of that frame are drawn. */
    private class Capture(val screen: Bitmap, val frame: Bitmap, val points: List<Pair<BoundingBox, BoundingBox>>, val labels: List<String>)

    @Before
    fun allowCamera() = grantCamera()

    @After
    fun unfreezeRotation() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    /**
     * Lays the frame over the screen where boxes are drawn, then slides it about to see where the two pictures
     * match best. The best match must be within 2% of the frame's width of no slide at all.
     */
    @Test
    fun boxesLieOnTheObjectsInEveryRotation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val rotations = listOf(
                UiAutomation.ROTATION_FREEZE_0,
                UiAutomation.ROTATION_FREEZE_90,
                UiAutomation.ROTATION_FREEZE_270,
            )
            for (rotation in rotations) {
                automation.setRotation(rotation)
                SystemClock.sleep(SETTLE_MILLIS)
                val capture = awaitCapture(scenario)
                val slides = (-12..12).flatMap { x -> (-12..12).map { y -> x * SLIDE_STEP to y * SLIDE_STEP } }
                val best = slides.minBy { (x, y) -> capture.difference(x, y) }
                val result = "rotation=$rotation screen=${capture.screen.width}x${capture.screen.height} " +
                    "points=${capture.points.size} found=${capture.labels} best slide=$best " +
                    "difference=${capture.difference(best.first, best.second)}, unmoved ${capture.difference(0f, 0f)}, " +
                    "2% aside ${capture.difference(.02f, 0f)}"
                Log.i(TAG, result)
                assertTrue(result, abs(best.first) <= .02f && abs(best.second) <= .02f)
            }
        }
    }

    /** The mean difference in brightness, with the frame moved by fractions of the screen's width. */
    private fun Capture.difference(slideX: Float, slideY: Float): Double {
        val differences = points.mapNotNull { (inFrame, onScreen) ->
            val x = ((onScreen.left + slideX) * screen.width).toInt()
            val y = (onScreen.top * screen.height + slideY * screen.width).toInt()
            if (x !in 0 until screen.width || y !in 0 until screen.height) return@mapNotNull null
            val there = frame.getPixel((inFrame.left * frame.width).toInt(), (inFrame.top * frame.height).toInt())
            abs(Color.luminance(there) - Color.luminance(screen.getPixel(x, y)))
        }
        return differences.average()
    }

    private fun awaitCapture(scenario: ActivityScenario<MainActivity>): Capture {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MILLIS
        while (true) {
            var capture: Capture? = null
            scenario.onActivity { activity ->
                val detection = ViewModelProvider(activity)[LiveDetection::class.java]
                // CameraX returns an empty picture when it cannot copy the screen in time.
                val screen = activity.window.decorView.findPreview()?.bitmap?.takeUnless { it.isEmpty() }
                val latest = detection.count.state.value
                val frame = latest.frame
                if (screen != null && frame != null && latest.count.tracks.isNotEmpty()) {
                    val points = Grid.mapNotNull { point ->
                        detection.camera.boxInView(frame, point)?.let { point to it }
                    }
                    capture = Capture(screen, frame.bitmap, points, latest.count.tracks.map { it.label })
                }
            }
            capture?.let { return it }
            check(SystemClock.uptimeMillis() < deadline) { "No object was found" }
            SystemClock.sleep(200)
        }
    }

    private fun Bitmap.isEmpty() = Color.alpha(getPixel(width / 2, height / 2)) == 0

    private fun View.findPreview(): PreviewView? =
        this as? PreviewView ?: (this as? ViewGroup)?.children?.firstNotNullOfOrNull { it.findPreview() }

    private companion object {
        const val TAG = "LiveDetectionTest"
        const val TIMEOUT_MILLIS = 60_000L
        const val SETTLE_MILLIS = 4_000L
        const val SLIDE_STEP = .005f

        /** Tiny boxes all over a frame. */
        val Grid = (0 until 50).flatMap { column ->
            (0 until 50).map { row ->
                val x = (column + .5f) / 50
                val y = (row + .5f) / 50
                BoundingBox(x, y, x + 1e-4f, y + 1e-4f)
            }
        }
    }
}
