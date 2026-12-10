package dev.loosewire.hermeslight.ui.common

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp

/**
 * One answer to a question the agent asked: an approval choice, a clarify option, a tool question.
 *
 * The owner reads these as buttons, not as transcript text, so the row is a full-width squared
 * frame with a real touch target. Focus remains the reader's job (`FocusRow` doubles the frame and
 * washes the surface), so the idle frame is dropped while focused instead of stacking two rules on
 * top of each other. An option the payload does not offer is drawn dimmer and stays inert — the
 * frame never implies an answer that cannot be sent.
 */
internal val DECISION_BUTTON_MIN_HEIGHT = 44.dp

private const val IDLE_FRAME_ALPHA = 0.45f
private const val DISABLED_FRAME_ALPHA = 0.2f

@Composable
internal fun DecisionButtonRow(
    label: String,
    focused: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val ink = LightThemeTokens.colors.content
    val frame =
        when {
            focused -> Modifier
            enabled -> Modifier.border(FRAMED_BLOCK_BORDER_WIDTH, ink.copy(alpha = IDLE_FRAME_ALPHA), FRAMED_BLOCK_SHAPE)
            else -> Modifier.border(FRAMED_BLOCK_BORDER_WIDTH, ink.copy(alpha = DISABLED_FRAME_ALPHA), FRAMED_BLOCK_SHAPE)
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .then(frame)
                .defaultMinSize(minHeight = DECISION_BUTTON_MIN_HEIGHT)
                .padding(horizontal = 0.5f.gridUnitsAsDp(), vertical = 0.35f.verticalGridUnitsAsDp())
                .semantics { role = Role.Button },
        contentAlignment = Alignment.CenterStart,
    ) {
        LightText(
            text = label,
            variant = LightTextVariant.Detail,
            color = if (enabled) ink else ink.copy(alpha = IDLE_FRAME_ALPHA),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
