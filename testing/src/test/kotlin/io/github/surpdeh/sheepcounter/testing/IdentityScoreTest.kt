package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class IdentityScoreTest {
    private val left = BoundingBox(.1f, .4f, .2f, .6f)
    private val right = BoundingBox(.7f, .4f, .8f, .6f)

    /** Two animals that stand still, with tracks that are given for each frame as number to box. */
    private fun score(vararg frames: List<Pair<Int, BoundingBox>>, hidden: Set<Int> = emptySet()): IdentityScore {
        val scene = frames.indices.map { SceneFrame(FrameTime(it.toLong()), mapOf(0 to left, 1 to right), emptyList()) }
        return IdentityScore.of(scene) { time, _ ->
            frames[time.nanos.toInt()].map { (id, box) -> Track(id, box, box.takeIf { id !in hidden }, 0f, 0f, "sheep", time) }
        }
    }

    @Test
    fun `tracks that stay on their animals score nothing`() {
        val perfect = listOf(1 to left, 2 to right)
        assertEquals(IdentityScore(2, 2, switches = 0, sharedTracks = 0, missedFrames = 0, animalFrames = 4), score(perfect, perfect))
    }

    @Test
    fun `two tracks that change places are two switches`() {
        val result = score(listOf(1 to left, 2 to right), listOf(1 to right, 2 to left))
        assertEquals(IdentityScore(2, 2, switches = 2, sharedTracks = 2, missedFrames = 0, animalFrames = 4), result)
    }

    @Test
    fun `a new number after a gap is a switch and the gap is missed`() {
        val result = score(listOf(1 to left, 2 to right), listOf(2 to right), listOf(3 to left, 2 to right))
        assertEquals(IdentityScore(2, 3, switches = 1, sharedTracks = 0, missedFrames = 1, animalFrames = 6), result)
    }

    @Test
    fun `an animal keeps its track when another one fits better`() {
        val near = BoundingBox(.12f, .4f, .22f, .6f)
        val result = score(listOf(1 to left, 2 to right), listOf(1 to near, 2 to right, 3 to left))
        assertEquals(0, result.switches)
    }

    @Test
    fun `a hidden track does not cover an animal`() {
        assertEquals(1, score(listOf(1 to left, 2 to right), hidden = setOf(2)).missedFrames)
    }
}
