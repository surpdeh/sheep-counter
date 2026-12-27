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
    fun droppedFramesLeaveGapsInTheTimestamps() {
        val times = SyntheticClips.droppedFrames.frameTimes
        assertEquals(113, times.size)
        assertEquals(FrameTime(240_000_000), times[6])
        assertEquals(FrameTime(400_000_000), times[7])
    }
}
