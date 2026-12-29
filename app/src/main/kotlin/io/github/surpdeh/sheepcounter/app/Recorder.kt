package io.github.surpdeh.sheepcounter.app

import android.content.Context
import android.os.PowerManager
import android.util.Log
import io.github.surpdeh.sheepcounter.capture.VideoListener
import io.github.surpdeh.sheepcounter.capture.VideoSource
import io.github.surpdeh.sheepcounter.counting.Clock
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.LogLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

sealed interface RecordingState {
    /** [notice] says how the last recording went, until it has been shown. */
    data class Idle(val notice: RecordingNotice? = null) : RecordingState

    /** [since] is null until the first frame of the video. */
    data class Running(val since: TimeMark?) : RecordingState

    /** The last frames are on their way into the file. */
    data object Finishing : RecordingState
}

/** Two of them are never equal, so each is shown for its own time. */
class RecordingNotice(val end: RecordingEnd)

enum class RecordingEnd(val message: Int) {
    Saved(R.string.recording_saved),
    SavedStorageFull(R.string.recording_saved_storage_full),
    SavedTooHot(R.string.recording_saved_too_hot),
    SavedEarly(R.string.recording_saved_early),
    NoSpace(R.string.recording_no_space),
    TooHot(R.string.recording_too_hot),
    Failed(R.string.recording_failed),
}

/** The phone, as far as recording depends on it. */
interface PhoneLimits {
    val freeBytes: Long

    /** One of the `THERMAL_STATUS` numbers of [PowerManager]. */
    val thermalStatus: Int
}

/** What the data file says about the detector. */
data class DetectorName(val model: String, val processor: String)

/** Null while the phone's storage is away. */
internal fun Context.recordingsFolder(): File? = getExternalFilesDir("recordings")

/**
 * Records a video with no boxes on it, and beside it a data file of the same name with the boxes, the count and the taps.
 * Use it on the main thread only.
 */
class Recorder(
    private val camera: VideoSource,
    private val count: LiveCount<*>,
    /** Null while the phone's storage is away. */
    private val folder: () -> File?,
    private val phone: PhoneLimits,
    private val detector: () -> DetectorName,
    private val appVersion: String,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock(Instant::now),
) {
    private val states = MutableStateFlow<RecordingState>(RecordingState.Idle())
    val state: StateFlow<RecordingState> = states.asStateFlow()

    private var recording: Recording? = null

    fun toggle() = when (state.value) {
        is RecordingState.Idle -> start()
        is RecordingState.Running -> stop()
        RecordingState.Finishing -> Unit
    }

    private fun start() {
        val folder = folder()?.takeIf { it.isDirectory || it.mkdirs() }
        val refusal = when {
            folder == null -> RecordingEnd.Failed
            phone.freeBytes < LEAST_FREE_TO_START -> RecordingEnd.NoSpace
            phone.thermalStatus >= TOO_HOT -> RecordingEnd.TooHot
            else -> null
        }
        if (refusal != null || folder == null) return show(refusal ?: RecordingEnd.Failed)
        val recording = Recording(newVideo(folder))
        this.recording = recording
        states.value = RecordingState.Running(since = null)
        camera.startVideo(recording.video, recording)
    }

    /** Does nothing when there is no recording. */
    fun stop() = stop(RecordingEnd.Saved)

    private fun stop(end: RecordingEnd) {
        val recording = recording ?: return
        if (state.value !is RecordingState.Running) return
        states.value = RecordingState.Finishing
        recording.finish(end)
        camera.stopVideo()
    }

    fun forgetNotice() {
        if (state.value is RecordingState.Idle) states.value = RecordingState.Idle()
    }

    private fun show(end: RecordingEnd) {
        states.value = RecordingState.Idle(RecordingNotice(end))
    }

    private fun newVideo(folder: File): File {
        val name = "sheep-" + NameFormat.format(clock.now().atZone(ZoneId.systemDefault()))
        return generateSequence(1) { it + 1 }
            .map { folder.resolve(if (it == 1) "$name.mp4" else "$name-$it.mp4") }
            .first { !it.exists() }
    }

    private inner class Recording(val video: File) : VideoListener {
        private val data = video.resolveSibling("${video.nameWithoutExtension}.jsonl")
        private var writer: Writer? = null
        private var watch: Job? = null
        private var end: RecordingEnd? = null

        override fun onStarted(firstFrame: FrameTime) {
            if (end != null) return
            val sinceStart = TimeSource.Monotonic.markNow()
            try {
                val writer = data.bufferedWriter().also { writer = it }
                val name = detector()
                writer.writeLine(LogLine.About(clock.now().toString(), appVersion, name.model, name.processor))
                count.startLog { start ->
                    writer.writeLine(LogLine.Start(start.progress.tally, start.progress.travelDegrees, start.correction))
                    return@startLog { step -> orStop { writer.writeLine(step.toLine(firstFrame)) } }
                }
            } catch (e: IOException) {
                Log.e(TAG, "Could not write the data file", e)
                return stop(RecordingEnd.SavedEarly)
            }
            states.value = RecordingState.Running(sinceStart)
            watch = scope.launch {
                while (true) {
                    if (phone.freeBytes < LEAST_FREE) stop(RecordingEnd.SavedStorageFull)
                    if (phone.thermalStatus >= TOO_HOT) stop(RecordingEnd.SavedTooHot)
                    delay(1.seconds)
                }
            }
        }

        /** Runs on the detector's thread too. A full phone must not stop the count. */
        private fun orStop(write: () -> Unit) {
            try {
                write()
            } catch (e: IOException) {
                Log.e(TAG, "Could not write the data file", e)
                count.stopLog()
                scope.launch { if (recording === this@Recording) stop(RecordingEnd.SavedEarly) }
            }
        }

        fun finish(end: RecordingEnd) {
            if (this.end == null) this.end = end
            watch?.cancel()
            count.stopLog()
            try {
                writer?.close()
            } catch (e: IOException) {
                Log.e(TAG, "Could not finish the data file", e)
            }
            writer = null
        }

        override fun onEnded(error: Exception?) {
            if (error != null) Log.e(TAG, "The video ended early", error)
            finish(if (error == null) RecordingEnd.Saved else RecordingEnd.SavedEarly)
            recording = null
            val hasVideo = video.length() > 0 && data.exists()
            if (!hasVideo) {
                video.delete()
                data.delete()
            }
            show(end.takeIf { hasVideo } ?: RecordingEnd.Failed)
        }
    }

    /** Each line goes to Android at once, so that it is safe when the app is closed or crashes. */
    private fun Writer.writeLine(line: LogLine) {
        write(LogLine.encode(line) + "\n")
        flush()
    }

    internal companion object {
        private const val TAG = "Recorder"

        /** Enough for about ten minutes. */
        const val LEAST_FREE_TO_START = 500_000_000L

        /** Leaves room for the end of the video, the saved tallies and the rest of the phone. */
        const val LEAST_FREE = 200_000_000L

        /** Counting alone brings the Galaxy S22 Ultra to the level below this one, and it keeps going there. */
        const val TOO_HOT = PowerManager.THERMAL_STATUS_CRITICAL

        private val NameFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")
    }
}
