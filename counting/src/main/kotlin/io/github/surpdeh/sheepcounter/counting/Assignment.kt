package io.github.surpdeh.sheepcounter.counting

/**
 * Pairs rows with columns at the lowest total cost, where a pair that costs [unmatched] or more stays apart.
 *
 * Returns the column of each row, or -1. This is the Hungarian method, with shortest augmenting paths.
 */
internal fun assign(rows: Int, columns: Int, unmatched: Double, cost: (row: Int, column: Int) -> Double): IntArray {
    if (rows > columns) {
        val rowOfColumn = assign(columns, rows, unmatched) { row, column -> cost(column, row) }
        return IntArray(rows) { row -> rowOfColumn.indexOf(row) }
    }
    val costs = Array(rows) { row -> DoubleArray(columns) { column -> minOf(cost(row, column), unmatched) } }

    // Rows and columns count from 1 here, and column 0 holds the row that needs a place.
    val rowPotential = DoubleArray(rows + 1)
    val columnPotential = DoubleArray(columns + 1)
    val rowAt = IntArray(columns + 1)
    val previous = IntArray(columns + 1)
    for (row in 1..rows) {
        rowAt[0] = row
        var column = 0
        val shortest = DoubleArray(columns + 1) { Double.POSITIVE_INFINITY }
        val isDone = BooleanArray(columns + 1)
        while (rowAt[column] != 0) {
            isDone[column] = true
            val from = rowAt[column]
            var step = Double.POSITIVE_INFINITY
            var next = 0
            for (other in 1..columns) {
                if (isDone[other]) continue
                val length = costs[from - 1][other - 1] - rowPotential[from] - columnPotential[other]
                if (length < shortest[other]) {
                    shortest[other] = length
                    previous[other] = column
                }
                if (shortest[other] < step) {
                    step = shortest[other]
                    next = other
                }
            }
            for (other in 0..columns) {
                if (isDone[other]) {
                    rowPotential[rowAt[other]] += step
                    columnPotential[other] -= step
                } else {
                    shortest[other] -= step
                }
            }
            column = next
        }
        while (column != 0) {
            rowAt[column] = rowAt[previous[column]]
            column = previous[column]
        }
    }

    val columnOf = IntArray(rows) { -1 }
    for (column in 1..columns) {
        val row = rowAt[column] - 1
        if (row >= 0 && costs[row][column - 1] < unmatched) columnOf[row] = column - 1
    }
    return columnOf
}
