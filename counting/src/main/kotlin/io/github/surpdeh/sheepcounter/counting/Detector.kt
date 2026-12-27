package io.github.surpdeh.sheepcounter.counting

/** Finds objects in a single frame. */
fun interface Detector<in F : Frame> {
    fun detect(frame: F): List<Detection>
}

data class Detection(
    val box: BoundingBox,
    val label: String,
    val confidence: Float,
)

/** Edges as fractions of the frame's width and height, with the origin at the top left. */
data class BoundingBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(left <= right && top <= bottom) { "Box edges are reversed: $this" }
    }
}
