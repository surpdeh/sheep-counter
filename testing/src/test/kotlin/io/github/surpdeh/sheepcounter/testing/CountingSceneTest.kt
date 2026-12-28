package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.CountEvent
import io.github.surpdeh.sheepcounter.counting.CountingEngine
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.LineLocked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The real tracker and counting engine on scenes whose tally is known. */
class CountingSceneTest {
    private class Result(val tally: Int, val events: List<CountEvent>) {
        val directions = events.filterIsInstance<Crossing>().groupingBy { it.direction }.eachCount()
    }

    private fun count(scene: List<SceneFrame>, width: Int = SyntheticClip.WIDTH, height: Int = SyntheticClip.HEIGHT): Result {
        val engine = CountingEngine()
        val frames = scene.map { engine.update(BlankFrame(it.time, width, height), it.detections) }
        return Result(frames.last().tally, frames.flatMap { it.events })
    }

    private fun countTurned(scene: List<SceneFrame>, degrees: Int) =
        count(scene.turned(degrees.toDouble(), SyntheticClip.WIDTH, SyntheticClip.HEIGHT), width = 1000, height = 1000)

    private fun SyntheticClip.scenes() = listOf(scene, scene.thinnedTo(framesPerSecond = 11.0))

    @Test
    fun `every standard clip gives its true tally and crossings`() {
        for (clip in SyntheticClips.all) {
            for (scene in clip.scenes()) {
                val result = count(scene)
                assertEquals("${clip.name}, ${scene.size} frames", clip.expectedTally, result.tally)
                assertEquals(clip.name, clip.trueCrossings().groupingBy { it.direction }.eachCount(), result.directions)
            }
        }
    }

    @Test
    fun `turning a scene by any angle gives the same tally`() {
        for (clip in SyntheticClips.all) {
            for (scene in clip.scenes()) {
                for (degrees in 0 until 360 step 7) {
                    assertEquals("${clip.name}, ${scene.size} frames, $degrees degrees", clip.expectedTally, countTurned(scene, degrees).tally)
                }
            }
        }
    }

    @Test
    fun `boxes that jitter by a twentieth of their size give the same tally at any angle`() {
        for (clip in SyntheticClips.all) {
            for (scene in clip.scenes()) {
                for (degrees in 0 until 360 step 15) {
                    val shaken = scene.shaken(JITTER, seed = degrees)
                    assertEquals("${clip.name}, ${scene.size} frames, $degrees degrees", clip.expectedTally, countTurned(shaken, degrees).tally)
                }
            }
        }
    }

    /** They stand on the line and on both edges of its dead band, for a minute, while one animal walks past them. */
    @Test
    fun `jitter of animals that stand at the line counts nothing`() {
        val size = .1
        val walker = MovingBox(size, size, listOf(Waypoint(0.0, -.1, .1), Waypoint(3.0, 1.1, .1)))
        for (offset in listOf(-.5, -.25, -.1, 0.0, .1, .25, .5)) {
            val standing = List(3) { MovingBox(size, size, listOf(Waypoint(0.0, .5 + offset * size, .4 + .2 * it))) }
            val clip = SyntheticClip("standing", expectedTally = 1, seconds = 60.0, boxes = listOf(walker) + standing)
            val result = count(clip.scene.shaken(JITTER, seed = 1), width = 1000, height = 1000)
            assertEquals("$offset", 1, result.events.count { it is Crossing })
        }
    }

    @Test
    fun `jitter of animals that stand still does not lock the line`() {
        val standing = List(5) { MovingBox(.1, .2, listOf(Waypoint(0.0, .3 + .1 * it, .5))) }
        val clip = SyntheticClip("standing", expectedTally = 0, seconds = 60.0, boxes = standing)
        for (scene in clip.scenes()) {
            assertTrue(count(scene.shaken(JITTER, seed = 1)).events.none { it is LineLocked })
        }
    }

    @Test
    fun `the same scene always gives the same events, in time order`() {
        for (scene in SyntheticClips.all.map { it.scene } + listOf(SyntheticMobs.twoWay(1))) {
            val events = count(scene).events
            assertEquals(events, count(scene).events)
            assertEquals(events.sortedBy { it.time }, events)
        }
    }

    /**
     * Holds the count to what it is today, with a little room, on mobs that the settings were not chosen on. Lower the
     * numbers when it gets better. In a two-way mob the first animals decide which way is forward, so its sign is free.
     */
    @Test
    fun `mobs are counted no worse than before`() {
        val gates = HELD_OUT.map(SyntheticMobs::gate).map { count(it).tally - it.trueTally() }
        val twoWay = HELD_OUT.map(SyntheticMobs::twoWay).map { abs(count(it).tally) - abs(it.trueTally()) }
        assertTrue("gates off by $gates", gates.sumOf { abs(it) } <= 2)
        assertTrue("two-way mobs off by $twoWay", twoWay.sumOf { abs(it) } <= 20)
    }

    private companion object {
        const val JITTER = .05
        val HELD_OUT = 101..105
    }
}
