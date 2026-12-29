package io.github.surpdeh.sheepcounter.capture

import io.github.surpdeh.sheepcounter.counting.FrameTime
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoSourceTest {
    private val asleep = 7_200_000_000_000
    private val latest = FrameTime(20_000_000_000_000)
    private val video = 19_999_950_000_000

    @Test
    fun videoTimeIsMovedToTheClockOfTheFrames() {
        assertEquals(FrameTime(video), onFrameTimeline(video, latest, asleep))
        assertEquals(FrameTime(video), onFrameTimeline(video - asleep, latest, asleep))
        assertEquals(FrameTime(video), onFrameTimeline(video + asleep, latest, asleep))
    }
}
