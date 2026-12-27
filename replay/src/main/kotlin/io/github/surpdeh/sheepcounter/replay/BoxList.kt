package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import kotlinx.serialization.Serializable

/** The JSON form of a clip: the boxes in each frame and, when known, the true tally. */
@Serializable
data class BoxList(
    val clip: String,
    val expectedTally: Int? = null,
    val trueCrossings: List<CrossingRecord> = emptyList(),
    val frames: List<BoxFrame>,
)

@Serializable
data class BoxFrame(val timeNanos: Long, val boxes: List<Box>)

@Serializable
data class Box(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val label: String,
    val confidence: Float,
) {
    constructor(detection: Detection) : this(
        detection.box.left,
        detection.box.top,
        detection.box.right,
        detection.box.bottom,
        detection.label,
        detection.confidence,
    )

    fun toDetection() = Detection(BoundingBox(left, top, right, bottom), label, confidence)
}

fun SyntheticClip.toBoxList() = BoxList(
    clip = name,
    expectedTally = expectedTally,
    trueCrossings = trueCrossings().map(::CrossingRecord),
    frames = frameTimes.map { time -> BoxFrame(time.nanos, detectionsAt(time).map(::Box)) },
)
