package dev.loosewire.hermeslight

/** One bullet per Unicode code point; the mask never preserves the source UTF-16 width. */
internal const val SECURE_ENTRY_MASK: Char = '\u2022'

/**
 * Wipeable text storage for a single answer.
 *
 * [displayText] is the only whole-text accessor. Secure display is always mask-only; the plain
 * answer is released only through [consume], or through [displayText] when `secure = false` for a
 * normal field. [consume] clears the backing storage in a `finally` block. There is deliberately
 * no plain-text `toString`, generic snapshot, or saveable form. Removed, consumed and cleared code
 * units are overwritten so old answers do not linger in the array.
 *
 * Offsets in the public API are UTF-16 indexes, matching Compose [androidx.compose.ui.text.TextRange],
 * except [displayText] with `secure = true`, which uses [SECURE_ENTRY_MASK] per code point. Use
 * [maskOffsetFor] and [textOffsetForMaskOffset] to translate selection offsets for that display.
 */
class SecureEntryBuffer {
    private var chars: CharArray = CharArray(0)
    private var length: Int = 0

    var selectionStart: Int = 0
        private set
    var selectionEnd: Int = 0
        private set

    val hasSelection: Boolean
        get() = selectionStart != selectionEnd

    val isEmpty: Boolean
        get() = length == 0

    /** The backing capacity in UTF-16 code units; not the number of visible code points. */
    val textLength: Int
        get() = length

    fun setSelection(
        start: Int,
        end: Int = start,
    ) {
        val low = minOf(start, end).coerceIn(0, length)
        val high = maxOf(start, end).coerceIn(0, length)
        if (low == high) {
            val caret = caretBoundary(low)
            selectionStart = caret
            selectionEnd = caret
        } else {
            selectionStart = startBoundary(low)
            selectionEnd = endBoundary(high)
        }
    }

    /** Replaces `[start, end)` with [text] and leaves the caret after the inserted text. */
    fun edit(
        start: Int,
        end: Int,
        text: CharSequence,
    ) {
        val low = minOf(start, end).coerceIn(0, length)
        val high = maxOf(start, end).coerceIn(0, length)
        val from: Int
        val to: Int
        if (low == high) {
            from = caretBoundary(low)
            to = from
        } else {
            from = startBoundary(low)
            to = endBoundary(high)
        }
        val removed = to - from
        val insertLength = text.length
        ensureCapacity(length - removed + insertLength)
        System.arraycopy(chars, to, chars, from + insertLength, length - to)
        for (index in 0 until insertLength) {
            chars[from + index] = text[index]
        }
        val oldLength = length
        length = oldLength - removed + insertLength
        if (length < oldLength) {
            chars.fill('\u0000', length, oldLength)
        }
        selectionStart = from + insertLength
        selectionEnd = selectionStart
    }

    /** Inserts [text] at the current selection, replacing it when one is active. */
    fun insert(text: CharSequence) {
        edit(selectionStart, selectionEnd, text)
    }

    fun deleteSelection(): Boolean {
        if (!hasSelection) return false
        edit(selectionStart, selectionEnd, "")
        return true
    }

    /** Deletes the selection, or one code point before the caret. */
    fun backspace(): Boolean {
        if (deleteSelection()) return true
        if (selectionStart == 0) return false
        val end = selectionStart
        edit(previousCodePointStart(end), end, "")
        return true
    }

    /** Deletes the selection, or the word before the caret (long Backspace). */
    fun deleteWordBackward(): Boolean {
        if (deleteSelection()) return true
        val end = selectionStart
        if (end == 0) return false
        var start = end
        while (start > 0 && chars[start - 1].isWhitespace()) start--
        while (start > 0 && !chars[start - 1].isWhitespace()) start--
        start = caretBoundary(start)
        if (start == end) return false
        edit(start, end, "")
        return true
    }

    /**
     * The text the UI may show: the real answer, or one mask per code point. Secure display never
     * allocates a plain-text intermediate.
     */
    fun displayText(secure: Boolean): String {
        if (!secure) return String(chars, 0, length)
        val mask = CharArray(codePointCount()) { SECURE_ENTRY_MASK }
        return String(mask)
    }

    /** Maps a UTF-16 offset to its offset in [displayText] with `secure = true`. */
    fun maskOffsetFor(textOffset: Int): Int {
        val target = caretBoundary(textOffset.coerceIn(0, length))
        var index = 0
        var count = 0
        while (index < target) {
            index += Character.charCount(Character.codePointAt(chars, index, length))
            count++
        }
        return count
    }

    /** Maps an offset in the secure display back to a UTF-16 offset. */
    fun textOffsetForMaskOffset(maskOffset: Int): Int {
        var index = 0
        var count = 0
        val target = maskOffset.coerceAtLeast(0)
        while (index < length && count < target) {
            index += Character.charCount(Character.codePointAt(chars, index, length))
            count++
        }
        return index
    }

    /**
     * Hands the answer to [onValue] exactly once, then clears the backing storage even when the
     * callback throws. The callback's `String` is the caller's responsibility from that point on.
     */
    fun consume(onValue: (String) -> Unit) {
        val value = String(chars, 0, length)
        try {
            onValue(value)
        } finally {
            clear()
        }
    }

    /** Overwrites every stored code unit and resets the selection. */
    fun clear() {
        chars.fill('\u0000')
        length = 0
        selectionStart = 0
        selectionEnd = 0
    }

    /**
     * Test-visible invariant: no stale code unit survives at or after [from]. The array is never
     * exposed; the buffer test uses this to prove overwrite, not merely an empty display.
     */
    internal fun storageErasedFrom(from: Int = 0): Boolean {
        val start = from.coerceIn(0, chars.size)
        for (index in start until chars.size) {
            if (chars[index] != '\u0000') return false
        }
        return true
    }

    private fun ensureCapacity(required: Int) {
        if (required <= chars.size) return
        val capacity = maxOf(required, maxOf(8, chars.size * 2))
        val next = CharArray(capacity)
        System.arraycopy(chars, 0, next, 0, length)
        chars.fill('\u0000')
        chars = next
    }

    private fun codePointCount(): Int {
        var index = 0
        var count = 0
        while (index < length) {
            index += Character.charCount(Character.codePointAt(chars, index, length))
            count++
        }
        return count
    }

    private fun previousCodePointStart(end: Int): Int {
        if (end <= 0) return 0
        var start = end - 1
        if (start > 0 &&
            Character.isLowSurrogate(chars[start]) &&
            Character.isHighSurrogate(chars[start - 1])
        ) {
            start--
        }
        return start
    }

    /** Rounds a caret that lands inside a surrogate pair down to the code point start. */
    private fun caretBoundary(offset: Int): Int {
        var caret = offset.coerceIn(0, length)
        if (caret > 0 &&
            caret < length &&
            Character.isLowSurrogate(chars[caret]) &&
            Character.isHighSurrogate(chars[caret - 1])
        ) {
            caret--
        }
        return caret
    }

    /** Expands a selection start that lands inside a surrogate pair to the code point start. */
    private fun startBoundary(offset: Int): Int = caretBoundary(offset)

    /** Expands a selection end that lands inside a surrogate pair past the code point. */
    private fun endBoundary(offset: Int): Int {
        var end = offset.coerceIn(0, length)
        if (end > 0 &&
            end < length &&
            Character.isHighSurrogate(chars[end - 1]) &&
            Character.isLowSurrogate(chars[end])
        ) {
            end++
        }
        return end
    }
}
