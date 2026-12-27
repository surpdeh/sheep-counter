package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Pace.AS_FAST_AS_POSSIBLE
import io.github.surpdeh.sheepcounter.counting.Pace.REAL_TIME
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import java.io.File
import kotlin.math.abs
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BoxListReplayTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun boxes(clip: SyntheticClip): File =
        folder.newFile("${clip.name}.json").apply { writeText(json.encodeToString(clip.toBoxList())) }

    @Test
    fun aBoxListIsCountedWithItsOwnTimestamps() {
        val report = run(boxes(SyntheticClips.reversing), AS_FAST_AS_POSSIBLE)

        assertEquals(150, report.frames)
        assertEquals(5_960_000_000, report.lastFrameNanos)
        assertEquals(1, report.expectedTally)
        assertEquals(1, report.tally)
        assertEquals(listOf("forward", "backward", "forward"), report.events.map { it.direction })
    }

    @Test
    fun realTimeAndFastGiveTheSameResult() {
        val file = boxes(SyntheticClips.crossing.copy(seconds = 1.0))
        val start = System.nanoTime()
        val realTime = run(file, REAL_TIME)
        assertTrue(System.nanoTime() - start >= 960_000_000)
        assertEquals(realTime, run(file, AS_FAST_AS_POSSIBLE))
    }
}

/** These need the ffmpeg command. They are skipped without it, except in CI, where they fail. */
class VideoReplayTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun needsFfmpeg() {
        val installed = runCatching { ProcessBuilder("ffmpeg", "-version").start().waitFor() == 0 }.getOrDefault(false)
        assumeTrue("ffmpeg is not installed", installed || System.getenv("CI") != null)
    }

    /** Not a sliver at the edge of the frame or post, which compression can hide. */
    private fun isClear(box: BoundingBox) = (box.right - box.left) * SyntheticClip.WIDTH >= 8 &&
        (box.bottom - box.top) * SyntheticClip.HEIGHT >= 8

    private fun isClose(a: BoundingBox, b: BoundingBox): Boolean {
        val across = maxOf(abs(a.left - b.left), abs(a.right - b.right)) * SyntheticClip.WIDTH
        val down = maxOf(abs(a.top - b.top), abs(a.bottom - b.bottom)) * SyntheticClip.HEIGHT
        return maxOf(across, down) <= 3
    }

    private fun assertMatches(clip: SyntheticClip, file: File) {
        val times = mutableListOf<FrameTime>()
        FfmpegFrameSource(file, AS_FAST_AS_POSSIBLE).start { frame ->
            times += frame.time
            val found = ColourBoxDetector.detect(frame).map { it.box }
            val expected = clip.detectionsAt(frame.time).map { it.box }
            for (box in expected.filter(::isClear)) {
                assertTrue("${clip.name} at ${frame.time}: missed $box, found $found", found.any { isClose(box, it) })
            }
            for (box in found.filter(::isClear)) {
                assertTrue("${clip.name} at ${frame.time}: invented $box", expected.any { isClose(box, it) })
            }
        }
        assertEquals(clip.name, clip.frameTimes, times)
    }

    @Test
    fun everyVideoShowsItsBoxesAtTheirTrueTimesAndPlaces() {
        for (clip in SyntheticClips.all) {
            val file = folder.root.resolve("${clip.name}.mp4")
            clip.writeMp4(file)
            assertMatches(clip, file)
        }
    }

    @Test
    fun theCommittedVideoMatchesItsClip() {
        assertMatches(SyntheticClips.droppedFrames, File("../capture/src/androidTest/assets/dropped-frames.mp4"))
    }

    @Test
    fun everyReplayGivesTheSameReport() {
        val file = folder.root.resolve("two-way.mp4")
        SyntheticClips.twoWay.writeMp4(file)
        assertEquals(run(file, AS_FAST_AS_POSSIBLE), run(file, AS_FAST_AS_POSSIBLE))
    }

    @Test
    fun aSidewaysRecordingIsReadUpright() {
        val upright = folder.root.resolve("upright.mp4")
        val sideways = folder.root.resolve("sideways.mp4")
        SyntheticClips.crossing.writeMp4(upright)
        val code = ProcessBuilder(
            "ffmpeg", "-v", "error", "-display_rotation", "90", "-i", upright.path, "-c", "copy", sideways.path,
        ).start().waitFor()
        assertEquals(0, code)

        val sizes = mutableSetOf<Pair<Int, Int>>()
        FfmpegFrameSource(sideways, AS_FAST_AS_POSSIBLE).start { sizes += it.width to it.height }

        assertEquals(setOf(SyntheticClip.HEIGHT to SyntheticClip.WIDTH), sizes)
    }
}
