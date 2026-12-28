package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.FrameTime

/** Frames per second over the last two seconds of frame times. */
internal class FrameRate {
    private val times = ArrayDeque<FrameTime>()

    /** Returns the rate that includes the frame at [time], or 0 until there are two frames to compare. */
    fun add(time: FrameTime): Float {
        times.addLast(time)
        while (time.nanos - times.first().nanos > WINDOW_NANOS) times.removeFirst()
        val span = time.nanos - times.first().nanos
        return if (span == 0L) 0f else (times.size - 1) * 1e9f / span
    }

    private companion object {
        const val WINDOW_NANOS = 2_000_000_000L
    }
}
