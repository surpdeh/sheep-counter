package io.github.surpdeh.sheepcounter.app

import android.app.UiAutomation
import android.graphics.Bitmap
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
import io.github.surpdeh.sheepcounter.capture.BitmapFrame
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.detect.Processor
import io.github.surpdeh.sheepcounter.detect.YoloDetector
import io.github.surpdeh.sheepcounter.detect.YoloModel
import io.github.surpdeh.sheepcounter.testing.Agreement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Needs an emulator that shows the reference picture to the back camera, or a phone held still in front of objects.
 * `.github/workflows/build.yml` starts such an emulator.
 */
@RunWith(AndroidJUnit4::class)
class LiveDetectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before
    fun allowCamera() = grantCamera()

    @After
    fun unfreezeRotation() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    /** Finds the objects a second time, in the picture on the screen itself, and compares those boxes with the drawn ones. */
    @Test
    fun boxesLieOnTheObjectsInEveryRotation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            YoloDetector.open(instrumentation.targetContext, YoloModel.YOLO26S, Processor.CPU).use { detector ->
                val rotations = listOf(
                    UiAutomation.ROTATION_FREEZE_0,
                    UiAutomation.ROTATION_FREEZE_90,
                    UiAutomation.ROTATION_FREEZE_270,
                )
                val problems = mutableListOf<String>()
                for (rotation in rotations) {
                    instrumentation.uiAutomation.setRotation(rotation)
                    SystemClock.sleep(SETTLE_MILLIS)
                    val (picture, drawn) = awaitBoxes(scenario)
                    val onScreen = detector.detect(BitmapFrame(FrameTime(0), picture))
                    val agreement = Agreement(onScreen.inside(), drawn)
                    Log.i(TAG, "rotation=$rotation view=${picture.width}x${picture.height} $agreement drawn=$drawn onScreen=$onScreen")
                    val clear = onScreen.inside().filter { it.confidence >= .6f }
                    if (clear.isEmpty()) problems += "rotation=$rotation has no clear object in view"
                    if (clear.any { it.label in agreement.unmatched } || agreement.worstEdge > Agreement.EDGE_TOLERANCE) {
                        problems += "rotation=$rotation $agreement"
                    }
                }
                assertEquals(emptyList<String>(), problems)
            }
        }
    }

    /** The edge of the view cuts objects off differently from the edge of the frame, so leave those out. */
    private fun List<Detection>.inside() =
        filter { it.box.left > .02f && it.box.top > .02f && it.box.right < .98f && it.box.bottom < .98f }

    private fun awaitBoxes(scenario: ActivityScenario<MainActivity>): Pair<Bitmap, List<Detection>> {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MILLIS
        while (true) {
            var found: Pair<Bitmap, List<Detection>>? = null
            scenario.onActivity { activity ->
                val detection = ViewModelProvider(activity)[LiveDetection::class.java]
                val picture = activity.window.decorView.findPreview()?.bitmap
                val latest = detection.latest.value
                if (picture != null && latest != null) {
                    val drawn = latest.detections.mapNotNull {
                        detection.camera.boxInView(latest.frame, it.box)?.let { box -> it.copy(box = box) }
                    }
                    if (drawn.isNotEmpty()) found = picture to drawn
                }
            }
            found?.let { return it }
            check(SystemClock.uptimeMillis() < deadline) { "No object was found" }
            SystemClock.sleep(200)
        }
    }

    private fun View.findPreview(): PreviewView? =
        this as? PreviewView ?: (this as? ViewGroup)?.children?.firstNotNullOfOrNull { it.findPreview() }

    private companion object {
        const val TAG = "LiveDetectionTest"
        const val TIMEOUT_MILLIS = 60_000L
        const val SETTLE_MILLIS = 4_000L
    }
}
