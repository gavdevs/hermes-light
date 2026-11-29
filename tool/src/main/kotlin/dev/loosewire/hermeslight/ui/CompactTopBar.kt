package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.lightClickable
import com.thelightphone.sdk.ui.lightTapAndLongPress
import dev.loosewire.hermeslight.ModelSelectorState

/** One compact chrome row: 32 dp leading target, Superfine caption title, no second line. */
internal val TOP_BAR_HEIGHT = 44.dp
internal val TOP_BAR_BACK_TARGET = 32.dp
private const val TOP_BAR_GLYPH_UNITS = 1.5f
private val TOP_BAR_GLYPH_SIZE = 20.dp
private val TOP_BAR_TITLE_INSET = 52.dp
private val TOP_BAR_STATUS_INSET = 100.dp
private val TOP_BAR_STATUS_MAX_WIDTH = 96.dp

/** Ambient text comes only from the confirmed current model, never a pending local pick. */
internal fun ModelSelectorState.ambientModelLabel(): String? = current?.label?.takeIf { it.isNotBlank() }

/**
 * The shared one-row chrome for Home, Thread and the model sheet. [backLabel] replaces the back
 * arrow with a short text action (Home's Menu); [onBack] is still the only leading callback.
 */
@Composable
internal fun CompactTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backLabel: String? = null,
    leadingFocused: Boolean = false,
    status: StatusLineModel? = null,
    onStatusLongPress: (() -> Unit)? = null,
    modelLabel: String? = null,
) {
    val focusColor = LightThemeTokens.colors.content
    val statusLabelVisible = status != null && status.tone.showsTopBarLabel() && status.text.isNotBlank()
    val titleEndInset = if (statusLabelVisible) TOP_BAR_STATUS_INSET else TOP_BAR_TITLE_INSET
    val leadingModifier =
        if (backLabel != null) {
            Modifier.height(TOP_BAR_BACK_TARGET).widthIn(min = TOP_BAR_BACK_TARGET)
        } else {
            Modifier.size(TOP_BAR_BACK_TARGET)
        }
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(TOP_BAR_HEIGHT)
                .padding(horizontal = 4.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(start = TOP_BAR_TITLE_INSET, end = titleEndInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LightText(
                text = title,
                variant = LightTextVariant.Superfine,
                align = if (modelLabel == null) TextAlign.Center else TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (modelLabel != null) {
                LightText(
                    text = modelLabel,
                    variant = LightTextVariant.Superfine,
                    lighten = true,
                    align = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
            }
        }
        Box(
            modifier =
                Modifier
                    .align(Alignment.CenterStart)
                    .then(leadingModifier)
                    .drawBehind {
                        if (leadingFocused) {
                            val thickness = 1.dp.toPx()
                            val width = size.width * 0.5f
                            drawRect(
                                color = focusColor,
                                topLeft = Offset((size.width - width) / 2f, size.height - thickness),
                                size = Size(width, thickness),
                            )
                        }
                    }.lightClickable(
                        role = Role.Button,
                        onClickLabel = backLabel ?: "Back",
                        onClick = onBack,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (backLabel != null) {
                LightText(
                    text = backLabel,
                    variant = LightTextVariant.Superfine,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            } else {
                LightIcon(
                    icon = LightIcons.BACK,
                    size = TOP_BAR_GLYPH_UNITS,
                    contentDescription = "Back",
                )
            }
        }
        if (status != null) {
            CompactStatusTarget(
                status = status,
                onLongPress = onStatusLongPress,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * A compact connection mark in the same 44 dp row. The tone is drawn, not typed, and the full
 * status text is the accessibility label; long-press keeps Diagnostics reachable without a
 * permanent second status row.
 */
@Composable
private fun CompactStatusTarget(
    status: StatusLineModel,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val color = LightThemeTokens.colors.content
    val label = status.text.takeIf { status.tone.showsTopBarLabel() && it.isNotBlank() }
    Box(
        modifier =
            modifier
                .height(TOP_BAR_BACK_TARGET)
                .widthIn(min = TOP_BAR_BACK_TARGET, max = TOP_BAR_STATUS_MAX_WIDTH)
                .lightTapAndLongPress(
                    enabled = onLongPress != null,
                    onLongClickLabel = "Diagnostics",
                    onTap = {},
                    onLongPress = { onLongPress?.invoke() },
                ).semantics {
                    contentDescription = "Connection: ${status.text.ifBlank { "unknown" }}"
                },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(TOP_BAR_GLYPH_SIZE)) {
                drawStatusMark(status.tone, color)
            }
            if (label != null) {
                LightText(
                    text = label,
                    variant = LightTextVariant.Superfine,
                    lighten = true,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}

/** Only abnormal connection states earn a text label; connected/idle stay a quiet mark. */
private fun StatusTone.showsTopBarLabel(): Boolean = this == StatusTone.Busy || this == StatusTone.Warn || this == StatusTone.Error

private fun DrawScope.drawStatusMark(
    tone: StatusTone,
    color: Color,
) {
    val width = size.width
    val height = size.height
    val center = Offset(width / 2f, height / 2f)
    val stroke = 1.6.dp.toPx()
    when (tone) {
        StatusTone.Idle -> drawCircle(color = color.copy(alpha = 0.45f), radius = width * 0.10f, center = center)
        StatusTone.Busy ->
            drawCircle(
                color = color.copy(alpha = 0.7f),
                radius = width * 0.24f,
                center = center,
                style = Stroke(width = stroke),
            )
        StatusTone.Ok -> drawCircle(color = color, radius = width * 0.18f, center = center)
        StatusTone.Warn -> {
            drawLine(
                color = color,
                start = Offset(width * 0.5f, height * 0.2f),
                end = Offset(width * 0.5f, height * 0.58f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawCircle(color = color, radius = width * 0.07f, center = Offset(width * 0.5f, height * 0.78f))
        }
        StatusTone.Error -> {
            drawLine(
                color = color,
                start = Offset(width * 0.28f, height * 0.28f),
                end = Offset(width * 0.72f, height * 0.72f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(width * 0.72f, height * 0.28f),
                end = Offset(width * 0.28f, height * 0.72f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}
