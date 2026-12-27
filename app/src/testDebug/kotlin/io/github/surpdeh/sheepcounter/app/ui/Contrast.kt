package io.github.surpdeh.sheepcounter.app.ui

import android.graphics.Color

/** WCAG contrast ratio of two opaque colours. */
internal fun contrast(a: Int, b: Int): Double {
    val lighter = maxOf(Color.luminance(a), Color.luminance(b))
    val darker = minOf(Color.luminance(a), Color.luminance(b))
    return (lighter + .05) / (darker + .05)
}
