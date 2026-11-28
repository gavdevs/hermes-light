package dev.loosewire.hermeslight.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.reasoningText
import dev.loosewire.hermeslight.ui.toolCaption
import dev.loosewire.hermeslight.ui.toolOutput
import kotlin.math.ceil

internal const val TOOL_PREVIEW_LINES = 3
internal const val REASONING_PREVIEW_LINES = 6

internal const val REASONING_CAPTION = "· reasoning"

/** How many of the measured lines are visible, and how many the caption must report. */
internal data class BlockClamp(
    val shownLines: Int,
    val hiddenLines: Int,
)

/**
 * Clamping is driven by the SDK's real [TextLayoutResult.lineCount] at the measured width, not
 * by a character or column estimate. The text itself is never sliced: the full string is handed
 * to [LightText] once and only the layout node's height is clipped.
 */
internal fun clampToMeasuredLines(
    lineCount: Int,
    collapsedLines: Int,
    expanded: Boolean,
): BlockClamp {
    require(lineCount >= 0) { "lineCount must not be negative" }
    require(collapsedLines > 0) { "collapsedLines must be positive" }
    val shown = if (expanded) lineCount else minOf(lineCount, collapsedLines)
    return BlockClamp(shown, (lineCount - shown).coerceAtLeast(0))
}

/** Reasoning is open by default only while its measured block fits a comfortable glance. */
internal fun defaultBlockExpanded(
    kind: ThreadMessageKind,
    measuredLines: Int,
): Boolean {
    require(measuredLines >= 0) { "measuredLines must not be negative" }
    return kind == ThreadMessageKind.Reasoning && measuredLines <= REASONING_PREVIEW_LINES
}

internal fun blockTextConstraints(viewport: Constraints): Constraints =
    Constraints(maxWidth = viewport.maxWidth, maxHeight = Constraints.Infinity)

private class TextLayoutHolder {
    var result: TextLayoutResult? = null
}

/**
 * One shaping pass, clipped to whole measured lines.
 *
 * [LightText] is measured once with unbounded height at the real width; its [TextLayoutResult]
 * supplies the line count and the exact bottom of the last visible line. The node is sized to
 * that bottom and clipped, so the following line is never half-drawn. A collapsed row's caption
 * is composed as a sibling by the caller, from the same line count.
 */
@Composable
private fun MeasuredBlockText(
    text: String,
    variant: LightTextVariant,
    color: Color,
    monospace: Boolean,
    collapsedLines: Int,
    expandedOverride: Boolean?,
    defaultExpanded: (Int) -> Boolean,
    onMeasuredLines: (Int) -> Unit,
    onHiddenLines: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val holder = remember { TextLayoutHolder() }
    Layout(
        content = {
            LightText(
                text = text,
                variant = variant,
                color = color,
                monospace = monospace,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
                onTextLayout = { holder.result = it },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        modifier = modifier.fillMaxWidth().clipToBounds(),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val placeable =
            measurables.first().measure(
                blockTextConstraints(constraints),
            )
        val result = holder.result
        val lineCount = result?.lineCount ?: 1
        val expanded = expandedOverride ?: defaultExpanded(lineCount)
        val clamp = clampToMeasuredLines(lineCount, collapsedLines, expanded)
        onMeasuredLines(lineCount)
        onHiddenLines(clamp.hiddenLines)
        val height =
            when {
                result == null || clamp.hiddenLines == 0 -> placeable.height
                else ->
                    ceil(result.getLineBottom(clamp.shownLines - 1).toDouble())
                        .toInt()
                        .coerceIn(0, placeable.height)
            }
        layout(width, height) {
            placeable.placeRelative(0, 0)
        }
    }
}

@Composable
private fun MoreCaption(hiddenLines: Int) {
    LightText(
        text = "… $hiddenLines more",
        variant = LightTextVariant.Superfine,
        color = LightThemeTokens.colors.contentSecondary,
        maxLines = 1,
    )
}

/** A tool result as a bordered block: dim name caption, monospace output, clamped when closed. */
@Composable
internal fun ToolBlock(
    message: ThreadMessageUi,
    expandedOverride: Boolean?,
    onMeasuredLines: (Int) -> Unit,
) {
    val colors = LightThemeTokens.colors
    val output = message.toolOutput()
    var hiddenLines by remember(message.id, output) { mutableStateOf(0) }
    FramedBlock(borderColor = colors.content) {
        LightText(
            text = message.toolCaption(),
            variant = LightTextVariant.Superfine,
            color = colors.contentSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        MeasuredBlockText(
            text = output,
            variant = LightTextVariant.Detail,
            color = colors.content,
            monospace = true,
            collapsedLines = TOOL_PREVIEW_LINES,
            expandedOverride = expandedOverride,
            defaultExpanded = { defaultBlockExpanded(ThreadMessageKind.Tool, it) },
            onMeasuredLines = onMeasuredLines,
            onHiddenLines = { if (hiddenLines != it) hiddenLines = it },
        )
        if (hiddenLines > 0) MoreCaption(hiddenLines)
    }
}

/** Reasoning is the same frame one step dimmer, and only long blocks start collapsed. */
@Composable
internal fun ReasoningBlock(
    message: ThreadMessageUi,
    expandedOverride: Boolean?,
    onMeasuredLines: (Int) -> Unit,
) {
    val colors = LightThemeTokens.colors
    val output = message.reasoningText()
    var hiddenLines by remember(message.id, output) { mutableStateOf(0) }
    FramedBlock(borderColor = colors.contentSecondary) {
        LightText(
            text = REASONING_CAPTION,
            variant = LightTextVariant.Superfine,
            color = colors.contentSecondary,
            maxLines = 1,
        )
        MeasuredBlockText(
            text = output,
            variant = LightTextVariant.Detail,
            color = colors.contentSecondary,
            monospace = false,
            collapsedLines = REASONING_PREVIEW_LINES,
            expandedOverride = expandedOverride,
            defaultExpanded = { defaultBlockExpanded(ThreadMessageKind.Reasoning, it) },
            onMeasuredLines = onMeasuredLines,
            onHiddenLines = { if (hiddenLines != it) hiddenLines = it },
        )
        if (hiddenLines > 0) MoreCaption(hiddenLines)
    }
}
