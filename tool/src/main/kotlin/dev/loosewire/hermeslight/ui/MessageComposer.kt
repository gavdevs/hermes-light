package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import dev.loosewire.hermeslight.ui.common.FRAMED_BLOCK_BORDER_WIDTH
import dev.loosewire.hermeslight.ui.common.FRAMED_BLOCK_SHAPE
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine

/** Full-width SDK-text field; the SDK keyboard owns editing and hold-wheel dictation. */
@Composable
fun MessageComposer(
    state: ThreadUi,
    fieldFocused: Boolean,
    sendFocused: Boolean,
    attachFocused: Boolean,
    attachmentsFocused: Boolean,
    onOpenEditor: () -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LightThemeTokens.colors
    val canSend = state.running || ((state.composer.isNotBlank() || state.attachments.isNotEmpty()) && state.attachments.all { it.ready })
    Column(modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
        state.attachmentFeedback?.let { HintLine(it) }
        if (state.attachments.isNotEmpty()) {
            val photos = state.attachments.count { it.photo }
            val files = state.attachments.size - photos
            val summary =
                listOfNotNull(
                    photos.takeIf { it > 0 }?.let { "$it photo${if (it == 1) "" else "s"}" },
                    files.takeIf { it > 0 }?.let { "$it file${if (it == 1) "" else "s"}" },
                ).joinToString(" · ")
            FocusRow(
                focused = attachmentsFocused,
                onClick = { state.attachments.forEach { onRemove(it.id) } },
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
        Column(Modifier.fillMaxWidth().border(FRAMED_BLOCK_BORDER_WIDTH, colors.content, FRAMED_BLOCK_SHAPE)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ComposerAction("+", attachFocused, true, onAttach, Modifier.size(40.dp))
                LightText(
                    "Message",
                    LightTextVariant.Superfine,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    lighten = true,
                    align = TextAlign.Start,
                )
                ComposerAction(
                    composerGlyph(state.running, state.queued),
                    sendFocused,
                    canSend,
                    onSend,
                    Modifier.size(48.dp),
                )
            }
            FocusRow(
                focused = fieldFocused,
                onClick = onOpenEditor,
                contentPadding = PaddingValues(start = 12.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
            ) {
                LightText(
                    text = state.composer.ifBlank { "hold the wheel to talk" },
                    variant = LightTextVariant.Copy,
                    align = TextAlign.Start,
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ComposerAction(
    glyph: String,
    focused: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    FocusRow(
        focused = focused,
        enabled = enabled,
        onClick = if (enabled) onClick else null,
        modifier = modifier,
        contentPadding = PaddingValues(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            LightText(glyph, LightTextVariant.Copy, lighten = !enabled, align = TextAlign.Center)
        }
    }
}
