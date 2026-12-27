package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.Detector
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameSource
import io.github.surpdeh.sheepcounter.counting.FrameTime

/** A frame with no pixels, for tests that script what the detector sees. */
data class BlankFrame(
    override val time: FrameTime,
    override val width: Int = 1920,
    override val height: Int = 1080,
) : Frame

/** Delivers the given frames on the calling thread, until they run out or [stop] is called. */
class ListFrameSource<F : Frame>(private val frames: List<F>) : FrameSource<F> {
    private var running = false

    init {
        require(frames.zipWithNext().all { (a, b) -> a.time < b.time }) {
            "Frame times must strictly increase"
        }
    }

    override fun start(onFrame: (F) -> Unit) {
        running = true
        for (frame in frames) {
            if (!running) break
            onFrame(frame)
        }
    }

    override fun stop() {
        running = false
    }
}

/** Returns the detections scripted for each frame time, and nothing for other frames. */
class ScriptedDetector(private val script: Map<FrameTime, List<Detection>>) : Detector<Frame> {
    override fun detect(frame: Frame): List<Detection> = script[frame.time].orEmpty()
}
