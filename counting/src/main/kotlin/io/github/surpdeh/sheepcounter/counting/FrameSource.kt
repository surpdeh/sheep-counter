package io.github.surpdeh.sheepcounter.counting

/**
 * A camera or a video file.
 *
 * Calls to `onFrame` never overlap and their frame times strictly increase. A frame
 * is only valid until `onFrame` returns, so a source may reuse or release its buffer.
 */
interface FrameSource<out F : Frame> {
    fun start(onFrame: (F) -> Unit)

    fun stop()
}
