package io.github.surpdeh.sheepcounter.feedback

/** The secret that lets a tester send reports. It never shows in a log, because its text is not in [toString]. */
class TesterKey private constructor(internal val secret: String) {
    override fun equals(other: Any?) = other is TesterKey && other.secret == secret

    override fun hashCode() = secret.hashCode()

    override fun toString() = "TesterKey"

    companion object {
        /** Drops spaces and line breaks that came along with a paste. Null when the rest cannot be a key. */
        fun parse(text: String): TesterKey? =
            text.filterNot { it.isWhitespace() }.takeIf { key -> key.isNotEmpty() && key.all { it in '!'..'~' } }?.let(::TesterKey)
    }
}
