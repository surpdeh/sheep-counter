package io.github.surpdeh.sheepcounter.counting

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.math.abs

/** A [CountEvent] as JSON. */
@Serializable
sealed interface EventRecord {
    val timeNanos: Long
}

@Serializable
@SerialName("crossing")
data class CrossingEvent(override val timeNanos: Long, val track: Int, val direction: String) : EventRecord

@Serializable
@SerialName("line-locked")
data class LineLockedEvent(override val timeNanos: Long, val travelDegrees: Float) : EventRecord

@Serializable
@SerialName("unresolved")
data class UnresolvedEvent(override val timeNanos: Long, val track: Int, val lastSeenNanos: Long) : EventRecord

/** Its times count from [zero]. */
fun CountEvent.toRecord(zero: FrameTime = FrameTime(0)): EventRecord = when (this) {
    is Crossing -> CrossingEvent(time.nanos - zero.nanos, trackId, direction.name.lowercase())
    is LineLocked -> LineLockedEvent(time.nanos - zero.nanos, travelDegrees)
    is Unresolved -> UnresolvedEvent(time.nanos - zero.nanos, trackId, lastSeen.nanos - zero.nanos)
}

/**
 * One line of the data file beside a recorded video. `docs/recording.md` describes the file.
 *
 * Every line is JSON of its own, so a file that broke off can still be read. Times are on the video's timeline. They are
 * negative for what happened just before the video, which [recount] needs to know which animals were in view.
 */
@Serializable
sealed interface LogLine {
    /** What made the recording. The first line. */
    @Serializable
    @SerialName("recording")
    data class About(
        /** When the video starts, in UTC, such as `2026-12-29T01:19:24Z`. */
        val startedAt: String,
        val appVersion: String,
        val model: String,
        val processor: String,
        val counting: CountingConfig = CountingConfig(),
        val tracker: TrackerConfig = TrackerConfig(),
        val format: Int = 1,
    ) : LogLine

    /** The count before the first frame in the file. [travelDegrees] is null while the line was not locked. */
    @Serializable
    @SerialName("start")
    data class Start(val tally: Int, val travelDegrees: Float?, val correction: Int) : LogLine

    /** One analysed frame, and the count after it. */
    @Serializable
    @SerialName("frame")
    data class AnalysedFrame(
        val timeNanos: Long,
        val width: Int,
        val height: Int,
        /** All that the detector found, also what is too doubtful to count. */
        val boxes: List<FoundBox>,
        val tracks: List<LoggedTrack>,
        val travelDegrees: Float?,
        val isLocked: Boolean,
        val tally: Int,
        val events: List<EventRecord>,
    ) : LogLine

    /** The times of taps are those of the last frame before them. */
    @Serializable
    @SerialName("correct")
    data class Correct(val timeNanos: Long, val step: Int) : LogLine

    @Serializable
    @SerialName("reset")
    data class Reset(val timeNanos: Long, val canUndo: Boolean) : LogLine

    @Serializable
    @SerialName("undo-reset")
    data class UndoReset(val timeNanos: Long) : LogLine

    /** The time to undo the reset was over. */
    @Serializable
    @SerialName("forget-reset")
    data class ForgetReset(val timeNanos: Long) : LogLine

    /** The tally was saved, and the count started again from zero. */
    @Serializable
    @SerialName("save")
    data class Save(val timeNanos: Long) : LogLine

    companion object {
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        fun encode(line: LogLine): String = json.encodeToString(serializer(), line)

        /** Throws a [SerializationException] when [text] is not a line of a data file. */
        fun decode(text: String): LogLine = json.decodeFromString(serializer(), text)

        /** Leaves out a last line that broke off. */
        fun decodeAll(text: String): List<LogLine> =
            text.substringBeforeLast('\n', missingDelimiterValue = "").lines().filter { it.isNotEmpty() }.map(::decode)
    }
}

/** [box] holds the left, top, right and bottom edge, as fractions of the frame. */
@Serializable
data class FoundBox(val box: List<Float>, val label: String, val confidence: Float) {
    constructor(detection: Detection) : this(detection.box.edges(), detection.label, detection.confidence)

    fun toDetection() = Detection(BoundingBox(box[0], box[1], box[2], box[3]), label, confidence)
}

/** [box] is where the animal was found, or, while it is hidden, where it should be. */
@Serializable
data class LoggedTrack(val id: Int, val label: String, val box: List<Float>, val isHidden: Boolean, val isCounted: Boolean) {
    constructor(track: Track, isCounted: Boolean) : this(track.id, track.label, (track.seenBox ?: track.box).edges(), track.isHidden, isCounted)
}

private fun BoundingBox.edges() = listOf(left, top, right, bottom)

/**
 * What was counted and corrected during a video, from the [lines] of its data file. The tally on the screen can differ,
 * because it started before the video, and Save and Reset set it to zero.
 *
 * It holds one line at a time, because a file can be tens of megabytes. It leaves out a last line that broke off, and
 * throws a [SerializationException] for any other line that it cannot read.
 */
fun countedInVideo(lines: Iterator<String>): Tally {
    var counted = 0
    var correction = 0
    while (lines.hasNext()) {
        val text = lines.next()
        val line = try {
            LogLine.decode(text)
        } catch (e: SerializationException) {
            if (lines.hasNext()) throw e else break
        }
        if (line is LogLine.AnalysedFrame && line.timeNanos >= 0) {
            counted += line.events.filterIsInstance<CrossingEvent>().sumOf { Direction.valueOf(it.direction.uppercase()).step }
        }
        if (line is LogLine.Correct && line.timeNanos >= 0) correction += line.step
    }
    return Tally(counted, correction)
}

/** What the events of a video say: those that the app recorded, and those that counting the same boxes again gives. */
data class Recount(val recorded: List<EventRecord>, val recounted: List<EventRecord>, val recordedTally: Tally, val recountedTally: Tally) {
    val isSame get() = recordedTally == recountedTally && recorded.size == recounted.size && recorded.zip(recounted).all { (a, b) -> a.agreesWith(b) }

    /** Tracks have other numbers in a recount, because it starts later than the app did. */
    private fun EventRecord.agreesWith(other: EventRecord) = timeNanos == other.timeNanos && when (this) {
        is CrossingEvent -> other is CrossingEvent && direction == other.direction
        is LineLockedEvent -> other is LineLockedEvent && abs(travelDegrees - other.travelDegrees) < .01f
        is UnresolvedEvent -> other is UnresolvedEvent && lastSeenNanos == other.lastSeenNanos
    }
}

/** Counts the recorded boxes again with this version's [CountingEngine], and repeats the taps. */
fun recount(lines: List<LogLine>): Recount {
    val start = lines.firstNotNullOf { it as? LogLine.Start }
    val engine = CountingEngine(saved = Progress(start.tally, start.travelDegrees))
    val recorded = mutableListOf<EventRecord>()
    val recounted = mutableListOf<EventRecord>()
    var recordedTally = start.tally
    var correction = start.correction
    var beforeReset = 0
    for (line in lines) {
        when (line) {
            is LogLine.About, is LogLine.Start -> Unit
            is LogLine.AnalysedFrame -> {
                val events = engine.update(RecordedFrame(line), line.boxes.map { it.toDetection() }).events
                recordedTally = line.tally
                if (line.timeNanos >= 0) {
                    recorded += line.events
                    recounted += events.map { it.toRecord() }
                }
            }
            is LogLine.Correct -> correction += line.step
            is LogLine.Reset -> {
                engine.reset(line.canUndo)
                if (line.canUndo) beforeReset = correction
                correction = 0
                recordedTally = 0
            }
            is LogLine.UndoReset -> {
                engine.undoReset()
                correction += beforeReset
                recordedTally = engine.current.tally
            }
            is LogLine.ForgetReset -> engine.forgetReset()
            is LogLine.Save -> {
                engine.reset(canUndo = false)
                engine.forgetReset()
                correction = 0
                recordedTally = 0
            }
        }
    }
    return Recount(recorded, recounted, Tally(recordedTally, correction), Tally(engine.current.tally, correction))
}

private class RecordedFrame(line: LogLine.AnalysedFrame) : Frame {
    override val time = FrameTime(line.timeNanos)
    override val width = line.width
    override val height = line.height
}
