package io.github.surpdeh.sheepcounter.app

import android.os.PowerManager
import io.github.surpdeh.sheepcounter.capture.VideoListener
import io.github.surpdeh.sheepcounter.capture.VideoSource
import io.github.surpdeh.sheepcounter.counting.Frame
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.recount
import io.github.surpdeh.sheepcounter.testing.BlankFrame
import io.github.surpdeh.sheepcounter.testing.SyntheticClips
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RecorderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val camera = object : VideoSource {
        var file: File? = null
        lateinit var listener: VideoListener
        var isStopping = false

        override fun startVideo(file: File, listener: VideoListener) {
            this.file = file
            this.listener = listener
            isStopping = false
        }

        override fun stopVideo() {
            isStopping = true
        }

        fun showFirstFrame(time: FrameTime = FrameTime(0)) {
            file!!.writeText("video")
            listener.onStarted(time)
        }
    }

    private val phone = object : PhoneLimits {
        override var freeBytes = 10_000_000_000
        override var thermalStatus = PowerManager.THERMAL_STATUS_SEVERE
    }
    private val scope = TestScope()
    private val count = LiveCount<Frame>()
    private val now = Instant.parse("2026-12-29T04:12:05Z")
    private val videos by lazy { folder.root.resolve("recordings") }
    private val recorder by lazy {
        Recorder(camera, count, { videos }, phone, { DetectorName("yolo26s", "GPU") }, "0.1.0", scope.backgroundScope) { now }
    }
    private val end get() = (recorder.state.value as RecordingState.Idle).notice?.end
    private val files get() = videos.list().orEmpty().sorted()

    @Test
    fun videoAndDataFileShareADatedName() {
        recorder.toggle()
        assertEquals(RecordingState.Running(null), recorder.state.value)
        camera.showFirstFrame()
        assertTrue((recorder.state.value as RecordingState.Running).since != null)
        val scene = SyntheticClips.all.single { it.name == "crossing" }.scene
        scene.forEach { count.update(BlankFrame(it.time), it.detections) }
        count.correct(1)
        recorder.toggle()
        assertEquals(RecordingState.Finishing, recorder.state.value)
        assertTrue(camera.isStopping)
        recorder.toggle()
        count.correct(1)
        camera.listener.onEnded(null)

        assertEquals(RecordingEnd.Saved, end)
        val name = files.first().removeSuffix(".jsonl")
        assertTrue(name, Regex("""sheep-2026-12-(28|29)-\d{4}05""").matches(name))
        assertEquals(listOf("$name.jsonl", "$name.mp4"), files)
        val lines = LogLine.decodeAll(videos.resolve("$name.jsonl").readText())
        assertEquals(LogLine.About("2026-12-29T04:12:05Z", "0.1.0", "yolo26s", "GPU"), lines[0])
        assertEquals(4, recount(lines).recountedTally.total)
        assertTrue(recount(lines).isSame)
        recorder.forgetNotice()
        assertNull(end)
    }

    @Test
    fun secondRecordingInTheSameSecondKeepsTheFirst() {
        repeat(2) {
            recorder.toggle()
            camera.showFirstFrame()
            recorder.toggle()
            camera.listener.onEnded(null)
        }
        assertEquals(4, files.size)
    }

    @Test
    fun dataFileIsReadableWhileRecording() {
        recorder.toggle()
        camera.showFirstFrame()
        count.update(BlankFrame(FrameTime(1)), emptyList())
        val data = videos.resolve(files.first { it.endsWith(".jsonl") })
        assertEquals(3, LogLine.decodeAll(data.readText()).size)
    }

    @Test
    fun fullPhoneEndsTheRecordingAndKeepsIt() = endsWith(RecordingEnd.SavedStorageFull) { phone.freeBytes = 100_000_000 }

    @Test
    fun hotPhoneEndsTheRecordingAndKeepsIt() =
        endsWith(RecordingEnd.SavedTooHot) { phone.thermalStatus = PowerManager.THERMAL_STATUS_CRITICAL }

    private fun endsWith(expected: RecordingEnd, change: () -> Unit) {
        recorder.toggle()
        camera.showFirstFrame()
        scope.runCurrent()
        assertTrue(recorder.state.value is RecordingState.Running)
        change()
        scope.advanceTimeBy(1_001)
        assertTrue(camera.isStopping)
        camera.listener.onEnded(null)
        assertEquals(expected, end)
        assertEquals(2, files.size)
    }

    @Test
    fun recordingThatBreaksKeepsWhatItHas() {
        recorder.toggle()
        camera.showFirstFrame()
        camera.listener.onEnded(IOException("Full"))
        assertEquals(RecordingEnd.SavedEarly, end)
        assertEquals(2, files.size)
    }

    @Test
    fun recordingWithNoPictureLeavesNoFiles() {
        recorder.toggle()
        camera.file!!.createNewFile()
        camera.listener.onEnded(IllegalStateException("The camera is away"))
        assertEquals(RecordingEnd.Failed, end)
        assertEquals(emptyList<String>(), files)
    }

    @Test
    fun recordingDoesNotStartOnAFullOrHotPhone() {
        phone.freeBytes = 400_000_000
        recorder.toggle()
        assertEquals(RecordingEnd.NoSpace, end)
        phone.freeBytes = 10_000_000_000
        phone.thermalStatus = PowerManager.THERMAL_STATUS_CRITICAL
        recorder.toggle()
        assertEquals(RecordingEnd.TooHot, end)
        assertNull(camera.file)
    }
}
