package io.github.surpdeh.sheepcounter.capture

import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.RejectedExecutionException
import kotlin.concurrent.thread

class DeliveryTest {
    private class NumberedFrame(number: Long) : Frame {
        override val time = FrameTime(number)
        override val width = 4
        override val height = 3
    }

    private val tasks = ArrayDeque<Runnable>()
    private val seen = mutableListOf<Long>()
    private val delivery = Delivery<NumberedFrame>(tasks::add) { seen += it.time.nanos }

    private fun giveOnAnotherThread(number: Long) = thread { delivery.give(NumberedFrame(number)) }

    private fun Thread.awaitWaiting() {
        while (state != Thread.State.WAITING) Thread.sleep(1)
    }

    @Test(timeout = 10_000)
    fun `the next frame waits for the one before`() {
        delivery.give(NumberedFrame(1))
        val next = giveOnAnotherThread(2)
        next.awaitWaiting()
        assertEquals(1, tasks.size)
        tasks.removeFirst().run()
        next.join()
        tasks.removeFirst().run()
        assertEquals(listOf(1L, 2L), seen)
    }

    @Test
    fun `a frame that is not newer is dropped`() {
        for (number in listOf(2L, 2L, 1L)) {
            delivery.give(NumberedFrame(number))
            tasks.removeFirstOrNull()?.run()
        }
        assertEquals(listOf(2L), seen)
    }

    @Test(timeout = 10_000)
    fun `stopping drops the waiting frame, even when the one before never runs`() {
        delivery.give(NumberedFrame(1))
        val next = giveOnAnotherThread(2)
        next.awaitWaiting()
        delivery.stop()
        next.join()
        assertFalse(next.isAlive)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertTrue(seen.isEmpty())
    }

    @Test(timeout = 10_000)
    fun `a closed executor drops frames`() {
        val closed = Delivery<NumberedFrame>({ throw RejectedExecutionException() }) { seen += it.time.nanos }
        closed.give(NumberedFrame(1))
        closed.give(NumberedFrame(2))
        assertTrue(seen.isEmpty())
    }
}
