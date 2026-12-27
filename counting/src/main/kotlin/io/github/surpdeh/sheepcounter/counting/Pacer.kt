package io.github.surpdeh.sheepcounter.counting

enum class Pace {
    /** Frames arrive no sooner than their timestamps say. */
    REAL_TIME,
    AS_FAST_AS_POSSIBLE,
}

/**
 * Holds back the frames of a file until they are due. It never drops a frame, so both
 * paces deliver the same frames: a slow consumer makes a real-time replay run late.
 */
class Pacer(
    private val pace: Pace,
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleepNanos: (Long) -> Unit = { Thread.sleep(it / 1_000_000, (it % 1_000_000).toInt()) },
) {
    private var startedAt: Long? = null
    private var firstFrame = FrameTime(0)

    /** Returns when the frame at [time] is due. The first frame is due at once. */
    fun await(time: FrameTime) {
        if (pace == Pace.AS_FAST_AS_POSSIBLE) return
        val now = nanoTime()
        val start = startedAt ?: now.also {
            startedAt = it
            firstFrame = time
        }
        val early = (time.nanos - firstFrame.nanos) - (now - start)
        if (early > 0) sleepNanos(early)
    }
}
