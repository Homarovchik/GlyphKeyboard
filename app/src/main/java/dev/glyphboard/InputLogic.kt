package dev.glyphboard

/*
 * Pure input logic without Android dependencies, so it can be tested on a plain JVM.
 */

/**
 * A key that commits on release (space, or a letter with a long-press variant).
 * Pressing any other key flushes it first, which preserves the typing order.
 */
internal class PendingPress {
    class Token(val commit: () -> Unit)

    private var current: Token? = null

    fun hold(commit: () -> Unit): Token = Token(commit).also { current = it }

    /** Commit whatever is waiting. Each held key is committed at most once. */
    fun flush() {
        val token = current ?: return
        current = null
        token.commit()
    }

    /** The finger left its own key: commit it only if it is still waiting. */
    fun release(token: Token?) {
        if (token != null && current === token) flush()
    }

    /** Drop a key without committing it (long press, swipe, cancelled touch). */
    fun cancel(token: Token?) {
        if (current === token) current = null
    }

    fun clear() {
        current = null
    }
}

internal data class ShiftState(val shifted: Boolean = false, val capsLocked: Boolean = false) {
    /** A single tap toggles one-shot Shift; a double tap toggles Caps Lock. */
    fun tapped(isDoubleTap: Boolean): ShiftState = when {
        isDoubleTap -> ShiftState(shifted = false, capsLocked = !capsLocked)
        capsLocked -> this
        else -> copy(shifted = !shifted)
    }
}

/** Length in UTF-16 units of the last user-visible character (emoji, flag, accented letter). */
internal fun lastGraphemeLength(text: CharSequence): Int {
    if (text.isEmpty()) return 0
    if (text.endsWith("\r\n")) return 2
    var start = text.length

    fun previous(): Int = Character.codePointBefore(text, start)
    fun step() {
        start -= Character.charCount(previous())
    }

    while (true) {
        // Skin tones, variation selectors, tags and combining marks belong to the base before them.
        while (start > 0 && isExtender(previous())) step()
        if (start == 0) break
        val base = previous()
        step()
        if (isRegionalIndicator(base)) {
            // Flags are pairs: an odd number of indicators before this one means it closes a pair.
            var index = start
            var preceding = 0
            while (index > 0 && isRegionalIndicator(Character.codePointBefore(text, index))) {
                index -= 2
                preceding++
            }
            if (preceding % 2 == 1) step()
            break
        }
        // A zero-width joiner glues this emoji to the one before it.
        if (start > 0 && previous() == 0x200D) step() else break
    }
    return text.length - start
}

private fun isRegionalIndicator(codePoint: Int): Boolean = codePoint in 0x1F1E6..0x1F1FF

private fun isExtender(codePoint: Int): Boolean {
    if (codePoint == 0x200D || codePoint in 0x1F3FB..0x1F3FF || codePoint in 0xE0020..0xE007F) return true
    val type = Character.getType(codePoint)
    return type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt()
}
