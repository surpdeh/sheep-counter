package io.github.surpdeh.sheepcounter.app

import android.content.pm.ActivityInfo
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.camera.view.PreviewView
import androidx.core.view.children
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.surpdeh.sheepcounter.capture.CameraHealth
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.hypot

/** Needs a phone or emulator with a back camera. */
@RunWith(AndroidJUnit4::class)
class LiveCameraTest {
    @Before
    fun allowCamera() = grantCamera()

    @Test
    fun pictureIsNotStretchedSidewaysOrUpright() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertNotStretched(scenario, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            assertNotStretched(scenario, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        }
    }

    /** The preview leaves the screen while the camera is unavailable, so recovery cannot depend on it. */
    @Test
    fun cameraOpensWithoutAViewToShowIt() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var activity: ComponentActivity
            scenario.onActivity { activity = it }
            val health = runBlocking {
                withTimeout(TIMEOUT_MILLIS) {
                    withContext(Dispatchers.Main) { LiveCamera(activity, Runnable::run).run(activity).first() }
                }
            }
            assertEquals(CameraHealth.Working, health)
        }
    }

    private fun assertNotStretched(scenario: ActivityScenario<MainActivity>, orientation: Int) {
        scenario.onActivity { it.requestedOrientation = orientation }
        val isSideways = orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        val values = FloatArray(9)
        awaitTrue(scenario) { activity ->
            val window = activity.window.decorView
            val preview = window.findPreview()
            val transform = preview?.sensorToViewTransform
            transform?.getValues(values)
            transform != null &&
                window.width > window.height == isSideways &&
                preview.previewStreamState.value == PreviewView.StreamState.STREAMING
        }
        val scaleX = hypot(values[Matrix.MSCALE_X], values[Matrix.MSKEW_Y])
        val scaleY = hypot(values[Matrix.MSKEW_X], values[Matrix.MSCALE_Y])
        Log.i("LiveCameraTest", "isSideways=$isSideways scaleX=$scaleX scaleY=$scaleY transform=${values.toList()}")
        assertEquals("isSideways=$isSideways", scaleX, scaleY, scaleX * 0.01f)
    }

    private fun awaitTrue(scenario: ActivityScenario<MainActivity>, condition: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MILLIS
        var isTrue = false
        while (!isTrue) {
            check(SystemClock.uptimeMillis() < deadline) { "The preview is not streaming" }
            scenario.onActivity { isTrue = condition(it) }
            SystemClock.sleep(100)
        }
    }

    private fun View.findPreview(): PreviewView? =
        this as? PreviewView ?: (this as? ViewGroup)?.children?.firstNotNullOfOrNull { it.findPreview() }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}
