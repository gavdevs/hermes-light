package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp
import dev.loosewire.hermeslight.hw.WheelTurnSensitivity
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.RuleLine
import dev.loosewire.hermeslight.ui.common.StatusLine
import dev.loosewire.hermeslight.ui.common.WheelScroll

/**
 * Counts are last-known values from the encrypted profile. Unknown counts are omitted, never
 * replaced with invented zeros or temporary "unavailable" labels during a refresh.
 * [recentSessions] is the app-wide recent snapshot, independent of the selected bot, newest first.
 */
data class MenuUi(
    val status: StatusLineModel = StatusLineModel(""),
    /** A failed refresh is reported separately without hiding last-known counts. */
    val error: String? = null,
    val model: String = "",
    val sessionCount: Int? = null,
    val botCount: Int? = null,
    val cronCount: Int? = null,
    val providerCount: Int = 0,
    val diagnosticCount: Int = 0,
    val recentSessions: List<SessionRowUi> = emptyList(),
    val version: String = "",
    val cronSummary: String = "Cron is scheduled and managed in the Hermes desktop dashboard.",
)

data class MenuActions(
    val onSessions: () -> Unit = {},
    val onBots: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onOpenSession: (String) -> Unit = {},
    val onBack: () -> Unit = {},
    val onReconnect: () -> Unit = {},
)

private const val DESTINATION_ROWS = 6

private enum class MenuExpansion { Cron, About }

/**
 * Menu destinations and expandable facts about this install. Reconnect remains available even
 * when sign-in was rejected; it never requires editing the saved connection.
 */
@Composable
fun MenuScreen(
    state: MenuUi,
    actions: MenuActions,
) {
    val colors = LightThemeTokens.colors
    val listState = rememberLazyListState()
    // No recent-session list here: Back returns to Home and Sessions is one action away, so the menu
    // stays a set of destinations only (owner direction).
    val lastRow = DESTINATION_ROWS - 1
    var focusRow by remember { mutableIntStateOf(0) }
    var expansion by remember { mutableStateOf<MenuExpansion?>(null) }

    LaunchedEffect(lastRow) { focusRow = focusRow.coerceIn(0, lastRow) }

    LaunchedEffect(focusRow, expansion) {
        listState.animateScrollToItem(focusRow)
    }

    val sessionsText = countText(state.sessionCount, "session")
    val botsText = countText(state.botCount, "bot")
    val jobsText = countText(state.cronCount, "job")
    val statusCounts = menuDetail(sessionsText, botsText)

    WheelScroll(
        turnSensitivity = WheelTurnSensitivity.Deliberate,
        onUp = { focusRow = wheelRowBefore(focusRow) },
        onDown = { focusRow = wheelRowAfter(focusRow, lastRow) },
        onClick = {
            when {
                focusRow == 0 -> actions.onSessions()
                focusRow == 1 -> actions.onBots()
                focusRow == 2 -> expansion = expansion.toggle(MenuExpansion.Cron)
                focusRow == 3 -> actions.onSettings()
                focusRow == 4 -> expansion = expansion.toggle(MenuExpansion.About)
                focusRow == 5 -> actions.onReconnect()
                else -> Unit
            }
        },
        onBack = actions.onBack,
        onLongBack = actions.onSettings,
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
                        onClick = actions.onBack,
                    ),
                center = LightTopBarCenter.Text("Menu"),
                modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
            )
            StatusLine(status = state.status)

            Column(modifier = Modifier.padding(horizontal = 1f.gridUnitsAsDp(), vertical = 0.2f.verticalGridUnitsAsDp())) {
                if (state.model.isNotBlank()) {
                    LightText(
                        text = state.model,
                        variant = LightTextVariant.Copy,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (statusCounts.isNotEmpty()) {
                    LightText(
                        text = statusCounts,
                        variant = LightTextVariant.Superfine,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            state.error?.let { HintLine(it) }
            RuleLine()

            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
            ) {
                item(key = "menu-sessions") {
                    MenuRow(
                        focused = focusRow == 0,
                        title = "Sessions",
                        detail = menuDetail(sessionsText, "every bot"),
                        onClick = actions.onSessions,
                    )
                }
                item(key = "menu-bots") {
                    MenuRow(
                        focused = focusRow == 1,
                        title = "Bots",
                        detail = menuDetail(botsText, "profiles and session counts"),
                        onClick = actions.onBots,
                    )
                }
                item(key = "menu-cron") {
                    Column {
                        MenuRow(
                            focused = focusRow == 2,
                            title = "Cron",
                            detail =
                                if (expansion == MenuExpansion.Cron) {
                                    menuDetail(jobsText, "click to hide")
                                } else {
                                    menuDetail(jobsText, "click for details")
                                },
                            onClick = { expansion = expansion.toggle(MenuExpansion.Cron) },
                        )
                        if (expansion == MenuExpansion.Cron) {
                            HintLine(cronDetail(state))
                        }
                    }
                }
                item(key = "menu-settings") {
                    MenuRow(
                        focused = focusRow == 3,
                        title = "Settings",
                        detail = "${countText(state.providerCount, "provider")} · startup and connection",
                        onClick = actions.onSettings,
                    )
                }
                item(key = "menu-about") {
                    Column {
                        MenuRow(
                            focused = focusRow == 4,
                            title = "About",
                            detail =
                                if (expansion == MenuExpansion.About) {
                                    "${countText(state.diagnosticCount, "event")} · v${state.version} · click to hide"
                                } else {
                                    "${countText(state.diagnosticCount, "event")} · v${state.version} · click for details"
                                },
                            onClick = { expansion = expansion.toggle(MenuExpansion.About) },
                        )
                        if (expansion == MenuExpansion.About) {
                            HintLine("Hermes Light ${state.version} — a wheel-first Hermes client for the Light Phone III.")
                            HintLine(
                                "Sessions, streaming, approvals and sends use the Hermes gateway; " +
                                    "the desktop dashboard remains the control room.",
                            )
                        }
                    }
                }
                item(key = "menu-reconnect") {
                    MenuRow(
                        focused = focusRow == 5,
                        title = "Reconnect",
                        detail = "Retry the saved dashboard connection",
                        onClick = actions.onReconnect,
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuRow(
    focused: Boolean,
    title: String,
    detail: String,
    onClick: () -> Unit,
) {
    FocusRow(focused = focused, onClick = onClick) {
        LightText(
            text = title,
            variant = LightTextVariant.Copy,
            maxLines = 1,
        )
        LightText(
            text = detail,
            variant = LightTextVariant.Superfine,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun MenuExpansion?.toggle(target: MenuExpansion): MenuExpansion? = if (this == target) null else target

private fun menuDetail(
    count: String,
    detail: String,
): String =
    when {
        count.isEmpty() -> detail
        detail.isEmpty() -> count
        else -> "$count · $detail"
    }

internal fun countText(
    count: Int?,
    noun: String,
): String =
    when {
        count == null -> ""
        count == 1 -> "1 $noun"
        else -> "$count ${noun}s"
    }

private fun cronDetail(state: MenuUi): String {
    val facts =
        when (val jobs = state.cronCount) {
            null -> ""
            0 -> "No jobs scheduled."
            1 -> "1 job scheduled."
            else -> "$jobs jobs scheduled."
        }
    return listOf(facts, state.cronSummary.trim())
        .filter { it.isNotEmpty() }
        .joinToString(" ")
}
