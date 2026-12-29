package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.CountedFrame
import io.github.surpdeh.sheepcounter.counting.CountingEngine
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameTime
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

    /** Null while no frame has come since the animals were forgotten. */
    private var lastTime: FrameTime? = null
    private var correction = saved.correction
    private var reset: Reset? = null
    private val history = CountHistory(saved)
    private var log: ((CountStep) -> Unit)? = null

    private val states = MutableStateFlow(now())
    val state: StateFlow<CountState<F>> = states.asStateFlow()

    val saved @Synchronized get() = SavedCount(engine.progress, correction)

    @Synchronized
    fun update(frame: F, detections: List<Detection>): CountedFrame {
        this.frame = frame
        lastTime = frame.time
        val counted = engine.update(frame, detections)
        note { CountStep.Seen(it, frame.width, frame.height, detections, counted) }
        show()
        return counted
    }

    @Synchronized
    fun correct(step: Int) {
        correction += step
        note { CountStep.Corrected(it, step) }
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
        note { CountStep.Reset(it, canUndo) }
        show()
    }

    /** Brings back the count from before the reset, together with what was counted and corrected since. */
    @Synchronized
    fun undoReset() {
        val undone = reset ?: return
        engine.undoReset()
        correction += undone.from.correction
        reset = null
        note(CountStep::UndidReset)
        show()
    }

    @Synchronized
    fun forgetReset() {
        engine.forgetReset()
        reset = null
        note(CountStep::ForgotReset)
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
        note(CountStep::Saved)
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
        lastTime = null
        engine.forgetAnimals()
        history.startAgain(saved)
        show()
    }

    /**
     * Hands every step from now on to [write], after the count and the steps of the last minute, which say what is in view.
     * [write] runs while a frame or a tap waits, so it has to be quick.
     */
    @Synchronized
    fun startLog(open: (SavedCount) -> (CountStep) -> Unit) {
        val write = open(history.start)
        history.steps.forEach(write)
        log = write
    }

    /** Nothing is written after this returns. */
    @Synchronized
    fun stopLog() {
        log = null
    }

    private fun note(step: (FrameTime) -> CountStep) {
        val time = lastTime
        if (time == null) return history.startAgain(saved)
        step(time).let {
            history.add(it, saved)
            log?.invoke(it)
        }
    }

    private fun show() {
        states.value = now()
    }

    private fun now() = engine.current.let { CountState(frame, it, Tally(it.tally, correction), reset) }
}
