package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.testing.SceneFrame
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BenchmarkTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val mobs = mobClips(listOf(1, 2, 3))

    private fun BenchmarkClip.with(
        scene: List<SceneFrame> = this.scene,
        forwardDegrees: Double = this.forwardDegrees,
        trueTally: Int = this.trueTally,
        passings: List<MarkedPassing>? = this.passings,
    ) = BenchmarkClip(name, place, width, height, scene, forwardDegrees, trueTally, passings)

    /** Three animals walk right along the middle of the picture, and pass at 1.5, 2.3 and 3.1 seconds. */
    private fun threeAnimals(vararg passings: MarkedPassing) = BenchmarkClip(
        "three", "race", SyntheticClip.WIDTH, SyntheticClip.HEIGHT, SyntheticClips.crossing.scene,
        forwardDegrees = 0.0, trueTally = passings.sumOf { if (it.direction == "forward") 1 else -1 }, passings.toList(),
    )

    private fun passing(seconds: Double, y: Double = .5, direction: String = "forward") = MarkedPassing(seconds, .5, y, direction)

    private fun scoreOf(clip: BenchmarkClip) = benchmark(listOf(clip)).clips.single()

    private fun mistakes(score: ClipScore) = listOf(score.missed, score.doubleCounts, score.falseCounts, score.wrongDirection)

    @Test
    fun theSameClipsGiveTheSameReport() {
        assertEquals(json.encodeToString(benchmark(mobs)), json.encodeToString(benchmark(mobClips(listOf(1, 2, 3)))))
    }

    @Test
    fun aDetectorThatMissesMoreScoresWorse() {
        val random = Random(1)
        val worse = mobs.map { clip ->
            clip.with(scene = clip.scene.map { frame -> frame.copy(detections = frame.detections.filter { random.nextDouble() > .5 }) })
        }
        val (before, after) = listOf(mobs, worse).map { benchmark(it) }

        for ((good, bad) in before.summaries.zip(after.summaries)) {
            assertTrue("${bad.place}: $bad after $good", bad.averageErrorPercent > good.averageErrorPercent)
        }
        assertTrue(after.clips.sumOf { it.missed!! } > before.clips.sumOf { it.missed!! })
    }

    @Test
    fun aPerfectCountHasNoMistakes() {
        val score = scoreOf(threeAnimals(passing(1.5), passing(2.3), passing(3.1)))
        assertEquals(3, score.tally)
        assertEquals(0, score.error)
        assertEquals(listOf(0, 0, 0, 0), mistakes(score))
        assertEquals(0, score.identitySwitches)
    }

    @Test
    fun eachKindOfMistakeIsNamed() {
        val missed = threeAnimals(passing(1.5), passing(2.3), passing(3.1), passing(2.3, y = .9))
        assertEquals(listOf(1, 0, 0, 0), mistakes(scoreOf(missed)))

        val double = threeAnimals(passing(1.5), passing(2.3))
        assertEquals(listOf(0, 1, 0, 0), mistakes(scoreOf(double)))

        val elsewhere = threeAnimals(passing(1.5, y = .1), passing(2.3), passing(3.1))
        assertEquals(listOf(1, 1, 0, 0), mistakes(scoreOf(elsewhere)))

        val nobodyThere = threeAnimals(passing(4.9, y = .1))
        assertEquals(listOf(1, 0, 3, 0), mistakes(scoreOf(nobodyThere)))

        val wrongWay = threeAnimals(passing(1.5), passing(2.3), passing(3.1, direction = "backward"))
        assertEquals(listOf(0, 0, 0, 1), mistakes(scoreOf(wrongWay)))
    }

    @Test
    fun theMistakesExplainTheErrorWhenAllWalkOneWay() {
        for (score in benchmark(mobs).clips.filter { it.place == "gate" && it.wrongDirection == 0 }) {
            assertEquals(score.clip, score.error, score.doubleCounts!! + score.falseCounts!! - score.missed!!)
        }
    }

    @Test
    fun theSummaryAveragesTheSizeOfTheErrors() {
        val clip = threeAnimals(passing(1.5), passing(2.3), passing(3.1))
        val report = benchmark(
            listOf(clip, clip.with(trueTally = 2, passings = null), clip.with(trueTally = 4, passings = null), clip.with(trueTally = 6, passings = null)),
        )
        assertEquals(listOf(0.0, 50.0, -25.0, -50.0), report.clips.map { it.errorPercent })
        assertEquals(Summary("all", 4, averageErrorPercent = 31.25, within1Percent = 1, within1PercentShare = 25.0), report.summaries[0])
        assertEquals(listOf("all", "race"), report.summaries.map { it.place })
        assertEquals(listOf(null, null, null, null), mistakes(report.clips[1]))
    }

    @Test
    fun aLineThatFacesTheOtherWayIsNotAnError() {
        val left = threeAnimals(passing(1.5), passing(2.3), passing(3.1))
            .with(forwardDegrees = 180.0, trueTally = -3, passings = listOf(1.5, 2.3, 3.1).map { passing(it, direction = "backward") })
        val score = scoreOf(left)
        assertTrue(score.isReversed)
        assertEquals(-3, score.tally)
        assertEquals(listOf(0, 0, 0, 0), mistakes(score))
    }

    @Test
    fun aSetIsReadFromFiles() {
        folder.newFile("boxes.json").writeText(json.encodeToString(SyntheticClips.crossing.toBoxList()))
        val set = folder.newFile("set.json")
        set.writeText("""[{"clip": "a", "place": "gate", "boxes": "boxes.json", "forwardDegrees": 0, "trueTally": 4}]""")
        val score = benchmark(readClips(set)).clips.single()
        assertEquals(listOf("a", "gate", 4, 3, -1), with(score) { listOf(clip, place, trueTally, tally, error) })
        assertEquals(25.0, abs(score.errorPercent), 0.0)
    }
}
