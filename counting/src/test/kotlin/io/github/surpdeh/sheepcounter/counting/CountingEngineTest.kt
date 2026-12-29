package io.github.surpdeh.sheepcounter.counting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CountingEngineTest {
    private var engine = CountingEngine()
    private val events = mutableListOf<CountEvent>()

    private var height = 1000

    private class BlankFrame(override val time: FrameTime, override val height: Int) : Frame {
        override val width = 1000
    }

    private fun animal(x: Double, y: Double = .5) =
        Detection(BoundingBox((x - .05).toFloat(), (y - .05).toFloat(), (x + .05).toFloat(), (y + .05).toFloat()), "sheep", .8f)

    /** Shows the animals at 20 frames a second. [place] gives each one's middle, or null while it cannot be seen. */
    private fun film(seconds: ClosedFloatingPointRange<Double>, vararg place: (Double) -> Double?): CountedFrame {
        val ticks = Math.round(seconds.start * 20)..Math.round(seconds.endInclusive * 20)
        return ticks.map { tick ->
            val animals = place.mapIndexedNotNull { index, x -> x(tick / 20.0)?.let { animal(it, y = .4 + .2 * index) } }
            engine.update(BlankFrame(FrameTime(tick * 50_000_000), height), animals).also { events += it.events }
        }.last()
    }

    private val crossings get() = events.filterIsInstance<Crossing>().map { it.trackId to it.direction }

    @Test
    fun `an animal that passed before the line was locked is counted at the time it passed`() {
        val early = film(0.0..0.6, { .45 + .3 * it })
        assertEquals(0 to false, early.tally to early.isLocked)
        val late = film(0.65..1.5, { .45 + .3 * it })
        assertEquals(1 to true, late.tally to late.isLocked)
        assertEquals(setOf(1), late.countedTracks)

        val (crossing, locked) = events
        // It has to be a quarter of its length past the line.
        assertEquals(.25, (crossing as Crossing).time.nanos / 1e9, .06)
        assertTrue((locked as LineLocked).time > FrameTime(600_000_000))
        assertEquals(1, crossing.direction.step)
    }

    @Test
    fun `the direction is clockwise from right in the picture`() {
        assertEquals(180f, film(0.0..2.0, { .8 - .3 * it }).travelDegrees!!, 1f)
    }

    @Test
    fun `an animal that turns back is taken off again`() {
        film(0.0..2.0, { .2 + .3 * it })
        val back = film(2.05..4.0, { .8 - .3 * (it - 2) })
        assertEquals(listOf(1 to Direction.FORWARD, 1 to Direction.BACKWARD), crossings)
        assertEquals(0, back.tally)
        assertEquals(emptySet<Int>(), back.countedTracks)
    }

    @Test
    fun `the tally goes below zero when more animals come back than went`() {
        film(0.0..2.0, { .2 + .3 * it })
        assertEquals(-1, film(2.05..4.5, { null }, { .9 - .3 * (it - 2) }, { .85 - .3 * (it - 2) }).tally)
    }

    @Test
    fun `a locked line does not turn`() {
        val locked = film(0.0..2.0, { .2 + .3 * it }).travelDegrees
        assertEquals(locked, film(2.05..5.0, { null }, { .9 - .3 * (it - 2) }).travelDegrees)
    }

    @Test
    fun `an animal hidden at the line counts when it is back, and not before`() {
        val hidden = film(0.0..2.4, { if (it < .8) .2 + .3 * it else null }, { .1 + .3 * it })
        assertEquals(1, hidden.tally)
        assertEquals(2, film(2.45..2.6, { .2 + .3 * it }, { .1 + .3 * it }).tally)
    }

    @Test
    fun `an animal lost before the line is not counted but is reported`() {
        val last = film(0.0..4.0, { if (it <= 1) .2 + .15 * it else null }, { (.1 + .3 * it).takeIf { x -> x < 1 } })
        assertEquals(1, last.tally)
        val lost = events.filterIsInstance<Unresolved>().single()
        assertEquals(1 to FrameTime(1_000_000_000), lost.trackId to lost.lastSeen)
        assertEquals(3.0, lost.time.nanos / 1e9, .06)
    }

    @Test
    fun `an animal lost before the line is reported when it was fast enough to be out of the frame by now`() {
        film(0.0..4.0, { (.2 + .4 * it).takeIf { x -> x < .45 } }, { (.1 + .3 * it).takeIf { x -> x < 1 } })
        assertEquals(listOf(1), events.filterIsInstance<Unresolved>().map { it.trackId })
    }

    @Test
    fun `turning the phone keeps the line and the tally`() {
        film(0.0..2.0, { .2 + .3 * it })
        height = 2000
        val upright = film(2.05..5.0, { null }, { .1 + .3 * (it - 2) })
        assertEquals(2 to 0f, upright.tally to upright.travelDegrees!!)
    }

    @Test
    fun `an animal lost before the line was locked is reported when it locks`() {
        film(0.0..4.0, { if (it <= .3) .2 + .1 * it else null })
        assertEquals(emptyList<CountEvent>(), events)
        film(4.05..6.0, { null }, { .2 + .3 * (it - 4) })
        assertEquals(listOf(1), events.filterIsInstance<Unresolved>().map { it.trackId })
    }

    @Test
    fun `an animal that turns and leaves the way it came is not reported`() {
        film(0.0..2.0, { .2 + .3 * it })
        film(2.05..6.0, { null }, { (.1 + .2 * (it - 2)).takeIf { _ -> it < 3 } ?: (.3 - .3 * (it - 3)).takeIf { x -> x > .02 } })
        assertEquals(1, crossings.size)
        assertEquals(emptyList<Unresolved>(), events.filterIsInstance<Unresolved>())
    }

    @Test
    fun `a reset starts from zero and lets the line turn again`() {
        film(0.0..2.0, { .2 + .3 * it })
        engine.reset()
        val after = film(2.05..2.1, { .2 + .3 * it })
        assertEquals(0 to false, after.tally to after.isLocked)
        assertEquals(null, after.travelDegrees)
        val other = film(2.15..5.0, { null }, { .9 - .3 * (it - 2.15) })
        assertEquals(180f, other.travelDegrees!!, 1f)
        assertEquals(1, other.tally)
    }

    @Test
    fun `an animal on the line at a reset is counted once, afterwards`() {
        val before = film(0.0..1.7, { .8 + .3 * (it - 1.7) }, { .5 + .3 * (it - 1.7) })
        assertEquals(1, before.tally)
        engine.reset()
        assertEquals(1, film(1.75..3.0, { null }, { .5 + .3 * (it - 1.7) }).tally)
        assertEquals(listOf(1, 2), crossings.map { it.first })
    }

    @Test
    fun `undoing a reset counts what passed in the meantime`() {
        film(0.0..2.0, { .2 + .3 * it })
        engine.reset()
        assertEquals(0 to null, engine.current.tally to engine.current.travelDegrees)
        assertEquals(emptySet<Int>(), engine.current.countedTracks)
        film(2.05..4.0, { null }, { .1 + .3 * (it - 2) })

        engine.undoReset()

        assertEquals(2 to true, engine.current.tally to engine.current.isLocked)
        assertEquals(0f, engine.current.travelDegrees!!, 1f)
        assertEquals(3, film(4.05..6.0, { null }, { null }, { .1 + .3 * (it - 4) }).tally)
    }

    @Test
    fun `undoing a reset straight away marks the counted animals again`() {
        val before = film(0.0..2.0, { .2 + .3 * it })
        engine.reset()
        engine.undoReset()
        assertEquals(before.copy(events = emptyList()), engine.current)
    }

    @Test
    fun `a reset before the line is locked forgets who passed, unless it is undone`() {
        film(0.0..0.6, { .45 + .3 * it })
        engine.reset()
        assertEquals(0, film(0.65..1.5, { .45 + .3 * it }).tally)
        engine.undoReset()
        assertEquals(1, engine.current.tally)
    }

    @Test
    fun `a reset that cannot be undone keeps the undo of the one before`() {
        film(0.0..2.0, { .2 + .3 * it })
        engine.reset()
        engine.reset(canUndo = false)
        engine.undoReset()
        assertEquals(1, engine.current.tally)
    }

    @Test
    fun `a forgotten reset cannot be undone`() {
        film(0.0..2.0, { .2 + .3 * it })
        engine.reset()
        engine.forgetReset()
        engine.undoReset()
        assertEquals(0, engine.current.tally)
    }

    @Test
    fun `a new engine goes on with the saved tally and line`() {
        film(0.0..2.0, { .2 + .3 * it })
        engine = CountingEngine(saved = engine.progress)
        assertEquals(1 to true, engine.current.tally to engine.current.isLocked)
        assertEquals(0, film(0.0..2.0, { .8 - .3 * it }).tally)
    }

    @Test
    fun `animals are forgotten when the camera was away, but not the tally, the line or the undo`() {
        film(0.0..1.0, { .2 + .3 * it }, { .4 + .3 * it })
        val line = engine.current.travelDegrees
        assertEquals(1, engine.current.tally)
        engine.forgetAnimals()
        assertEquals(emptyList<Track>(), engine.current.tracks)
        // Another animal, seen first where the uncounted one would have been after the line.
        val after = film(1.05..2.0, { .55 + .3 * (it - 1) })
        assertEquals(1 to line, after.tally to after.travelDegrees)

        engine.reset()
        engine.forgetAnimals()
        engine.undoReset()
        assertEquals(1 to line, engine.current.tally to engine.current.travelDegrees)
    }
}
