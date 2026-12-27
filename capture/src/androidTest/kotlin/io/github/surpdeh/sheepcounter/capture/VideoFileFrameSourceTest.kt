package io.github.surpdeh.sheepcounter.capture

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoFileFrameSourceTest {
    private val clip = SyntheticClips.droppedFrames
    private lateinit var file: File

    @Before
    fun copyClip() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        file = instrumentation.targetContext.cacheDir.resolve("${clip.name}.mp4")
        instrumentation.context.assets.open(file.name).use { input -> file.outputStream().use(input::copyTo) }
    }

    private fun replay(pace: Pace = Pace.AS_FAST_AS_POSSIBLE, onFrame: (BitmapFrame) -> Unit) {
        val end = CompletableFuture<Exception?>()
        val source = VideoFileFrameSource(file, pace, onEnd = end::complete)
        source.start(onFrame)
        val error = end.get(60, SECONDS)
        source.stop()
        if (error != null) throw error
    }

    private fun fingerprints(pace: Pace): List<Pair<FrameTime, Int>> = buildList {
        replay(pace) { add(it.time to it.bitmap.allPixels().contentHashCode()) }
    }

    @Test
    fun framesHaveTheTimestampsOfTheFile() {
        val times = mutableListOf<FrameTime>()
        replay { times += it.time }
        assertEquals(clip.frameTimes, times)
    }

    @Test
    fun everyReplayGivesTheSameFrames() {
        val first = fingerprints(Pace.AS_FAST_AS_POSSIBLE)
        assertTrue(first.map { it.second }.distinct().size > 50)
        assertEquals(first, fingerprints(Pace.AS_FAST_AS_POSSIBLE))
        assertEquals(first, fingerprints(Pace.REAL_TIME))
    }

    @Test
    fun boxesAreInTheRightPlaceAndColour() {
        var checked = 0
        replay { frame ->
            assertEquals(SyntheticClip.WIDTH, frame.width)
            assertEquals(SyntheticClip.HEIGHT, frame.height)
            assertColour(SyntheticClip.BACKGROUND_COLOUR, frame.bitmap.getPixel(320, 20), frame.time)
            clip.boxes.forEachIndexed { index, moving ->
                val box = moving.boxAt(frame.time)
                if (box.left < 0f || box.right > 1f) return@forEachIndexed
                val y = ((box.top + box.bottom) / 2 * frame.height).toInt()
                val inside = 4
                for (x in listOf((box.left * frame.width).toInt() + inside, (box.right * frame.width).toInt() - inside)) {
                    assertColour(SyntheticClip.BOX_COLOURS[index], frame.bitmap.getPixel(x, y), frame.time)
                    checked++
                }
            }
        }
        assertTrue(checked > 100)
    }

    @Test
    fun noFrameArrivesAfterStop() {
        val enough = CountDownLatch(5)
        var frames = 0
        var ended = false
        val source = VideoFileFrameSource(file, Pace.REAL_TIME, onEnd = { ended = true })
        source.start {
            frames++
            enough.countDown()
        }
        assertTrue(enough.await(30, SECONDS))
        source.stop()
        val atStop = frames
        Thread.sleep(300)
        assertEquals(atStop, frames)
        assertTrue(!ended)
    }

    @Test
    fun aMissingFileIsReported() {
        file = File("/nowhere.mp4")
        val error = runCatching { replay { } }.exceptionOrNull()
        assertTrue("$error", error is IOException)
    }

    private fun assertColour(expected: Int, actual: Int, time: FrameTime) {
        val near = listOf(16, 8, 0).all { abs((expected shr it and 0xFF) - (actual shr it and 0xFF)) <= 16 }
        assertTrue("$time: expected %06x, got %06x".format(expected, actual and 0xFFFFFF), near)
    }

    private fun Bitmap.allPixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
}
