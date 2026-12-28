package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.Direction.BACKWARD
import io.github.surpdeh.sheepcounter.counting.Direction.FORWARD
import io.github.surpdeh.sheepcounter.counting.FrameTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticClipsTest {
    @Test
    fun handWrittenTalliesAgreeWithTheGeometry() {
        for (clip in SyntheticClips.all) {
            assertEquals(clip.name, clip.expectedTally, clip.trueCrossings().sumOf { it.direction.step })
        }
    }

    @Test
    fun aBoxThatTurnsBackCrossesTwice() {
        val first = SyntheticClips.reversing.trueCrossings().filter { it.trackId == 0 }
        assertEquals(listOf(FORWARD, BACKWARD), first.map { it.direction })
    }

    @Test
    fun aBoxStandingOnTheLineNeverCrosses() {
        val standing = SyntheticClips.standingOnLine
        assertTrue(standing.trueCrossings().none { it.trackId == 0 })
        val last = standing.boxes[0].boxAt(standing.frameTimes.last())
        assertTrue(last.left < 0.5f && last.right > 0.5f)
    }

    @Test
    fun overlappingBoxesOverlapAsTheyCross() {
        val clip = SyntheticClips.overlapping
        for (crossing in clip.trueCrossings()) {
            val (a, b) = clip.boxes.map { it.boxAt(crossing.time) }
            assertTrue(a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom)
        }
    }

    @Test
    fun aHiddenBoxIsUndetectedOnTheLineAndSeenOnBothSides() {
        val clip = SyntheticClips.hiddenWhileCrossing
        val alone = clip.copy(boxes = clip.boxes.take(1))
        val (onLine, offLine) = alone.frameTimes.partition { time ->
            alone.boxes[0].boxAt(time).let { it.left < 0.5f && it.right > 0.5f }
        }
        val hidden = onLine.filter { alone.detectionsAt(it).isEmpty() }
        assertTrue(hidden.isNotEmpty())
        val seen = offLine.flatMap { alone.detectionsAt(it) }
        assertTrue(seen.any { it.box.right < 0.42f } && seen.any { it.box.left > 0.58f })
        assertFalse(alone.frameTimes.flatMap { alone.detectionsAt(it) }.any { it.box.left < 0.58f && it.box.right > 0.42f })
    }

    @Test
    fun crossingPathsCoverEachOtherAndSwapPlaces() {
        val (large, small) = SyntheticClips.crossingPaths.frameTimes.map { SyntheticClips.crossingPaths.animalsAt(it) }
            .filter { it.size == 2 }.let { both -> both.map { it.getValue(0) } to both.map { it.getValue(1) } }
        assertTrue(large.first().top < small.first().top && large.last().bottom > small.last().bottom)
        assertTrue(large.zip(small).any { (a, b) -> a.left < b.left && b.right < a.right && a.top < b.top && b.bottom < a.bottom })
    }

    @Test
    fun everyAnimalOfTheLongGapIsUndetectedForASecond() {
        val clip = SyntheticClips.hiddenForASecond
        for (animal in clip.boxes.indices) {
            val seen = clip.frameTimes.filter { animal in clip.animalsAt(it) }
            val longest = seen.zipWithNext { a, b -> b.nanos - a.nanos }.max()
            assertTrue("$longest", longest in 1_000_000_000L..1_200_000_000L)
        }
    }

    @Test
    fun droppedFramesLeaveGapsInTheTimestamps() {
        val times = SyntheticClips.droppedFrames.frameTimes
        assertEquals(113, times.size)
        assertEquals(FrameTime(240_000_000), times[6])
        assertEquals(FrameTime(400_000_000), times[7])
    }
}
