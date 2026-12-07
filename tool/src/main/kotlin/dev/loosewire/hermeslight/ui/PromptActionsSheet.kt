package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import dev.loosewire.hermeslight.hw.WheelTurnSensitivity
import dev.loosewire.hermeslight.ui.common.FRAMED_BLOCK_BORDER_WIDTH
import dev.loosewire.hermeslight.ui.common.FRAMED_BLOCK_SHAPE
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.WheelScroll

/**
 * Actions for one failed prompt row, opened by its long-press or wheel click. Honest copy only:
 * the delete removes the row from this phone's chat view and never claims a server effect.
 *
 * [deletable] rows list `Delete message` first; withheld rows say why in one line instead. `Retry`
 * appears only where the row itself already offers it (never for a 4090 conflict row).
 */
@Composable
internal fun PromptActionsSheet(
    body: String,
    deletable: Boolean,
    withheldReason: String?,
    retryable: Boolean,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val entries =
        buildList {
            if (deletable) add("Delete message")
            if (retryable) add("Retry")
            add("Cancel")
        }
    var focused by remember(body, deletable, retryable) { mutableIntStateOf(0) }

    fun activate(index: Int) {
        when (entries.getOrNull(index)) {
            "Delete message" -> onDelete()
            "Retry" -> onRetry()
            else -> onClose()
        }
    }
    WheelScroll(
        turnSensitivity = WheelTurnSensitivity.Deliberate,
        onUp = { focused = (focused - 1).coerceAtLeast(0) },
        onDown = { focused = (focused + 1).coerceAtMost(entries.lastIndex) },
        onClick = { activate(focused) },
        onBack = onClose,
    ) {
        Box(Modifier.fillMaxSize().background(LightThemeTokens.colors.background), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(6.dp)
                    .border(FRAMED_BLOCK_BORDER_WIDTH, LightThemeTokens.colors.content, FRAMED_BLOCK_SHAPE),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(LightIcons.CLOSE, onClick = onClose),
                    center = LightTopBarCenter.Text("Failed message"),
                )
                LightText(
                    text = body,
                    variant = LightTextVariant.Copy,
                    maxLines = 4,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
                if (!deletable && withheldReason != null) {
                    HintLine(withheldReason)
                }
                entries.forEachIndexed { index, label ->
                    FocusRow(focused = focused == index, onClick = { activate(index) }) {
                        LightText(label, LightTextVariant.Copy)
                    }
                }
            }
        }
    }
}
