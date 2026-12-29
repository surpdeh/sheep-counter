package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.CountingEngine
import io.github.surpdeh.sheepcounter.counting.Crossing
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.Tally
import io.github.surpdeh.sheepcounter.testing.BlankFrame
import io.github.surpdeh.sheepcounter.testing.SceneFrame
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import kotlin.concurrent.thread

class LiveCountTest {
    private var count = LiveCount<Frame>()
    private val state get() = count.state.value

    private val scene = SyntheticClips.all.single { it.name == "crossing" }.scene

    private val SceneFrame.frame get() = BlankFrame(time)

    private fun show(frames: List<SceneFrame> = scene) = frames.forEach { count.update(it.frame, it.detections) }

    /** The scene up to and after the moment when the first animals are counted. */
    private fun halves(): Pair<List<SceneFrame>, List<SceneFrame>> {
        val engine = CountingEngine()
        val counted = scene.indexOfFirst { engine.update(it.frame, it.detections).tally > 0 } + 1
        return scene.take(counted) to scene.drop(counted)
    }

    @Test
    fun screenAgreesWithTheEngineAfterEveryFrame() {
        val engine = CountingEngine()
        count.correct(-1)
        for (shown in scene) {
            val frame = shown.frame
            val counted = engine.update(frame, shown.detections)
            count.update(frame, shown.detections)
            assertSame(frame, state.frame)
            assertEquals(counted, state.count)
            assertEquals(Tally(counted.tally, -1), state.tally)
        }
        assertEquals(Tally(3, -1), state.tally)
    }

    @Test
    fun correctionsStayApartFromTheAutomaticCount() {
        show()
        repeat(3) { count.correct(1) }
        count.correct(-1)
        assertEquals(Tally(3, 2), state.tally)
        assertEquals(3, count.saved.progress.tally)
        assertEquals(2, count.saved.correction)
    }

    @Test
    fun resetClearsBothAndUnlocksTheLine() {
        show()
        count.correct(1)
        count.reset()
        assertEquals(Tally(), state.tally)
        assertNull(state.count.travelDegrees)
        assertEquals(Tally(3, 1), state.reset?.from)
    }

    @Test
    fun undoRestoresTheCountWithWhatCameSince() {
        val (before, after) = halves()
        show(before)
        val counted = state.tally.counted
        val line = state.count.travelDegrees
        count.correct(2)
        count.reset()
        count.undoReset()
        assertEquals(Tally(counted, 2), state.tally)
        assertEquals(line, state.count.travelDegrees)
        assertNull(state.reset)

        count.reset()
        show(after)
        count.correct(-1)
        count.undoReset()
        assertEquals(Tally(3, 1), state.tally)
    }

    @Test
    fun secondResetWithNothingToLoseKeepsTheUndo() {
        show()
        count.reset()
        count.reset()
        count.undoReset()
        assertEquals(Tally(3), state.tally)
    }

    @Test
    fun correctionAloneCanBeUndone() {
        count.correct(4)
        count.reset()
        count.undoReset()
        assertEquals(Tally(0, 4), state.tally)
    }

    @Test
    fun resetOfNothingOffersNoUndo() {
        count.reset()
        assertNull(state.reset)
    }

    @Test
    fun forgottenResetStays() {
        show()
        count.reset()
        assertNotNull(state.reset)
        count.forgetReset()
        assertNull(state.reset)
        count.undoReset()
        assertEquals(Tally(), state.tally)
    }

    @Test
    fun saveHandsOverTheTallyAndStartsAgain() {
        show()
        count.correct(1)
        val stored = mutableListOf<Tally>()
        assertEquals(Tally(3, 1), count.save(stored::add))
        assertEquals(listOf(Tally(3, 1)), stored)
        assertEquals(Tally(), state.tally)
        assertNull(state.count.travelDegrees)
        assertNull(state.reset)
        assertEquals(SavedCount(), count.saved)
    }

    @Test
    fun animalsAfterASaveCountTowardsTheNext() {
        val (before, after) = halves()
        show(before)
        val first = count.save {}
        show(after)
        assertEquals(3, first!!.counted + state.tally.counted)
    }

    @Test
    fun saveThatFailsKeepsTheCount() {
        show()
        count.reset()
        show()
        count.correct(-1)
        val before = state
        assertThrows(IOException::class.java) { count.save { throw IOException() } }
        assertEquals(before, state)
        count.undoReset()
        assertEquals(Tally(6, -1), state.tally)
    }

    @Test
    fun savedCountCannotComeBackThroughAnOlderReset() {
        show()
        count.reset()
        count.correct(1)
        count.save {}
        assertNull(state.reset)
        count.undoReset()
        assertEquals(Tally(), state.tally)
    }

    @Test
    fun nothingToSaveChangesNothing() {
        show()
        count.reset()
        assertNull(count.save { error("There is nothing to store") })
        count.undoReset()
        assertEquals(Tally(3), state.tally)
    }

    @Test
    fun negativeAndCorrectedToZeroAreSaved() {
        count.correct(-1)
        assertEquals(Tally(0, -1), count.save {})
        show()
        count.correct(-3)
        assertEquals(Tally(3, -3), count.save {})
        assertEquals(Tally(), state.tally)
    }

    @Test
    fun losingThePictureKeepsTheTallyAndTheLine() {
        show()
        val line = state.count.travelDegrees
        count.forgetAnimals()
        assertNull(state.frame)
        assertEquals(emptySet<Int>(), state.count.countedTracks)
        assertEquals(Tally(3) to line, state.tally to state.count.travelDegrees)
    }

    @Test
    fun savedCountGoesOn() {
        show()
        count.correct(-1)
        val saved = count.saved
        count = LiveCount(saved)
        assertEquals(Tally(3, -1), state.tally)
        assertEquals(saved, count.saved)
        show()
        assertEquals(Tally(6, -1), state.tally)
    }

    @Test
    fun tapsDuringFramesAreNotLost() {
        var passed = 0
        val frames = thread { for (shown in scene) passed += count.update(shown.frame, shown.detections).events.count { it is Crossing } }
        val taps = List(4) { thread { repeat(500) { count.correct(1) } } }
        (taps + frames).forEach { it.join() }
        assertEquals(3, passed)
        assertEquals(Tally(3, 2000), state.tally)
    }
}
