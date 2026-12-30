package io.github.surpdeh.sheepcounter.testing

import io.github.surpdeh.sheepcounter.counting.Direction
import io.github.surpdeh.sheepcounter.counting.FrameTime
import io.github.surpdeh.sheepcounter.counting.assign
import kotlin.math.abs

/** An animal that passed the line. [along] is where on the line, in frame heights. */
data class Passing(val time: FrameTime, val along: Double, val direction: Direction)

/** A passing that the app counted. [bodyLength] is the size of the animal's box, in frame heights. */
class CountedPassing(val passing: Passing, val bodyLength: Double)

/**
 * Why a count differs from the truth.
 *
 * It pairs the counted passings with the true ones that are near in time and place, at the least total distance. Nobody can
 * tell which of two animals side by side was counted, so a double count beside a missed animal can look like two right counts.
 */
data class CountMistakes(
    /** Animals that passed and were not counted. */
    val missed: Int,
    /** Counted again, right where an animal had passed the same way. */
    val doubleCounts: Int,
    /** Counted where no animal passed that way. */
    val falseCounts: Int,
    /** Counted as going the other way. Each one puts the tally out by two. */
    val wrongDirection: Int,
) {
    companion object {
        private const val MOST_SECONDS = 1.5
        private const val MOST_BODY_LENGTHS = 1.5

        fun of(truth: List<Passing>, counted: List<CountedPassing>): CountMistakes {
            val (rightlyCounted, missed) = pair(truth, counted) { a, b -> a == b }
            val spare = counted - rightlyCounted.toSet()
            val (wrongWay, neverCounted) = pair(missed, spare) { a, b -> a != b }
            val extra = spare - wrongWay.toSet()
            val double = extra.count { again -> truth.any { it.direction == again.passing.direction && distance(it, again) < 1 } }
            return CountMistakes(neverCounted.size, double, extra.size - double, wrongWay.size)
        }

        /** The counted passings that have a true one, and the true ones left over. */
        private fun pair(
            truth: List<Passing>,
            counted: List<CountedPassing>,
            fits: (Direction, Direction) -> Boolean,
        ): Pair<List<CountedPassing>, List<Passing>> {
            val partners = assign(truth.size, counted.size, unmatched = 1.0) { row, column ->
                if (fits(truth[row].direction, counted[column].passing.direction)) distance(truth[row], counted[column]) else 1.0
            }
            return partners.filter { it != -1 }.map(counted::get) to truth.filterIndexed { row, _ -> partners[row] == -1 }
        }

        /** 1 or more is too far apart to be the same animal. */
        private fun distance(truth: Passing, counted: CountedPassing): Double = maxOf(
            abs(truth.time.nanos - counted.passing.time.nanos) / 1e9 / MOST_SECONDS,
            abs(truth.along - counted.passing.along) / counted.bodyLength / MOST_BODY_LENGTHS,
        )
    }
}
