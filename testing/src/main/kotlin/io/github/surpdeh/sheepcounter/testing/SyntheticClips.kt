package io.github.surpdeh.sheepcounter.testing

/** The standard clips. Each expected tally is written by hand, not worked out from the scene. */
object SyntheticClips {
    private const val WIDTH = 0.1
    private const val HEIGHT = 0.2

    private fun box(vararg path: Waypoint, width: Double = WIDTH, height: Double = HEIGHT) =
        MovingBox(width, height, path.toList())

    private fun walkRight(startSeconds: Double, y: Double) =
        box(Waypoint(startSeconds, -0.1, y), Waypoint(startSeconds + 3, 1.1, y))

    private fun walkLeft(startSeconds: Double, y: Double) =
        box(Waypoint(startSeconds, 1.1, y), Waypoint(startSeconds + 3, -0.1, y))

    private val singleFile = listOf(walkRight(0.0, 0.5), walkRight(0.8, 0.5), walkRight(1.6, 0.5))

    val crossing = SyntheticClip("crossing", expectedTally = 3, seconds = 5.0, boxes = singleFile)

    val twoWay = SyntheticClip(
        "two-way",
        expectedTally = 1,
        seconds = 4.0,
        boxes = listOf(walkRight(0.0, 0.25), walkRight(0.6, 0.25), walkLeft(0.2, 0.75)),
    )

    val reversing = SyntheticClip(
        "reversing",
        expectedTally = 1,
        seconds = 6.0,
        boxes = listOf(
            box(Waypoint(0.0, -0.1, 0.2), Waypoint(2.5, 0.8, 0.2), Waypoint(5.5, -0.1, 0.2)),
            box(Waypoint(0.5, -0.1, 0.5), Waypoint(2.0, 0.4, 0.5), Waypoint(3.5, -0.1, 0.5)),
            walkRight(2.5, 0.8),
        ),
    )

    val overlapping = SyntheticClip(
        "overlapping",
        expectedTally = 2,
        seconds = 4.0,
        boxes = listOf(
            box(Waypoint(0.0, -0.1, 0.45), Waypoint(3.5, 1.1, 0.45), width = 0.18, height = 0.36),
            box(Waypoint(0.3, -0.1, 0.62), Waypoint(3.3, 1.1, 0.62)),
        ),
    )

    val hiddenWhileCrossing = SyntheticClip(
        "hidden-while-crossing",
        expectedTally = 2,
        seconds = 5.0,
        boxes = listOf(walkRight(0.0, 0.5), walkRight(1.5, 0.5)),
        post = Post(left = 0.42f, right = 0.58f),
    )

    val standingOnLine = SyntheticClip(
        "standing-on-line",
        expectedTally = 1,
        seconds = 6.0,
        boxes = listOf(
            box(
                Waypoint(0.0, 0.1, 0.7),
                Waypoint(1.5, 0.5, 0.7),
                Waypoint(2.0, 0.51, 0.7),
                Waypoint(2.5, 0.49, 0.7),
                Waypoint(3.0, 0.51, 0.7),
                Waypoint(3.5, 0.49, 0.7),
                Waypoint(4.0, 0.51, 0.7),
            ),
            walkRight(2.0, 0.3),
        ),
    )

    val diagonal = SyntheticClip(
        "diagonal",
        expectedTally = 2,
        seconds = 5.0,
        boxes = listOf(
            box(Waypoint(0.0, 0.1, -0.15), Waypoint(3.5, 0.9, 1.15)),
            box(Waypoint(1.0, 0.1, -0.15), Waypoint(4.5, 0.9, 1.15)),
        ),
        forwardX = 1.0,
        forwardY = 1.0,
    )

    /** The `crossing` scene with uneven gaps between frames, as a busy phone records it. */
    val droppedFrames = SyntheticClip(
        "dropped-frames",
        expectedTally = 3,
        seconds = 5.0,
        boxes = singleFile,
        droppedFrames = setOf(7, 8, 9, 23, 40, 41, 66, 90, 91, 92, 93, 110),
    )

    /** A small animal walks in front of a large one as their paths cross. */
    val crossingPaths = SyntheticClip(
        "crossing-paths",
        expectedTally = 2,
        seconds = 4.0,
        boxes = listOf(
            box(Waypoint(0.0, -0.1, 0.35), Waypoint(3.5, 1.1, 0.65), width = 0.18, height = 0.36),
            box(Waypoint(0.0, -0.1, 0.65), Waypoint(3.5, 1.1, 0.35), width = 0.12, height = 0.24),
        ),
    )

    /** Each animal is wholly hidden for a second. Two go one way, one behind the other, and one comes back. */
    val hiddenForASecond = SyntheticClip(
        "hidden-for-a-second",
        expectedTally = 1,
        seconds = 8.0,
        boxes = listOf(
            box(Waypoint(0.0, -0.1, 0.3), Waypoint(6.0, 1.1, 0.3)),
            box(Waypoint(1.25, -0.1, 0.3), Waypoint(7.25, 1.1, 0.3)),
            box(Waypoint(0.5, 1.1, 0.7), Waypoint(6.5, -0.1, 0.7)),
        ),
        post = Post(left = 0.35f, right = 0.65f),
    )

    val all = listOf(
        crossing,
        twoWay,
        reversing,
        overlapping,
        hiddenWhileCrossing,
        standingOnLine,
        diagonal,
        droppedFrames,
        crossingPaths,
        hiddenForASecond,
    )
}
