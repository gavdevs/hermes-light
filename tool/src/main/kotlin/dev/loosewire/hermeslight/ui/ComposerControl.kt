package dev.loosewire.hermeslight.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightIcons

/** One tight row: the frame surrounds the composer; focus uses the shared row marker. */
internal val COMPOSER_COLLAPSED_HEIGHT = 56.dp

/** Wheel and touch targets inside the composer. */
internal val COMPOSER_ICON_TARGET = 40.dp

/** Every control is drawn, not a font glyph, so no emoji font can change its metrics. */
internal val COMPOSER_ICON_GLYPH = 20.dp

/** Preview text inset inside the field; the stop target adds to the end only while it exists. */
internal val COMPOSER_FIELD_INSET = 6.dp

internal const val COMPOSER_ATTACH_LABEL = "Attach"
internal const val COMPOSER_SEND_LABEL = "Send"
internal const val COMPOSER_STOP_LABEL = "Stop"
internal const val COMPOSER_MODEL_LABEL = "Model"
internal const val COMPOSER_FIELD_LABEL = "Message"

/** Fixed-width SDK list action: a long model id can never consume composer text space. */
internal val COMPOSER_MODEL_ICON = LightIcons.LIST
internal val COMPOSER_MODEL_TARGET = COMPOSER_ICON_TARGET

/** Which controls exist for the current turn, and whether the send arrow carries the queue dot. */
internal data class ComposerControls(
    val showSend: Boolean,
    val showStop: Boolean,
    val queued: Boolean,
)

internal fun composerControls(
    running: Boolean,
    queued: Boolean,
): ComposerControls =
    ComposerControls(
        showSend = true,
        showStop = running,
        queued = queued,
    )

/**
 * Stop overlays the field's trailing edge, never a flow slot. It only shortens the preview text
 * by its target width; the field's measured width and the arrow's position stay fixed.
 */
internal fun ComposerControls.fieldEndReserve(): Dp = if (showStop) COMPOSER_ICON_TARGET else 0.dp

/**
 * Measurement and placement for the composer [rowContentWidth] inside its 2 dp side padding.
 * Attach and model precede the field and Send follows it; all three keep fixed allocations.
 * [stopStart] is the overlay's left edge, abutting [sendStart] with no gap and no idle slot.
 */
internal data class ComposerRowGeometry(
    val fieldStart: Dp,
    val fieldWidth: Dp,
    val stopStart: Dp?,
    val sendStart: Dp,
    val fieldTextWidth: Dp,
) {
    val fieldEnd: Dp get() = fieldStart + fieldWidth

    val stopEnd: Dp? get() = stopStart?.plus(COMPOSER_ICON_TARGET)
}

internal fun composerRowGeometry(
    rowContentWidth: Dp,
    controls: ComposerControls,
): ComposerRowGeometry {
    val fieldStart = COMPOSER_ICON_TARGET * 2
    val fieldWidth = (rowContentWidth - COMPOSER_ICON_TARGET * 3).coerceAtLeast(0.dp)
    val sendStart = fieldStart + fieldWidth
    val stopStart = if (controls.showStop) sendStart - COMPOSER_ICON_TARGET else null
    val fieldTextWidth = fieldWidth - COMPOSER_FIELD_INSET * 2 - controls.fieldEndReserve()
    return ComposerRowGeometry(fieldStart, fieldWidth, stopStart, sendStart, fieldTextWidth)
}

/**
 * Sending is independent of the running flag: while a turn runs the same arrow queues the next
 * prompt. An empty draft, or an attachment that is still uploading/failed, cannot be sent.
 */
internal fun ThreadUi.canSendDraft(): Boolean = (composer.isNotBlank() || attachments.isNotEmpty()) && attachments.all { it.ready }
