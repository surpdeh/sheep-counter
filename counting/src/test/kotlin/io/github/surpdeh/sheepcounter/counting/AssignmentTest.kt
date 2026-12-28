package io.github.surpdeh.sheepcounter.counting

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class AssignmentTest {
    private fun assign(costs: List<List<Double>>, unmatched: Double) =
        assign(costs.size, costs.firstOrNull()?.size ?: 0, unmatched) { row, column -> costs[row][column] }

    @Test
    fun `the cheapest pair gives way when that lowers the total`() {
        val costs = listOf(listOf(1.0, 2.0), listOf(2.0, 9.0))
        assertArrayEquals(intArrayOf(1, 0), assign(costs, unmatched = 10.0))
    }

    @Test
    fun `a pair that costs too much stays apart`() {
        val costs = listOf(listOf(1.0, 5.0), listOf(Double.POSITIVE_INFINITY, 5.0))
        assertArrayEquals(intArrayOf(0, -1), assign(costs, unmatched = 5.0))
    }

    @Test
    fun `either side can have more, or none`() {
        assertArrayEquals(intArrayOf(-1, 0, -1), assign(listOf(listOf(3.0), listOf(1.0), listOf(2.0)), unmatched = 5.0))
        assertArrayEquals(intArrayOf(2), assign(listOf(listOf(3.0, 2.0, 1.0)), unmatched = 5.0))
        assertArrayEquals(intArrayOf(-1, -1), assign(listOf(emptyList(), emptyList()), unmatched = 5.0))
        assertArrayEquals(intArrayOf(), assign(emptyList(), unmatched = 5.0))
    }

    @Test
    fun `the total is the lowest that any pairing gives`() {
        val random = Random(1)
        repeat(300) {
            val columns = random.nextInt(1, 6)
            val costs = List(random.nextInt(1, 6)) { List(columns) { random.nextDouble(-5.0, 10.0) } }
            val columnOf = assign(costs, unmatched = 4.0)
            val total = columnOf.withIndex().sumOf { (row, column) -> if (column < 0) 0.0 else costs[row][column] - 4.0 }
            val matched = columnOf.filter { it >= 0 }
            assertEquals("$costs", matched.distinct(), matched)
            assertEquals("$costs", lowestTotal(costs, unmatched = 4.0), total, 1e-9)
        }
    }

    /** Tries every pairing. A pair counts as what it saves over no match. */
    private fun lowestTotal(costs: List<List<Double>>, unmatched: Double, taken: Set<Int> = emptySet()): Double {
        if (costs.isEmpty()) return 0.0
        val rest = costs.drop(1)
        val apart = lowestTotal(rest, unmatched, taken)
        val paired = costs[0].indices.filter { it !in taken }.map { column ->
            costs[0][column] - unmatched + lowestTotal(rest, unmatched, taken + column)
        }
        return minOf(apart, paired.minOrNull() ?: apart)
    }
}
