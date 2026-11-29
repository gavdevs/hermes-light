package dev.loosewire.hermeslight.ui

import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightIcons

/** One tight row: the frame surrounds the composer; focus uses the shared row marker. */
internal val COMPOSER_COLLAPSED_HEIGHT = 56.dp

/** Wheel and touch targets inside the composer. */
internal val COMPOSER_ICON_TARGET = 40.dp

/** Every control is drawn, not a font glyph, so no emoji font can change its metrics. */
internal val COMPOSER_ICON_GLYPH = 20.dp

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
 * Sending is independent of the running flag: while a turn runs the same arrow queues the next
 * prompt. An empty draft, or an attachment that is still uploading/failed, cannot be sent.
 */
internal fun ThreadUi.canSendDraft(): Boolean = (composer.isNotBlank() || attachments.isNotEmpty()) && attachments.all { it.ready }
