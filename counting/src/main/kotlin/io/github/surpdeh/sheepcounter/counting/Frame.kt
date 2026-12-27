package io.github.surpdeh.sheepcounter.counting

/**
 * When a frame was captured, on the source's own timeline. All motion maths uses
 * this, never the wall clock, so a replayed file counts the same as a live camera.
 */
@JvmInline
value class FrameTime(val nanos: Long) : Comparable<FrameTime> {
    override fun compareTo(other: FrameTime): Int = nanos.compareTo(other.nanos)
}

/** One video frame. Implementations add the pixels in whatever form their detector reads. */
interface Frame {
    val time: FrameTime
    val width: Int
    val height: Int
}
