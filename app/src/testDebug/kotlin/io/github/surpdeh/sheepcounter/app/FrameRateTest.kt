package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.FrameTime
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRateTest {
    private val rate = FrameRate()

    private fun addFrames(fromMillis: Int, untilMillis: Int, step: Int) =
        (fromMillis until untilMillis step step).map { rate.add(FrameTime(it * 1_000_000L)) }.last()

    @Test
    fun `one frame has no rate`() = assertEquals(0f, rate.add(FrameTime(5)))

    @Test
    fun `the rate follows a change within two seconds`() {
        assertEquals(20f, addFrames(0, 5_000, step = 50), .1f)
        assertEquals(10f, addFrames(5_000, 7_200, step = 100), .1f)
    }
}
