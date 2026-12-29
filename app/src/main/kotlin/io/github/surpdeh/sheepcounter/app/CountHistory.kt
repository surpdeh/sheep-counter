package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.CountedFrame
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.FoundBox
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.LoggedTrack
import io.github.surpdeh.sheepcounter.counting.toRecord

/** One thing that changed the count. A tap has the time of the last frame before it. */
sealed interface CountStep {
    val time: FrameTime

    class Seen(
        override val time: FrameTime,
        val width: Int,
        val height: Int,
        val detections: List<Detection>,
        val counted: CountedFrame,
    ) : CountStep

    class Corrected(override val time: FrameTime, val by: Int) : CountStep

    class Reset(override val time: FrameTime, val canUndo: Boolean) : CountStep

    class UndidReset(override val time: FrameTime) : CountStep

    class ForgotReset(override val time: FrameTime) : CountStep

    class Saved(override val time: FrameTime) : CountStep
}

/** The step for the data file of a video whose first frame is at [videoStart]. */
fun CountStep.toLine(videoStart: FrameTime): LogLine {
    val nanos = time.nanos - videoStart.nanos
    return when (this) {
        is CountStep.Seen -> LogLine.AnalysedFrame(
            timeNanos = nanos,
            width = width,
            height = height,
            boxes = detections.map(::FoundBox),
            tracks = counted.tracks.map { LoggedTrack(it, it.id in counted.countedTracks) },
            travelDegrees = counted.travelDegrees,
            isLocked = counted.isLocked,
            tally = counted.tally,
            events = counted.events.map { it.toRecord(videoStart) },
        )
        is CountStep.Corrected -> LogLine.Correct(nanos, by)
        is CountStep.Reset -> LogLine.Reset(nanos, canUndo)
        is CountStep.UndidReset -> LogLine.UndoReset(nanos)
        is CountStep.ForgotReset -> LogLine.ForgetReset(nanos)
        is CountStep.Saved -> LogLine.Save(nanos)
    }
}

/**
 * The steps of the last minute, and the count before them. A minute is as far back as the counting engine looks when it
 * locks the line, and far longer than an animal takes to walk past.
 */
internal class CountHistory(start: SavedCount) {
    private class Entry(val step: CountStep, val after: SavedCount)

    private val entries = ArrayDeque<Entry>()

    var start = start
        private set

    val steps get() = entries.map { it.step }

    fun add(step: CountStep, after: SavedCount) {
        entries += Entry(step, after)
        while (step.time.nanos - entries.first().step.time.nanos > LENGTH_NANOS) start = entries.removeFirst().after
    }

    fun startAgain(from: SavedCount) {
        entries.clear()
        start = from
    }

    private companion object {
        const val LENGTH_NANOS = 60_000_000_000
    }
}
