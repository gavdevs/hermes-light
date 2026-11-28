package dev.loosewire.hermeslight.ui

internal fun composerGlyph(
    running: Boolean,
    queued: Boolean,
): String =
    when {
        running -> "⏸"
        queued -> "⏳"
        else -> "↑"
    }
