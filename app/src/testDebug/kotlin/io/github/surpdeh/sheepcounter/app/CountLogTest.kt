package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.CrossingEvent
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.Recount
import io.github.surpdeh.sheepcounter.counting.recount
import io.github.surpdeh.sheepcounter.testing.BlankFrame
import io.github.surpdeh.sheepcounter.testing.SceneFrame
import io.github.surpdeh.sheepcounter.testing.SyntheticMobs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CountLogTest {
    private val count = LiveCount<Frame>()
    private val file = StringBuilder()

    private fun show(frames: List<SceneFrame>) = frames.forEach { count.update(BlankFrame(it.time), it.detections) }

    private fun startLog(videoStart: FrameTime) = count.startLog { start ->
        write(LogLine.Start(start.progress.tally, start.progress.travelDegrees, start.correction))
        return@startLog { step -> write(step.toLine(videoStart)) }
    }

    private fun write(line: LogLine) {
        file.append(LogLine.encode(line)).append('\n')
    }

    private fun recountFile(): Recount = recount(LogLine.decodeAll(file.toString()))

    private fun List<SceneFrame>.after(seconds: Int) = indexOfFirst { it.time.nanos >= seconds * 1_000_000_000L }

    /** Animals are in view when the recording starts, and some of them are hidden or half over the line. */
    @Test
    fun recountGivesTheSameCrossingsWhereverTheRecordingStarts() {
        for (mob in listOf(SyntheticMobs.gate(1), SyntheticMobs.twoWay(2))) {
            for (seconds in listOf(0, 1, 7, 20)) {
                val live = LiveCount<Frame>()
                val lines = mutableListOf<LogLine>()
                val split = mob.after(seconds)
                mob.take(split).forEach { live.update(BlankFrame(it.time), it.detections) }
                val zero = mob[split].time
                live.startLog { start ->
                    lines += LogLine.Start(start.progress.tally, start.progress.travelDegrees, start.correction)
                    return@startLog { step -> lines += step.toLine(zero) }
                }
                mob.drop(split).forEach { live.update(BlankFrame(it.time), it.detections) }
                val result = recount(lines)
                assertTrue("from $seconds s: $result", result.isSame)
                assertEquals(live.state.value.tally, result.recountedTally)
                if (seconds == 7) {
                    val withoutHistory = lines.filterNot { it is LogLine.AnalysedFrame && it.timeNanos < 0 }
                    assertFalse("The history makes no difference", recount(withoutHistory).isSame)
                }
                assertTrue(result.recorded.count { it is CrossingEvent } > 10)
            }
        }
    }

    @Test
    fun recountRepeatsTheTaps() {
        val mob = SyntheticMobs.gate(3)
        val parts = mob.chunked(mob.size / 6)
        count.correct(5)
        show(parts[0])
        count.correct(1)
        startLog(parts[1].first().time)
        show(parts[1])
        count.correct(-1)
        count.reset()
        show(parts[2])
        count.correct(1)
        count.undoReset()
        show(parts[3])
        assertTrue(recountFile().isSame)
        assertEquals(count.state.value.tally, recountFile().recountedTally)
        count.save {}
        show(parts[4])
        count.reset()
        count.forgetReset()
        show(parts[5])
        assertTrue(recountFile().isSame)
        assertEquals(count.state.value.tally, recountFile().recountedTally)
    }

    @Test
    fun logReachesAMinuteBackAndNoFurther() {
        val mob = SyntheticMobs.gate(1)
        val length = mob.last().time.nanos + 1_000_000_000
        val rounds = 1 + (90_000_000_000 / length).toInt()
        val long = (0..rounds).flatMap { round -> mob.map { it.copy(time = FrameTime(it.time.nanos + round * length)) } }
        show(long.dropLast(100))
        val zero = long[long.size - 100].time
        startLog(zero)
        show(long.takeLast(100))
        val first = LogLine.decodeAll(file.toString()).firstNotNullOf { it as? LogLine.AnalysedFrame }.timeNanos
        assertTrue("$first", first in -60_100_000_000..-59_000_000_000)
        assertTrue(recountFile().isSame)
        assertEquals(count.state.value.tally, recountFile().recountedTally)
    }

    @Test
    fun changedBoxesDoNotRecountTheSame() {
        val mob = SyntheticMobs.gate(1)
        startLog(mob.first().time)
        show(mob)
        val lines = LogLine.decodeAll(file.toString())
        val half = lines.map { if (it is LogLine.AnalysedFrame && it.timeNanos > 10_000_000_000) it.copy(boxes = emptyList()) else it }
        assertFalse(recount(half).isSame)
    }

    @Test
    fun nothingIsWrittenAfterTheLogStops() {
        val mob = SyntheticMobs.gate(1)
        startLog(mob.first().time)
        show(mob.take(10))
        count.stopLog()
        val before = file.length
        show(mob.drop(10).take(10))
        count.correct(1)
        assertEquals(before, file.length)
    }

    @Test
    fun fileThatBrokeOffIsReadUpToTheLastWholeLine() {
        val mob = SyntheticMobs.gate(1)
        startLog(mob.first().time)
        show(mob.take(30))
        val whole = LogLine.decodeAll(file.toString())
        assertEquals(31, whole.size)
        assertEquals(whole.dropLast(1), LogLine.decodeAll(file.dropLast(20).toString()))
    }
}
