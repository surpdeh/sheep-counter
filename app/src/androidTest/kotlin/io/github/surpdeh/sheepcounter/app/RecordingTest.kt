package io.github.surpdeh.sheepcounter.app

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.surpdeh.sheepcounter.capture.CameraFrame
import io.github.surpdeh.sheepcounter.capture.LiveCamera
import io.github.surpdeh.sheepcounter.capture.VideoFileFrameSource
import io.github.surpdeh.sheepcounter.capture.VideoListener
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Records with the camera alone, because an emulator's processor is too slow to detect and encode at a camera's speed.
 * Needs the still picture of the emulator's camera, or a phone held still.
 */
@RunWith(AndroidJUnit4::class)
class RecordingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val video = instrumentation.targetContext.cacheDir.resolve("recording-test.mp4")

    /** What the camera gave while it recorded. */
    private class Taken(val start: FrameTime, val times: List<FrameTime>, val last: Bitmap)

    @Before
    fun allowCamera() = grantCamera()

    @After
    fun cleanUp() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        video.delete()
    }

    /** The boxes only fit the video when it shows the same picture as the analysed frames, at the same times. */
    @Test
    fun videoHasThePictureAndTheTimesOfTheAnalysedFrames() {
        val rotations = listOf(UiAutomation.ROTATION_FREEZE_0, UiAutomation.ROTATION_FREEZE_90, UiAutomation.ROTATION_FREEZE_270)
        for (rotation in rotations) {
            instrumentation.uiAutomation.setRotation(rotation)
            SystemClock.sleep(SETTLE_MILLIS)
            val taken = record()
            val recorded = lastPicture()
            val differences = (-5..5).associateWith { difference(taken.last, recorded, it) }
            val inVideo = videoNanos()
            // A slow encoder leaves frames out of the video, so not every analysed frame is there. Those that are have the same
            // time to within a few microseconds. If the two clocks did not agree, fewer than 1 in 100 would match by chance.
            val offsets = taken.times.map { it.nanos - taken.start.nanos }.filter { it in 0..inVideo.last() }
                .map { nanos -> inVideo.minOf { abs(it - nanos) } / 1_000 }
            val result = "rotation=$rotation analysed=${taken.last.width}x${taken.last.height} " +
                "video=${recorded.width}x${recorded.height} differences=$differences " +
                "video frames=${inVideo.size} in ${inVideo.last() / 1_000_000} ms, microseconds from analysed frames=$offsets"
            Log.i("RecordingTest", result)
            assertEquals(result, taken.last.width > taken.last.height, recorded.width > recorded.height)
            assertTrue(result, abs(differences.minBy { it.value }.key) <= 1)
            assertTrue(result, differences.getValue(0) < .1)
            assertTrue(result, offsets.size >= 5)
            assertTrue(result, offsets.count { it <= 100 } >= maxOf(3.0, offsets.size * .15))
        }
    }

    private fun record(): Taken {
        val frames = Collections.synchronizedList(mutableListOf<CameraFrame>())
        val started = CountDownLatch(1)
        val ended = CountDownLatch(1)
        var start: FrameTime? = null
        var failure: Exception? = null
        val worker = Executors.newSingleThreadExecutor()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var camera: LiveCamera
            scenario.onActivity { activity ->
                camera = LiveCamera(activity, worker)
                camera.start { if (frames.size < MOST_FRAMES) frames += it }
                activity.lifecycleScope.launch { camera.run(activity).collect {} }
            }
            awaitTrue("The camera gives no frames") { frames.isNotEmpty() }
            scenario.onActivity {
                frames.clear()
                camera.startVideo(
                    video,
                    object : VideoListener {
                        override fun onStarted(firstFrame: FrameTime) {
                            start = firstFrame
                            started.countDown()
                        }

                        override fun onEnded(error: Exception?) {
                            failure = error
                            ended.countDown()
                        }
                    },
                )
            }
            assertTrue("The video did not start", started.await(30, TimeUnit.SECONDS))
            SystemClock.sleep(3_000)
            awaitTrue("The camera gives too few frames") { frames.size >= FEWEST_FRAMES }
            scenario.onActivity { camera.stopVideo() }
            assertTrue("The video did not end", ended.await(30, TimeUnit.SECONDS))
            scenario.onActivity { camera.stop() }
        }
        worker.shutdown()
        assertEquals(null, failure)
        return Taken(start!!, frames.map { it.time }, frames.last().bitmap)
    }

    private fun videoNanos(): List<Long> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(video.path)
            extractor.selectTrack(0)
            return generateSequence { extractor.sampleTime.takeIf { it >= 0 }?.also { extractor.advance() } }.map { it * 1_000 }.toList()
        } finally {
            extractor.release()
        }
    }

    private fun lastPicture(): Bitmap {
        val done = CountDownLatch(1)
        var last: Bitmap? = null
        var error: Exception? = null
        val source = VideoFileFrameSource(video, Pace.AS_FAST_AS_POSSIBLE) {
            error = it
            done.countDown()
        }
        source.start { last = it.bitmap }
        assertTrue("The video does not end", done.await(60, TimeUnit.SECONDS))
        assertEquals(null, error)
        assertNotNull("The video has no pictures", last)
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

    private fun awaitTrue(problem: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 60_000
        while (!condition()) {
            check(SystemClock.uptimeMillis() < deadline) { problem }
            SystemClock.sleep(50)
        }
    }

    private companion object {
        const val SETTLE_MILLIS = 2_000L

        /** A slow emulator gives two frames a second. With under 10, too few may be in the video to compare their times. */
        const val FEWEST_FRAMES = 20

        /** Each frame has a picture of its own, of 5 MB. */
        const val MOST_FRAMES = 60
    }
}
