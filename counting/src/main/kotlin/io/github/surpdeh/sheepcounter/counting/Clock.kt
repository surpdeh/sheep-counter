package io.github.surpdeh.sheepcounter.counting

import java.time.Instant

/** The wall clock, for dating saved records only. Motion maths uses [FrameTime]. */
fun interface Clock {
    fun now(): Instant
}
