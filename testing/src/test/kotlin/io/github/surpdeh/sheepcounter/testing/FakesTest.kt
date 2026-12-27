package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.counting.FrameTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FakesTest {
    private val frames = (1L..3L).map { BlankFrame(FrameTime(it)) }
    private val sheep = Detection(BoundingBox(0.1f, 0.2f, 0.3f, 0.4f), "sheep", 0.9f)

    @Test
    fun scriptedDetectionsArriveAtTheirFrameTimes() {
        val detector = ScriptedDetector(mapOf(FrameTime(2) to listOf(sheep)))
        val seen = mutableListOf<List<Detection>>()

        ListFrameSource(frames).start { seen += detector.detect(it) }

        assertEquals(listOf(emptyList(), listOf(sheep), emptyList<Detection>()), seen)
    }

    @Test
    fun stopEndsDelivery() {
        val source = ListFrameSource(frames)
        val seen = mutableListOf<FrameTime>()

        source.start {
            seen += it.time
            source.stop()
        }

        assertEquals(listOf(FrameTime(1)), seen)
    }

    @Test
    fun framesOutOfOrderAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ListFrameSource(frames.reversed()) }
    }
}
