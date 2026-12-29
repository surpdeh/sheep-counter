package io.github.surpdeh.sheepcounter.capture

import io.github.surpdeh.sheepcounter.counting.FrameTime
import java.io.File
import kotlin.math.abs

/** Both run on the main thread. */
interface VideoListener {
    /** [firstFrame] is when the video starts, on the timeline of the camera's frames. */
    fun onStarted(firstFrame: FrameTime)

    /** Runs once for each video, also for one that never started. [error] is what ended it early, if anything. */
    fun onEnded(error: Exception?)
}

/** A camera that can record. Use it on the main thread only. */
interface VideoSource {
    /** Records until [stopVideo], or until the camera stops. One video at a time. */
    fun startVideo(file: File, listener: VideoListener)

    /** The file is complete at [VideoListener.onEnded]. */
    fun stopVideo()
}

/**
 * Moves the timestamp of a video frame to the timeline of the analysed frames.
 *
 * Android stamps both when the sensor saw them. But one clock counts the time that the phone slept, [asleepNanos] in all,
 * and the other does not. Which of the two each kind of frame has differs between phones. [latest] is a frame that was
 * analysed at about the same time, so the clock that brings the two closest is the right one.
 */
internal fun onFrameTimeline(videoNanos: Long, latest: FrameTime, asleepNanos: Long): FrameTime =
    FrameTime(listOf(videoNanos, videoNanos + asleepNanos, videoNanos - asleepNanos).minBy { abs(it - latest.nanos) })
