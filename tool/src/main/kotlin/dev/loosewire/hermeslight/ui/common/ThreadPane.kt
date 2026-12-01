package dev.loosewire.hermeslight.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.lightClickable
import dev.loosewire.hermeslight.ui.ThreadMessageUi

/** Overlay near the composer; appearing never requests keyboard or wheel focus. */
@Composable
internal fun ThreadPane(
    messages: List<ThreadMessageUi>,
    emptyText: String,
    reader: ThreadReader,
    agentLabel: String,
    showFocus: Boolean,
    latestFocused: Boolean,
    onLatest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier) {
        ThreadView(messages, emptyText, reader, agentLabel, Modifier.fillMaxSize(), showFocus)
        if (reader.showLatest) {
            val colors = LightThemeTokens.colors
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size(44.dp)
                        .background(colors.background, FRAMED_BLOCK_SHAPE)
                        .border(FRAMED_BLOCK_BORDER_WIDTH, colors.content, FRAMED_BLOCK_SHAPE)
                        .wheelFocusMark(latestFocused)
                        .semantics { contentDescription = "Jump to latest" }
                        .lightClickable(role = Role.Button, onClickLabel = "Jump to latest", onClick = onLatest),
                contentAlignment = Alignment.Center,
            ) {
                LightIcon(icon = LightIcons.ARROW_DOWN, modifier = Modifier.size(20.dp), contentDescription = null)
            }
        }
    }
}
