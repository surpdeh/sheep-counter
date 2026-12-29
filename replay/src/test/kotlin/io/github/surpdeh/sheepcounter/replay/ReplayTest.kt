package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.CrossingEvent
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.LineLockedEvent
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.Pace.AS_FAST_AS_POSSIBLE
import io.github.surpdeh.sheepcounter.counting.Pace.REAL_TIME
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import java.io.File
import kotlin.math.abs
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(listOf("forward", "backward", "forward"), report.events.filterIsInstance<CrossingEvent>().map { it.direction })
        assertEquals(1, report.events.count { it is LineLockedEvent })
    }

    @Test
    fun aMobIsCountedAgainstItsTrueTally() {
        val (gate, twoWay) = countMobs(listOf(1))
        assertEquals("gate mob, seed 1" to 100, gate.input to gate.expectedTally)
        assertEquals("two-way mob, seed 1", twoWay.input)
        assertEquals(1, twoWay.events.count { it is LineLockedEvent })
    }

    @Test
    fun realTimeAndFastGiveTheSameResult() {
        val file = boxes(SyntheticClips.crossing.copy(seconds = 1.0))
        val start = System.nanoTime()
        val realTime = run(file, REAL_TIME)
        assertTrue(System.nanoTime() - start >= 960_000_000)
        assertEquals(realTime, run(file, AS_FAST_AS_POSSIBLE))
    }

    @Test
    fun trackingComparesWithTheTrueAnimals() {
        val report = track(boxes(SyntheticClips.hiddenForASecond))

        assertEquals(200, report.frames)
        assertEquals(3, report.tracks)
        assertEquals(3, report.truth?.animals)
        assertEquals(0, report.truth?.identitySwitches)
        assertEquals(0, report.truth?.sharedTracks)
        assertEquals(null, report.lengths)
    }

    @Test
    fun trackingAClipWithNoTruthSaysHowLongEachTrackLasted() {
        val list = SyntheticClips.crossing.copy(boxes = SyntheticClips.crossing.boxes.take(1)).toBoxList()
        val unnamed = list.copy(frames = list.frames.map { frame -> frame.copy(boxes = frame.boxes.map { it.copy(animal = null) }) })
        val text = json.encodeToString(unnamed)
        assertFalse("animal" in text)
        val report = track(folder.newFile("unnamed.json").apply { writeText(text) })

        assertEquals(null, report.truth)
        // It comes into view just after 0.12 s, gets its number a frame later, and leaves just before 2.88 s.
        assertEquals(listOf(TrackLength(1, "sheep", fromNanos = 200_000_000, toNanos = 2_840_000_000)), report.lengths)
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
    fun aVideoIsTrackedAgainstTheBoxListBesideIt() {
        val clip = SyntheticClips.hiddenWhileCrossing
        val file = folder.root.resolve("${clip.name}.mp4")
        clip.writeMp4(file)
        assertEquals(null, track(file).truth)

        folder.root.resolve("${clip.name}.json").writeText(json.encodeToString(clip.toBoxList()))
        val truth = track(file).truth
        assertEquals(2, truth?.animals)
        assertEquals(0, truth?.identitySwitches)
        assertEquals(clip.scene.sumOf { it.animals.size }, truth?.animalFrames)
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

class RecountTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val frames = List(5) { LogLine.AnalysedFrame(it * 100_000_000L - 100_000_000, 640, 480, emptyList(), emptyList(), null, false, 0, emptyList()) }

    @Test
    fun aRecordingIsCountedAgain() {
        val lines = listOf(LogLine.About("2026-12-29T01:19:24Z", "0.1.0", "yolo26s", "GPU"), LogLine.Start(4, 90f, 1)) +
            frames.map { it.copy(tally = 4) } + LogLine.Correct(300_000_000, 1)
        val file = folder.newFile("sheep.jsonl")
        file.writeText(lines.joinToString("") { LogLine.encode(it) + "\n" })
        val report = recountFile(file)
        assertTrue(report.isSame)
        assertEquals(6, report.recountedTally)
        assertEquals(null, report.video)

        file.writeText(lines.dropLast(2).plus(frames.last().copy(tally = 5)).joinToString("") { LogLine.encode(it) + "\n" })
        assertFalse(recountFile(file).isSame)
    }

    @Test
    fun analysedFramesAreLookedUpInTheVideo() {
        val video = listOf(0L, 33_000_000, 101_000_000, 230_000_000, 400_000_000).map(::FrameTime)
        assertEquals(VideoMatch(frames = 5, seconds = .4, analysedFrames = 4, foundInVideo = 2), matchVideo(video, frames))
    }
}
