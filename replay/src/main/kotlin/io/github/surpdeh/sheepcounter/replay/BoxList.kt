package io.github.surpdeh.sheepcounter.replay

import io.github.surpdeh.sheepcounter.counting.BoundingBox
import io.github.surpdeh.sheepcounter.counting.Detection
import io.github.surpdeh.sheepcounter.testing.SyntheticClip
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** The JSON form of a clip: the boxes in each frame and, when known, the true tally. */
@Serializable
data class BoxList(
    val clip: String,
    /** The size of the picture. The boxes are in fractions of it. */
    val width: Int,
    val height: Int,
    val expectedTally: Int? = null,
    val trueCrossings: List<CrossingRecord> = emptyList(),
    val frames: List<BoxFrame>,
)

@Serializable
data class BoxFrame(val timeNanos: Long, val boxes: List<Box>)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Box(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val label: String,
    val confidence: Float,
    /** The number of the true animal, when it is known. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val animal: Int? = null,
) {
    constructor(detection: Detection, animal: Int? = null) : this(
        detection.box.left,
        detection.box.top,
        detection.box.right,
        detection.box.bottom,
        detection.label,
        detection.confidence,
        animal,
    )

    fun toDetection() = Detection(BoundingBox(left, top, right, bottom), label, confidence)
}

fun SyntheticClip.toBoxList() = BoxList(
    clip = name,
    width = SyntheticClip.WIDTH,
    height = SyntheticClip.HEIGHT,
    expectedTally = expectedTally,
    trueCrossings = trueCrossings().map(::CrossingRecord),
    frames = scene.map { frame -> BoxFrame(frame.time.nanos, frame.detections.zip(frame.animals.keys, ::Box)) },
)
