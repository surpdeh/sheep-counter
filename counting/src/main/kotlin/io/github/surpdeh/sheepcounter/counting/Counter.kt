package io.github.surpdeh.sheepcounter.counting

/** Turns the detections of successive frames into a tally. Frame times strictly increase. */
interface Counter {
    /** Forward crossings minus backward crossings, so it can be negative. */
    val tally: Int

    /** Returns what happened in this frame, usually nothing. */
    fun update(time: FrameTime, detections: List<Detection>): List<Crossing>
}

/** One animal passing the counting line. */
data class Crossing(
    val time: FrameTime,
    val trackId: Int,
    val direction: Direction,
)

enum class Direction(val step: Int) {
    FORWARD(1),
    BACKWARD(-1),
}
