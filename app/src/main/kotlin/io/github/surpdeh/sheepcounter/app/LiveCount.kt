package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.CountedFrame
import io.github.surpdeh.sheepcounter.counting.CountingEngine
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.Progress
import io.github.surpdeh.sheepcounter.counting.Tally
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Everything that the screen shows of the count at one moment, so that the boxes, the line and the tally agree. */
data class CountState<out F : Frame>(
    /** The frame that [count] belongs to, or null while there is no picture to draw boxes on. */
    val frame: F?,
    val count: CountedFrame,
    val tally: Tally,
    /** The last reset, while it can be undone. */
    val reset: Reset?,
)

/** Two resets are never equal, so each gets its own time to be undone. */
class Reset(val from: Tally)

/** What has to outlive the app's process. */
data class SavedCount(val progress: Progress = Progress(), val correction: Int = 0)

/**
 * The automatic count and the corrections by hand, kept apart.
 *
 * Frames come from one thread and taps from another. Every function is quick, so detect objects before you call [update].
 * [save] writes one small row while a frame waits, so that no animal is counted between the write and the reset.
 */
class LiveCount<F : Frame>(saved: SavedCount = SavedCount()) {
    private val engine = CountingEngine(saved = saved.progress)
    private var frame: F? = null
    private var correction = saved.correction
    private var reset: Reset? = null

    private val states = MutableStateFlow(now())
    val state: StateFlow<CountState<F>> = states.asStateFlow()

    val saved @Synchronized get() = SavedCount(engine.progress, correction)

    @Synchronized
    fun update(frame: F, detections: List<Detection>): CountedFrame {
        this.frame = frame
        return engine.update(frame, detections).also { show() }
    }

    @Synchronized
    fun correct(step: Int) {
        correction += step
        show()
    }

    /** A second tap on Reset, when there is nothing to lose any more, leaves the first one to be undone. */
    @Synchronized
    fun reset() {
        val tally = now().tally
        val canUndo = tally != Tally() || engine.current.isLocked
        engine.reset(canUndo)
        correction = 0
        if (canUndo) reset = Reset(tally)
        show()
    }

    /** Brings back the count from before the reset, together with what was counted and corrected since. */
    @Synchronized
    fun undoReset() {
        val undone = reset ?: return
        engine.undoReset()
        correction += undone.from.correction
        reset = null
        show()
    }

    @Synchronized
    fun forgetReset() {
        engine.forgetReset()
        reset = null
        show()
    }

    /**
     * Hands the tally to [store], then starts again from zero. There is no undo, because [store] has it.
     * Returns null when there is nothing to save. When [store] throws, the count stays as it was.
     */
    @Synchronized
    fun save(store: (Tally) -> Unit): Tally? {
        val tally = now().tally
        if (tally == Tally()) return null
        store(tally)
        engine.reset(canUndo = false)
        engine.forgetReset()
        correction = 0
        reset = null
        show()
        return tally
    }

    /** Takes the boxes away until the next frame. */
    @Synchronized
    fun hideBoxes() {
        frame = null
        show()
    }

    /** Forgets the animals in view, but not the tally or the line. */
    @Synchronized
    fun forgetAnimals() {
        frame = null
        engine.forgetAnimals()
        show()
    }

    private fun show() {
        states.value = now()
    }

    private fun now() = engine.current.let { CountState(frame, it, Tally(it.tally, correction), reset) }
}
