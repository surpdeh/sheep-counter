package io.github.surpdeh.sheepcounter.counting

/** Something that explains the tally. Events come in time order. */
sealed interface CountEvent {
    /** When it happened. What happened before the line was locked is only reported when it locks, just before [LineLocked]. */
    val time: FrameTime
}

/** One animal passing the counting line. */
data class Crossing(
    override val time: FrameTime,
    val trackId: Int,
    val direction: Direction,
) : CountEvent

/** The direction of travel is settled, and the line stays where it is until the next reset. */
data class LineLocked(override val time: FrameTime, val travelDegrees: Float) : CountEvent

/** An animal that was lost from view before the line is given up. It is not counted, and may have passed unseen. */
data class Unresolved(
    override val time: FrameTime,
    val trackId: Int,
    val lastSeen: FrameTime,
) : CountEvent

enum class Direction(val step: Int) {
    FORWARD(1),
    BACKWARD(-1),
}
