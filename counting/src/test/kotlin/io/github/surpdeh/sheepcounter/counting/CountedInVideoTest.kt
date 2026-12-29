package io.github.surpdeh.sheepcounter.counting

import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CountedInVideoTest {
    private val start = listOf(LogLine.About("2026-12-29T04:12:05Z", "0.1.0", "yolo26s", "GPU"), LogLine.Start(40, 0f, 3))

    private fun frame(timeNanos: Long, vararg directions: String) = LogLine.AnalysedFrame(
        timeNanos, 1440, 1080, emptyList(), emptyList(), 0f, true, 40, directions.map { CrossingEvent(timeNanos, 1, it) },
    )

    private fun count(vararg lines: LogLine, end: String = "") =
        countedInVideo(((start + lines).map(LogLine::encode) + listOf(end).filter { it.isNotEmpty() }).iterator())

    @Test
    fun animalsThatWentBackAreTakenOff() =
        assertEquals(Tally(1), count(frame(0, "forward", "forward"), frame(1, "backward")))

    @Test
    fun whatHappenedBeforeTheVideoIsLeftOut() =
        assertEquals(Tally(1, 1), count(frame(-5, "forward"), LogLine.Correct(-5, 1), frame(5, "forward"), LogLine.Correct(5, 1)))

    @Test
    fun saveAndResetDuringTheVideoLoseNothing() = assertEquals(
        Tally(3, -1),
        count(
            frame(1, "forward"), LogLine.Correct(1, -1), LogLine.Save(1),
            frame(2, "forward"), LogLine.Reset(2, canUndo = true), LogLine.UndoReset(2), LogLine.Reset(2, canUndo = true),
            frame(3, "forward"), LogLine.ForgetReset(3),
        ),
    )

    @Test
    fun lastLineThatBrokeOffIsIgnored() {
        val whole = LogLine.encode(frame(2, "forward"))
        assertEquals(Tally(1), count(frame(1, "forward"), end = whole.dropLast(20)))
        assertEquals(Tally(2), count(frame(1, "forward"), end = whole))
    }

    @Test
    fun otherLineThatCannotBeReadIsAnError() {
        val lines = listOf(LogLine.encode(frame(1, "forward")).dropLast(20), LogLine.encode(frame(2, "forward")))
        assertThrows(SerializationException::class.java) { countedInVideo(lines.iterator()) }
    }
}
