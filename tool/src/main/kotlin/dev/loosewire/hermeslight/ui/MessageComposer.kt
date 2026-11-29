package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.lightClickable
import dev.loosewire.hermeslight.ui.common.FocusZone
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.wheelFocusMark

/** Which drawn mark a control uses; no control depends on an emoji-font glyph. */
private enum class ComposerGlyph {
    Attach,
    Send,
    Stop,
}

/**
 * One compact row inside the only border the composer draws. The draft preview opens the SDK
 * editor; hold-wheel dictation is owned by the SDK keyboard, not this field.
 */
@Composable
fun MessageComposer(
    state: ThreadUi,
    fieldFocused: Boolean,
    modelFocused: Boolean,
    sendFocused: Boolean,
    stopFocused: Boolean,
    attachFocused: Boolean,
    attachmentsFocused: Boolean,
    onOpenEditor: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    onOpenModels: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LightThemeTokens.colors
    val controls = composerControls(state.running, state.queued)
    val canSend = state.canSendDraft()
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(fieldFocused) {
        if (fieldFocused) bringIntoView.bringIntoView()
    }
    Column(modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView).padding(horizontal = 6.dp)) {
        state.attachmentFeedback?.let { HintLine(it) }
        if (state.attachments.isNotEmpty()) {
            val photos = state.attachments.count { it.photo }
            val files = state.attachments.size - photos
            val summary =
                listOfNotNull(
                    photos.takeIf { it > 0 }?.let { "$it photo${if (it == 1) "" else "s"}" },
                    files.takeIf { it > 0 }?.let { "$it file${if (it == 1) "" else "s"}" },
                ).joinToString(" · ")
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(COMPOSER_ICON_TARGET)
                        .drawBehind { if (attachmentsFocused) focusUnderline(colors.content) }
                        .lightClickable(
                            role = Role.Button,
                            onClickLabel = "Remove attachments",
                            onClick = { state.attachments.forEach { onRemove(it.id) } },
                        ).padding(horizontal = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                LightText("$summary · remove", LightTextVariant.Superfine, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            state.attachments.forEach { item ->
                when {
                    item.uploading -> HintLine("${item.name}: uploading…")
                    item.error != null -> HintLine("${item.name}: ${item.error}")
                }
            }
        }
        Layout(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(COMPOSER_COLLAPSED_HEIGHT)
                    .wheelFocusMark(fieldFocused, FocusZone.Composer)
                    .padding(horizontal = 2.dp),
            content = {
                ComposerGlyphTarget(
                    glyph = ComposerGlyph.Attach,
                    focused = attachFocused,
                    enabled = true,
                    description = COMPOSER_ATTACH_LABEL,
                    onClick = onAttach,
                )
                ComposerModelTarget(
                    focused = modelFocused,
                    onClick = onOpenModels,
                )
                ComposerField(
                    state = state,
                    onClick = onOpenEditor,
                    endReserve = controls.fieldEndReserve(),
                )
                ComposerGlyphTarget(
                    glyph = ComposerGlyph.Send,
                    focused = sendFocused,
                    enabled = canSend,
                    description = COMPOSER_SEND_LABEL,
                    onClick = onSend,
                    queued = controls.queued,
                )
                if (controls.showStop) {
                    ComposerGlyphTarget(
                        glyph = ComposerGlyph.Stop,
                        focused = stopFocused,
                        enabled = state.running,
                        description = COMPOSER_STOP_LABEL,
                        onClick = onStop,
                    )
                }
            },
        ) { measurables, constraints ->
            val geometry = composerRowGeometry(constraints.maxWidth.toDp(), controls)
            val target = COMPOSER_ICON_TARGET.roundToPx()
            val iconConstraints = Constraints.fixed(target, target)
            val attach = measurables[0].measure(iconConstraints)
            val model = measurables[1].measure(iconConstraints)
            val field = measurables[2].measure(Constraints.fixed(geometry.fieldWidth.roundToPx(), target))
            val send = measurables[3].measure(iconConstraints)
            val stop = if (controls.showStop) measurables[4].measure(iconConstraints) else null
            layout(constraints.maxWidth, constraints.maxHeight) {
                val y = (constraints.maxHeight - target) / 2
                attach.placeRelative(0, y)
                model.placeRelative(target, y)
                field.placeRelative(geometry.fieldStart.roundToPx(), y)
                send.placeRelative(geometry.sendStart.roundToPx(), y)
                if (stop != null) stop.placeRelative(requireNotNull(geometry.stopStart).roundToPx(), y)
            }
        }
    }
}

@Composable
private fun ComposerGlyphTarget(
    glyph: ComposerGlyph,
    focused: Boolean,
    enabled: Boolean,
    description: String,
    onClick: () -> Unit,
    queued: Boolean = false,
) {
    val colors = LightThemeTokens.colors
    val tint = if (enabled) colors.content else colors.contentSecondary
    val focusColor = colors.content
    Box(
        modifier =
            Modifier
                .size(COMPOSER_ICON_TARGET)
                .drawBehind { if (focused) focusUnderline(focusColor) }
                .lightClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = description,
                    onClick = onClick,
                ).semantics {
                    contentDescription = description
                    if (queued) stateDescription = "queued"
                },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(COMPOSER_ICON_GLYPH)) {
            drawComposerGlyph(glyph, tint, queued)
        }
    }
}

@Composable
private fun ComposerModelTarget(
    focused: Boolean,
    onClick: () -> Unit,
) {
    val focusColor = LightThemeTokens.colors.content
    Box(
        modifier =
            Modifier
                .size(COMPOSER_MODEL_TARGET)
                .drawBehind { if (focused) focusUnderline(focusColor) }
                .lightClickable(
                    role = Role.Button,
                    onClickLabel = "Choose model",
                    onClick = onClick,
                ).semantics {
                    contentDescription = COMPOSER_MODEL_LABEL
                },
        contentAlignment = Alignment.Center,
    ) {
        LightIcon(
            icon = COMPOSER_MODEL_ICON,
            modifier = Modifier.size(COMPOSER_ICON_GLYPH),
            contentDescription = null,
        )
    }
}

@Composable
private fun ComposerField(
    state: ThreadUi,
    onClick: () -> Unit,
    endReserve: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .height(COMPOSER_ICON_TARGET)
                .lightClickable(
                    role = Role.Button,
                    onClickLabel = "Edit message",
                    onClick = onClick,
                ).semantics {
                    contentDescription = COMPOSER_FIELD_LABEL
                }.padding(start = COMPOSER_FIELD_INSET, end = COMPOSER_FIELD_INSET + endReserve),
        contentAlignment = Alignment.CenterStart,
    ) {
        LightText(
            text = state.composer.ifBlank { "hold the wheel to talk" },
            variant = LightTextVariant.Detail,
            align = TextAlign.Start,
            lighten = state.composer.isBlank(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A focus mark that stays inside the control: a short bottom rule, never an inner border. */
private fun DrawScope.focusUnderline(color: Color) {
    val thickness = 1.dp.toPx()
    val width = size.width * 0.5f
    drawRect(
        color = color,
        topLeft = Offset((size.width - width) / 2f, size.height - thickness),
        size = Size(width, thickness),
    )
}

/** Monochrome marks drawn at [COMPOSER_ICON_GLYPH]; the queued dot rides the send arrow. */
private fun DrawScope.drawComposerGlyph(
    glyph: ComposerGlyph,
    color: Color,
    queued: Boolean,
) {
    val width = size.width
    val height = size.height
    val stroke = 1.8.dp.toPx()
    when (glyph) {
        ComposerGlyph.Attach -> {
            drawLine(
                color = color,
                start = Offset(width * 0.5f, height * 0.16f),
                end = Offset(width * 0.5f, height * 0.84f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(width * 0.16f, height * 0.5f),
                end = Offset(width * 0.84f, height * 0.5f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
        ComposerGlyph.Send -> {
            val tip = Offset(width * 0.5f, height * 0.14f)
            drawLine(
                color = color,
                start = Offset(width * 0.5f, height * 0.86f),
                end = tip,
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(width * 0.22f, height * 0.42f),
                end = tip,
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = tip,
                end = Offset(width * 0.78f, height * 0.42f),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            if (queued) {
                drawCircle(
                    color = color,
                    radius = width * 0.14f,
                    center = Offset(width * 0.86f, height * 0.84f),
                )
            }
        }
        ComposerGlyph.Stop -> {
            drawRect(
                color = color,
                topLeft = Offset(width * 0.22f, height * 0.22f),
                size = Size(width * 0.56f, height * 0.56f),
            )
        }
    }
}
