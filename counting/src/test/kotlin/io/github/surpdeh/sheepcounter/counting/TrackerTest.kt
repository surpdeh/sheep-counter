package io.github.surpdeh.sheepcounter.counting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerTest {
    private val tracker = Tracker()

    private fun animal(x: Double, y: Double = .5, label: String = "sheep", confidence: Float = .8f, width: Double = .1) =
        Detection(
            BoundingBox((x - width / 2).toFloat(), (y - .1).toFloat(), (x + width / 2).toFloat(), (y + .1).toFloat()),
            label,
            confidence,
        )

    private fun see(seconds: Double, vararg detections: Detection) =
        tracker.update(FrameTime((seconds * 1e9).toLong()), detections.toList())

    /** Walks at 0.2 frame widths a second from x = 0.2, at 10 frames a second, for a second. */
    private fun walkForASecond() = (0..10).map { see(it * .1, animal(.2 + it * .02)) }.last().single()

    private val Track.x get() = (box.left + box.right) / 2

    @Test
    fun `an animal gets a number in its second frame and keeps it`() {
        assertEquals(emptyList<Track>(), see(0.0, animal(.2)))
        assertEquals(listOf(1), see(.1, animal(.22)).map { it.id })
        assertEquals(listOf(1), see(.2, animal(.24), animal(.8)).map { it.id })
        assertEquals(listOf(1, 2), see(.3, animal(.26), animal(.8)).map { it.id })
    }

    @Test
    fun `a box that shows once gets no number`() {
        see(0.0, animal(.2))
        see(.1)
        assertEquals(emptyList<Track>(), see(.2, animal(.2)))
        assertEquals(listOf(1), see(.3, animal(.2)).map { it.id })
    }

    @Test
    fun `a new label does not make a new animal`() {
        see(0.0, animal(.2))
        see(.1, animal(.22))
        assertEquals(listOf(1 to "sheep"), see(.2, animal(.24, label = "cow")).map { it.id to it.label })
        see(.3, animal(.26, label = "cow"))
        assertEquals(listOf(1 to "cow"), see(.4, animal(.28, label = "cow")).map { it.id to it.label })
    }

    @Test
    fun `a weak detection keeps an animal in sight`() {
        walkForASecond()
        val track = see(1.1, animal(.42, confidence = .15f)).single()
        assertEquals(1 to false, track.id to track.isHidden)
        assertTrue(see(1.2, animal(.44, confidence = .05f)).single().isHidden)
    }

    @Test
    fun `weak detections alone never make an animal`() {
        repeat(10) { assertEquals(emptyList<Track>(), see(it * .1, animal(.5, confidence = .2f))) }
    }

    @Test
    fun `a weak detection does not bring back a hidden animal`() {
        walkForASecond()
        see(1.1)
        assertTrue(see(1.2, animal(.44, confidence = .2f)).single().isHidden)
        assertEquals(1 to false, see(1.3, animal(.46)).single().let { it.id to it.isHidden })
    }

    @Test
    fun `a hidden animal is expected to walk on and has the same number when it is back`() {
        walkForASecond()
        val hidden = (11..24).map { see(it * .1).single() }
        assertTrue(hidden.all { it.isHidden && it.id == 1 && it.lastSeen == FrameTime(1_000_000_000) })
        assertEquals(.68f, hidden.last().x, .01f)
        assertEquals(1 to false, see(2.5, animal(.7)).single().let { it.id to it.isHidden })
    }

    @Test
    fun `a detection goes to the animal just seen and not to a hidden one beside it`() {
        (0..10).forEach { see(it * .1, animal(.5), animal(.6)) }
        (11..20).forEach { see(it * .1, animal(.6)) }
        assertEquals(listOf(1 to true, 2 to false), see(2.1, animal(.58)).map { it.id to it.isHidden })
    }

    @Test
    fun `an animal that stays hidden is given up after two seconds`() {
        walkForASecond()
        assertEquals(1, see(2.95).size)
        assertEquals(0, see(3.05).size)
        see(3.1, animal(.62))
        assertEquals(listOf(2), see(3.2, animal(.64)).map { it.id })
    }

    @Test
    fun `an animal that walks out of the frame is given up at once`() {
        (0..10).forEach { see(it * .1, animal(.75 + it * .02)) }
        assertEquals(1, see(1.1).size)
        assertEquals(0, see(1.4).size)
    }

    @Test
    fun `animals that stood still keep their numbers over a long gap between frames`() {
        fun standing() = arrayOf(animal(.2), animal(.5), animal(.8))
        (0..10).forEach { see(it * .1, *standing()) }
        val after = see(4.0, *standing())
        assertEquals(listOf(1, 2, 3), after.map { it.id })
        assertTrue(after.none { it.isHidden })
    }

    @Test
    fun `uneven frame times do not change the speed`() {
        val times = listOf(0.0, .05, .3, .34, .5, .9, .95, 1.0, 1.4, 1.5)
        val track = times.map { see(it, animal(.2 + .2 * it, y = .3 + .1 * it)) }.last().single()
        assertEquals(.2f, track.velocityX, .01f)
        assertEquals(.1f, track.velocityY, .01f)
        assertEquals(.5f, track.x, .005f)
    }

    @Test
    fun `an animal that is slowly covered keeps its speed`() {
        walkForASecond()
        for (step in 1..4) {
            val front = .45 + step * .02
            val shown = .1 - step * .02
            see(1.0 + step * .1, animal(front - .1 + shown / 2, width = shown))
        }
        assertEquals(.2f, see(1.5).single().velocityX, .02f)
    }

    @Test
    fun `an animal that turns round in a stride keeps its number`() {
        (0..10).forEach { see(it * .1, animal(.2 + it * .035)) }
        val back = (1..5).map { see(1.0 + it * .1, animal(.55 - it * .035)) }.last().single()
        assertEquals(1 to false, back.id to back.isHidden)
        assertTrue(back.velocityX < 0)
    }

    @Test
    fun `an animal that appears a body length behind a lost one is a new animal`() {
        walkForASecond()
        see(1.1, animal(.3))
        assertEquals(listOf(1 to true, 2 to false), see(1.2, animal(.28)).map { it.id to it.isHidden })
    }

    @Test
    fun `the box to draw is the one just detected`() {
        walkForASecond()
        val covered = animal(.4, width = .06)
        assertEquals(covered.box, see(1.1, covered).single().seenBox)
        assertEquals(null, see(1.2).single().seenBox)
    }

    @Test
    fun `animals keep their numbers when they pass each other`() {
        val last = (0..20).map { see(it * .1, animal(.2 + it * .03), animal(.8 - it * .03, y = .55)) }.last()
        assertEquals(listOf(1, 2), last.map { it.id })
        assertEquals(.8f, last[0].x, .02f)
        assertEquals(.2f, last[1].x, .02f)
    }
}
