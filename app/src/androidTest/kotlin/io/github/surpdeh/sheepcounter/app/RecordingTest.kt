package io.github.surpdeh.sheepcounter.app

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.surpdeh.sheepcounter.capture.VideoFileFrameSource
import io.github.surpdeh.sheepcounter.counting.Pace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Needs the still picture of the emulator's camera, or a phone held still. */
@RunWith(AndroidJUnit4::class)
class RecordingTest {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val folder = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("recordings")!!

    @Before
    fun allowCamera() = grantCamera()

    @After
    fun cleanUp() {
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        folder.deleteRecursively()
    }

    /** The boxes are in fractions of the analysed frame, so they only fit the video when both show the same picture. */
    @Test
    fun videoShowsTheSamePictureAsTheAnalysedFrames() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (rotation in listOf(UiAutomation.ROTATION_FREEZE_0, UiAutomation.ROTATION_FREEZE_90, UiAutomation.ROTATION_FREEZE_270)) {
                automation.setRotation(rotation)
                SystemClock.sleep(SETTLE_MILLIS)
                val analysed = await(scenario) { it.count.state.value.frame }.bitmap
                scenario.onActivity { it.detection.recorder.toggle() }
                await(scenario) { (it.recorder.state.value as? RecordingState.Running)?.since }
                SystemClock.sleep(2_000)
                scenario.onActivity { it.detection.recorder.toggle() }
                val notice = await(scenario) { (it.recorder.state.value as? RecordingState.Idle)?.notice }
                assertEquals(RecordingEnd.Saved, notice.end)

                val video = folder.listFiles { file -> file.extension == "mp4" }!!.maxBy { it.name }
                val recorded = lastPicture(video)
                val differences = (-5..5).associateWith { difference(analysed, recorded, it) }
                val result = "rotation=$rotation analysed=${analysed.width}x${analysed.height} " +
                    "video=${recorded.width}x${recorded.height} differences=$differences"
                Log.i("RecordingTest", result)
                assertEquals(result, analysed.width > analysed.height, recorded.width > recorded.height)
                assertTrue(result, abs(differences.minBy { it.value }.key) <= 1)
                assertTrue(result, differences.getValue(0) < .1)
            }
        }
    }

    private val MainActivity.detection get() = ViewModelProvider(this)[LiveDetection::class.java]

    private fun lastPicture(video: File): Bitmap {
        val done = CountDownLatch(1)
        var last: Bitmap? = null
        var error: Exception? = null
        val source = VideoFileFrameSource(video, Pace.AS_FAST_AS_POSSIBLE) {
            error = it
            done.countDown()
        }
        source.start { last = it.bitmap }
        assertTrue("$video did not end", done.await(60, TimeUnit.SECONDS))
        assertEquals(null, error)
        assertNotNull("$video has no pictures", last)
        return last!!
    }

    /** The mean difference in brightness, from 0 to 1, with one picture moved sideways by percents of its width. */
    private fun difference(one: Bitmap, other: Bitmap, slide: Int): Double {
        val a = Bitmap.createScaledBitmap(one, 100, 100, true)
        val b = Bitmap.createScaledBitmap(other, 100, 100, true)
        return (5 until 95).flatMap { x ->
            (0 until 100).map { y -> abs(Color.luminance(a.getPixel(x, y)) - Color.luminance(b.getPixel(x + slide, y))).toDouble() }
        }.average()
    }

    private fun <T : Any> await(scenario: ActivityScenario<MainActivity>, look: (LiveDetection) -> T?): T {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MILLIS
        while (true) {
            var found: T? = null
            scenario.onActivity { found = look(it.detection) }
            found?.let { return it }
            check(SystemClock.uptimeMillis() < deadline) { "Nothing came of it in time" }
            SystemClock.sleep(50)
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 60_000L
        const val SETTLE_MILLIS = 4_000L
    }
}
