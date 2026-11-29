package dev.loosewire.hermeslight.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp

/**
 * The one square frame used by transcript blocks and the composer. Focus doubles its width
 * without changing layout, so the block reads as selected rather than as a divider.
 */
internal val FRAMED_BLOCK_BORDER_WIDTH = 1.dp

/** Square corners by owner direction: the Light look is a hard-edged white rule, not a rounded card. */
internal val FRAMED_BLOCK_CORNER_RADIUS = 0.dp

internal val FRAMED_BLOCK_SHAPE: Shape = RectangleShape

internal enum class FocusZone { Composer, Row }

internal data class WheelFocusStyle(
    val washAlpha: Float,
    val borderWidth: Dp,
)

private val FOCUSED_STYLE = WheelFocusStyle(washAlpha = 0.12f, borderWidth = FRAMED_BLOCK_BORDER_WIDTH * 2)
private val COMPOSER_IDLE_STYLE = WheelFocusStyle(washAlpha = 0f, borderWidth = FRAMED_BLOCK_BORDER_WIDTH)
private val ROW_IDLE_STYLE = WheelFocusStyle(washAlpha = 0f, borderWidth = 0.dp)

internal fun wheelFocusStyle(
    zone: FocusZone,
    focused: Boolean,
): WheelFocusStyle =
    when {
        focused -> FOCUSED_STYLE
        zone == FocusZone.Composer -> COMPOSER_IDLE_STYLE
        else -> ROW_IDLE_STYLE
    }

/** Whole-surface focus, with theme-derived ink and no left-edge marker or layout shift. */
@Composable
internal fun Modifier.wheelFocusMark(
    focused: Boolean,
    zone: FocusZone = FocusZone.Row,
): Modifier {
    val style = wheelFocusStyle(zone, focused)
    val ink = LightThemeTokens.colors.content
    val filled = if (style.washAlpha > 0f) background(ink.copy(alpha = style.washAlpha), FRAMED_BLOCK_SHAPE) else this
    return if (style.borderWidth > 0.dp) filled.border(style.borderWidth, ink, FRAMED_BLOCK_SHAPE) else filled
}

/** A full-width bordered surface. [borderColor] carries the block's hierarchy, not its size. */
@Composable
internal fun FramedBlock(
    borderColor: Color,
    modifier: Modifier = Modifier,
    focused: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (focused) {
                        Modifier.wheelFocusMark(true, FocusZone.Composer)
                    } else {
                        Modifier.border(FRAMED_BLOCK_BORDER_WIDTH, borderColor, FRAMED_BLOCK_SHAPE)
                    },
                ).padding(
                    horizontal = 0.5f.gridUnitsAsDp(),
                    vertical = 0.35f.verticalGridUnitsAsDp(),
                ),
        verticalArrangement = Arrangement.spacedBy(0.15f.verticalGridUnitsAsDp()),
        content = content,
    )
}
