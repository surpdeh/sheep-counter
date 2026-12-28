package io.github.surpdeh.sheepcounter.capture

import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameTime
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore

/** Hands frames from one thread to [onFrame] on [executor], one at a time and in time order. */
internal class Delivery<F : Frame>(private val executor: Executor, private val onFrame: (F) -> Unit) {
    private val free = Semaphore(1)
    private var last: FrameTime? = null

    @Volatile
    private var isStopped = false

    /** Waits until [onFrame] has finished with the frame before. */
    fun give(frame: F) {
        if (last.let { it != null && frame.time <= it }) return
        last = frame.time
        free.acquireUninterruptibly()
        if (isStopped) return free.release()
        try {
            executor.execute {
                try {
                    if (!isStopped) onFrame(frame)
                } finally {
                    free.release()
                }
            }
        } catch (_: RejectedExecutionException) {
            // The app is closing.
            free.release()
        }
    }

    /** Also lets go of a thread that waits in [give], because a closing [executor] can drop the frame it waits for. */
    fun stop() {
        isStopped = true
        free.release()
    }
}
