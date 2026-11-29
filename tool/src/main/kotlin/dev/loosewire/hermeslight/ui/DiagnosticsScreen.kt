package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp
import dev.loosewire.hermeslight.DIAGNOSTICS_BUFFER_CAPACITY
import dev.loosewire.hermeslight.hw.WheelTurnSensitivity
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.RuleLine
import dev.loosewire.hermeslight.ui.common.SectionLabel
import dev.loosewire.hermeslight.ui.common.WheelScroll
import kotlinx.coroutines.launch

private enum class DiagnosticsFocus {
    Events,
    Show,
    Send,
}

/**
 * In-screen diagnostics, not a navigation destination. The summary shows the app version, the
 * endpoint's host only, the buffer count and the newest 20 events; the two actions open the
 * full-buffer report or file it as a Hermes turn. No token, message body or raw endpoint text
 * appears here: [eventLines] and [report] are already redacted by the buffer.
 *
 * Wheel focus starts on the event text and stops hard at both ends. A turn scrolls the text while
 * it can; a down-turn at the bottom hands focus to the report action, and the last action is the
 * end of the screen. The full report is the same machine without actions: turns scroll the whole
 * text and BACK returns to the summary.
 */
@Composable
internal fun DiagnosticsScreen(
    versionName: String,
    versionCode: Int,
    endpointHost: String,
    eventLines: List<String>,
    eventCount: Int,
    details: String?,
    sending: Boolean,
    feedback: String?,
    report: String,
    onSend: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LightThemeTokens.colors
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stepPx = with(density) { 5f.verticalGridUnitsAsDp().toPx() }
    var focus by remember { mutableStateOf(DiagnosticsFocus.Events) }
    var showReport by remember { mutableStateOf(false) }
    val summaryScroll = rememberScrollState()
    val reportScroll = rememberScrollState()

    if (showReport) {
        WheelScroll(
            onUp = {
                if (reportScroll.canScrollBackward) scope.launch { reportScroll.scrollBy(-stepPx) }
            },
            onDown = {
                if (reportScroll.canScrollForward) scope.launch { reportScroll.scrollBy(stepPx) }
            },
            onClick = {},
            onBack = { showReport = false },
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(colors.background),
            ) {
                LightTopBar(
                    leftButton =
                        LightBarButton.LightIcon(
                            icon = LightIcons.BACK,
                            onClick = { showReport = false },
                        ),
                    center = LightTopBarCenter.Text("Full report"),
                )
                LightText(
                    text = "v$versionName ($versionCode)",
                    variant = LightTextVariant.Superfine,
                    modifier = Modifier.padding(horizontal = 1f.gridUnitsAsDp(), vertical = 0.2f.verticalGridUnitsAsDp()),
                )
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(reportScroll)
                            .padding(horizontal = 1f.gridUnitsAsDp()),
                ) {
                    LightText(
                        text = report,
                        variant = LightTextVariant.Superfine,
                        monospace = true,
                    )
                }
            }
        }
        return
    }

    WheelScroll(
        turnSensitivity = if (focus == DiagnosticsFocus.Events) WheelTurnSensitivity.Row else WheelTurnSensitivity.Deliberate,
        onUp = {
            when (focus) {
                DiagnosticsFocus.Events -> {
                    if (summaryScroll.canScrollBackward) scope.launch { summaryScroll.scrollBy(-stepPx) }
                }
                DiagnosticsFocus.Show -> focus = DiagnosticsFocus.Events
                DiagnosticsFocus.Send -> focus = DiagnosticsFocus.Show
            }
        },
        onDown = {
            when (focus) {
                DiagnosticsFocus.Events -> {
                    if (summaryScroll.canScrollForward) {
                        scope.launch { summaryScroll.scrollBy(stepPx) }
                    } else {
                        focus = DiagnosticsFocus.Show
                    }
                }
                DiagnosticsFocus.Show -> focus = DiagnosticsFocus.Send
                DiagnosticsFocus.Send -> Unit
            }
        },
        onClick = {
            when (focus) {
                DiagnosticsFocus.Events -> focus = DiagnosticsFocus.Show
                DiagnosticsFocus.Show -> showReport = true
                DiagnosticsFocus.Send -> if (!sending) onSend()
            }
        },
        onBack = onClose,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(colors.background),
        ) {
            LightTopBar(
                leftButton =
                    LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = onClose,
                    ),
                center = LightTopBarCenter.Text("Diagnostics"),
            )
            FocusRow(
                focused = focus == DiagnosticsFocus.Events,
                onClick = { focus = DiagnosticsFocus.Events },
                modifier = Modifier.weight(1f),
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(summaryScroll),
                ) {
                    LightText("v$versionName ($versionCode)", LightTextVariant.Copy)
                    LightText("endpoint $endpointHost", LightTextVariant.Superfine)
                    LightText(
                        text = "buffer $eventCount / $DIAGNOSTICS_BUFFER_CAPACITY · newest 20 below",
                        variant = LightTextVariant.Superfine,
                    )
                    if (details != null) {
                        LightText(details, LightTextVariant.Superfine)
                    } else {
                        HintLine("checking wheel and microphone…")
                    }
                    SectionLabel("Events")
                    LightText(
                        text = if (eventLines.isEmpty()) "no events recorded yet" else eventLines.joinToString("\n"),
                        variant = LightTextVariant.Superfine,
                        monospace = true,
                    )
                }
            }
            feedback?.let { HintLine(it) }
            RuleLine()
            FocusRow(
                focused = focus == DiagnosticsFocus.Show,
                onClick = { showReport = true },
            ) {
                LightText("Show", LightTextVariant.Copy)
                LightText("full buffer, scrollable", LightTextVariant.Superfine)
            }
            FocusRow(
                focused = focus == DiagnosticsFocus.Send,
                enabled = !sending,
                onClick = { if (!sending) onSend() },
            ) {
                LightText(
                    text = if (sending) "Sending…" else "Send to Hermes",
                    variant = LightTextVariant.Copy,
                )
                LightText(
                    text = if (sending) "wait for the previous send" else "one turn · nothing sends automatically",
                    variant = LightTextVariant.Superfine,
                )
            }
        }
    }
}
