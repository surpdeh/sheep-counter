package io.github.surpdeh.sheepcounter.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The real tracker on scenes whose truth is known. */
class TrackerScoreTest {
    @Test
    fun `every animal of the standard clips keeps one track of its own`() {
        for (clip in SyntheticClips.all) {
            for (scene in listOf(clip.scene, clip.scene.thinnedTo(framesPerSecond = 11.0))) {
                val score = IdentityScore.of(scene)
                val name = "${clip.name}, ${scene.size} frames: $score"
                assertEquals(name, clip.boxes.size, score.animals)
                assertEquals(name, score.animals, score.tracks)
                assertEquals(name, 0, score.switches)
                assertEquals(name, 0, score.sharedTracks)
            }
        }
    }

    /**
     * Holds the tracker to what it does today, with a little room, on mobs that its settings were not chosen on.
     * Lower the numbers when it gets better.
     */
    @Test
    fun `mobs are tracked no worse than before`() {
        assertNoWorse(HELD_OUT.map(SyntheticMobs::gate), switches = 2, sharedTracks = 2, wrongTracks = 6)
        assertNoWorse(HELD_OUT.map(SyntheticMobs::twoWay), switches = 110, sharedTracks = 110, wrongTracks = 42)
    }

    private fun assertNoWorse(mobs: List<List<SceneFrame>>, switches: Int, sharedTracks: Int, wrongTracks: Int) {
        val scores = mobs.map { IdentityScore.of(it) }
        val report = scores.joinToString("\n")
        assertTrue(report, scores.all { it.animals == 100 })
        assertTrue(report, scores.sumOf { it.switches } <= switches)
        assertTrue(report, scores.sumOf { it.sharedTracks } <= sharedTracks)
        assertTrue(report, scores.sumOf { abs(it.tracks - it.animals) } <= wrongTracks)
    }

    @Test
    fun `a seed always gives the same mob`() {
        assertEquals(SyntheticMobs.twoWay(1), SyntheticMobs.twoWay(1))
        assertTrue(SyntheticMobs.twoWay(1) != SyntheticMobs.twoWay(2))
    }

    @Test
    fun `mobs have the mistakes of a detector`() {
        val scene = SyntheticMobs.twoWay(1)
        val detections = scene.flatMap { it.detections }
        assertEquals(setOf("sheep", "cow"), detections.mapTo(mutableSetOf()) { it.label })
        assertTrue(detections.any { it.confidence < .25f })
        assertTrue(scene.any { it.detections.size < it.animals.size })
        val gaps = scene.zipWithNext { a, b -> b.time.nanos - a.time.nanos }
        assertTrue(gaps.max() > 2 * gaps.min())
        assertTrue(SyntheticMobs.paddock(1).map { it.detections.size }.average() > 100)
        for (frame in scene) {
            val boxes = frame.detections.map { it.box }
            assertTrue(boxes.withIndex().all { (index, box) -> boxes.drop(index + 1).none { it.overlap(box) > .75f } })
        }
    }

    private companion object {
        val HELD_OUT = 101..105
    }
}
