package io.github.surpdeh.sheepcounter.app

import io.github.surpdeh.sheepcounter.counting.CrossingEvent
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.Tally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
class RecordingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val recordings = Recordings({ folder.root }) { if (it.name == "broken.mp4") throw IOException() else 72.seconds }

    private fun record(name: String, startedAt: String, rest: String = "") {
        folder.root.resolve("$name.mp4").writeText("video")
        folder.root.resolve("$name.jsonl").writeText(LogLine.encode(LogLine.About(startedAt, "0.0.9", "yolo26s", "GPU")) + "\n" + rest)
    }

    @Test
    fun newestIsFirstAndUnreadableFilesAreLeftOut() {
        record("b", "2026-12-28T04:12:05Z")
        record("a", "2026-12-29T04:12:05Z")
        record("no-date", "yesterday")
        for ((name, data) in mapOf("empty" to "", "text" to "hello\n", "newer" to "{\"type\":\"unknown\"}\n")) {
            folder.root.resolve("$name.mp4").writeText("video")
            folder.root.resolve("$name.jsonl").writeText(data)
        }
        folder.root.resolve("alone.mp4").writeText("video")
        record("no-video", "2026-12-29T05:12:05Z")
        folder.root.resolve("no-video.mp4").writeText("")
        assertEquals(listOf("a", "b"), recordings.all().map { it.name })
        assertEquals("0.0.9" to "yolo26s", recordings.all().first().let { it.appVersion to it.model })
        assertEquals(emptyList<SavedRecording>(), Recordings({ null }).all())
    }

    @Test
    fun contentIsWhatHappenedInTheVideo() {
        val frame = LogLine.AnalysedFrame(1, 4, 3, emptyList(), emptyList(), 0f, true, 101, listOf(CrossingEvent(1, 1, "forward")))
        val lines = listOf(LogLine.Start(100, 0f, 5), frame, LogLine.Correct(1, -1)).joinToString("") { LogLine.encode(it) + "\n" }
        record("a", "2026-12-29T04:12:05Z", lines + "{\"type\":\"fra")
        record("damaged", "2026-12-28T04:12:05Z", "x\n$lines")
        record("broken", "2026-12-27T04:12:05Z", lines)
        assertEquals(listOf(RecordingContent(72.seconds, Tally(1, -1)), null, null), recordings.all().map(recordings::read))
        assertNull(sentMinutes(recordings.all().first(), RecordingContent(72.seconds, Tally())))
    }
}
