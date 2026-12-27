package io.github.surpdeh.sheepcounter.counting

/** The automatic count, with the −1 and +1 corrections kept apart from it. */
data class Tally(val counted: Int = 0, val correction: Int = 0) {
    val total: Int get() = counted + correction
}
