package io.github.surpdeh.sheepcounter.counting

import org.junit.Assert.assertEquals
import org.junit.Test

class PacerTest {
    private var now = 1_000L

    private fun arrivals(pace: Pace, workNanos: Long): List<Long> {
        val start = now
        val pacer = Pacer(pace, nanoTime = { now }, sleepNanos = { now += it })
        return listOf(500L, 540L, 700L).map { time ->
            pacer.await(FrameTime(time))
            (now - start).also { now += workNanos }
        }
    }

    @Test
    fun realTimeKeepsTheGapsBetweenFrames() {
        assertEquals(listOf(0L, 40L, 200L), arrivals(Pace.REAL_TIME, workNanos = 10))
    }

    @Test
    fun realTimeRunsLateThenCatchesUpWhenTheConsumerIsSlow() {
        assertEquals(listOf(0L, 90L, 200L), arrivals(Pace.REAL_TIME, workNanos = 90))
    }

    @Test
    fun fastDoesNotWait() {
        assertEquals(listOf(0L, 10L, 20L), arrivals(Pace.AS_FAST_AS_POSSIBLE, workNanos = 10))
    }
}
