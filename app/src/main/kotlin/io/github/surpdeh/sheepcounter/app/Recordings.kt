package io.github.surpdeh.sheepcounter.app

import android.media.MediaMetadataRetriever
import android.util.Log
import io.github.surpdeh.sheepcounter.counting.LogLine
import io.github.surpdeh.sheepcounter.counting.Tally
import io.github.surpdeh.sheepcounter.counting.countedInVideo
import java.io.File
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** A video that [Recorder] made, and what its data file says about the start. */
data class SavedRecording(val video: File, val startedAt: Instant, val appVersion: String, val model: String) {
    val name: String get() = video.nameWithoutExtension
}

/** [tally] is what was counted and corrected during the video, whatever the screen showed before it. */
data class RecordingContent(val length: Duration, val tally: Tally)

/** Reads the files that [Recorder] made. Keep it off the main thread. */
class Recordings(
    /** Null while the phone's storage is away. */
    private val folder: () -> File?,
    private val lengthOf: (video: File) -> Duration = ::videoLength,
) {
    /** Newest first, without those that cannot be read. It takes in one that is still being recorded. */
    fun all(): List<SavedRecording> = folder()?.listFiles { file -> file.extension == "mp4" && file.length() > 0 }.orEmpty()
        .mapNotNull(::readStart)
        .sortedWith(compareByDescending(SavedRecording::startedAt).thenByDescending(SavedRecording::name))

    private fun readStart(video: File): SavedRecording? = orNull(video) {
        val about = LogLine.decode(dataOf(video).useLines { it.first() }) as? LogLine.About ?: return null
        SavedRecording(video, Instant.parse(about.startedAt), about.appVersion, about.model)
    }

    /** Reads the whole data file. Returns null when that or the video cannot be read. */
    fun read(recording: SavedRecording): RecordingContent? = orNull(recording.video) {
        RecordingContent(lengthOf(recording.video), dataOf(recording.video).useLines { countedInVideo(it.iterator()) })
    }

    private fun dataOf(video: File) = video.resolveSibling("${video.nameWithoutExtension}.jsonl")

    private inline fun <T> orNull(video: File, read: () -> T): T? {
        val problem = try {
            return read()
        } catch (e: IOException) {
            e
        } catch (e: IllegalArgumentException) {
            // Not JSON, or not a line that this version knows.
            e
        } catch (e: NoSuchElementException) {
            e
        } catch (e: DateTimeException) {
            e
        }
        Log.w("Recordings", "Leaves out ${video.name}", problem)
        return null
    }
}

private fun videoLength(video: File): Duration = MediaMetadataRetriever().use {
    try {
        it.setDataSource(video.path)
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()?.milliseconds
    } catch (e: RuntimeException) {
        throw IOException("Cannot read $video", e)
    } ?: throw IOException("$video has no length")
}
