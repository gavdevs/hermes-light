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
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.WheelScroll

@Composable
internal fun AttachmentSheet(
    onPick: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    var focused by remember { mutableIntStateOf(0) }
    WheelScroll(
        turnSensitivity = WheelTurnSensitivity.Deliberate,
        onUp = { focused = 0 },
        onDown = { focused = 1 },
        onClick = { onPick(focused == 0) },
        onBack = onClose,
    ) {
        Box(Modifier.fillMaxSize().background(LightThemeTokens.colors.background), contentAlignment = Alignment.BottomCenter) {
            Column(Modifier.fillMaxWidth().padding(6.dp).border(1.dp, LightThemeTokens.colors.content)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(LightIcons.CLOSE, onClick = onClose),
                    center = LightTopBarCenter.Text("Attach"),
                )
                listOf("Photo", "File").forEachIndexed { index, label ->
                    FocusRow(focused = focused == index, onClick = { onPick(index == 0) }) {
                        LightText(label, LightTextVariant.Copy)
                    }
                }
            }
        }
    }
}
