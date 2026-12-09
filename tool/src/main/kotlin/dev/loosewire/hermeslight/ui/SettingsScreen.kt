package dev.loosewire.hermeslight.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.StartupMode
import dev.loosewire.hermeslight.hw.WheelTurnSensitivity
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.FramedBlock
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.SectionLabel
import dev.loosewire.hermeslight.ui.common.WheelScroll

/**
 * Settings keeps the connection facts editable through the existing Setup screen and owns the
 * startup preference. The bot picker is inline so choosing a landing bot never leaves Settings.
 */
data class SettingsUi(
    val endpointHost: String = "",
    val profile: String = "",
    val tokenPresent: Boolean = false,
    val prefs: Prefs = Prefs(),
    val bots: List<BotRowUi> = emptyList(),
    val botsLoading: Boolean = false,
    val error: String? = null,
    val version: String = "",
    val usage: UsageUi = UsageUi(),
)

data class SettingsActions(
    val onEditConnection: () -> Unit = {},
    val onStartup: (StartupMode, String?) -> Unit = { _, _ -> },
    val onLoadBots: () -> Unit = {},
    val onRefreshUsage: () -> Unit = {},
    val onBack: () -> Unit = {},
)

/** Fixed declaration order, independent of the persisted enum's own order. */
private val STARTUP_MODES =
    listOf(
        StartupMode.NewSession,
        StartupMode.BotProfileSession,
        StartupMode.LastUsedSession,
        StartupMode.SessionsList,
    )

private const val FIRST_MODE_ROW = 1
private val BOT_MODE_ROW = FIRST_MODE_ROW + STARTUP_MODES.indexOf(StartupMode.BotProfileSession)
private val FIRST_PICKER_ROW = BOT_MODE_ROW + 1

private sealed interface SettingsRow {
    val key: String

    data object Connection : SettingsRow {
        override val key = "settings-connection"
    }

    data class Mode(
        val mode: StartupMode,
    ) : SettingsRow {
        override val key = "settings-mode-${mode.value}"
    }

    data class Bot(
        val bot: BotRowUi,
    ) : SettingsRow {
        override val key = "settings-bot-${bot.id}"
    }

    data class Retry(
        val error: String?,
    ) : SettingsRow {
        override val key = "settings-bots-retry"
    }

    data object Usage : SettingsRow {
        override val key = "settings-usage"
    }

    data object RefreshUsage : SettingsRow {
        override val key = "settings-usage-refresh"
    }
}

private fun settingsRows(
    pickerOpen: Boolean,
    bots: List<BotRowUi>,
    botsLoading: Boolean,
    error: String?,
): List<SettingsRow> =
    buildList {
        add(SettingsRow.Connection)
        STARTUP_MODES.forEach { mode ->
            add(SettingsRow.Mode(mode))
            if (pickerOpen && mode == StartupMode.BotProfileSession) {
                bots.forEach { add(SettingsRow.Bot(it)) }
                when {
                    error != null -> add(SettingsRow.Retry(error))
                    !botsLoading && bots.isEmpty() -> add(SettingsRow.Retry(null))
                }
            }
        }
        add(SettingsRow.Usage)
        add(SettingsRow.RefreshUsage)
    }

/**
 * Settings: one connection summary that opens Setup, the four startup destinations with the active
 * one marked in words, an inline bot-profile picker for [StartupMode.BotProfileSession], and app
 * info. Every actionable row is a [FocusRow], so the wheel, touch and a rotary click all reach it.
 */
@Composable
fun SettingsScreen(
    state: SettingsUi,
    actions: SettingsActions,
) {
    val colors = LightThemeTokens.colors
    val listState = rememberLazyListState()
    var focusRow by remember { mutableIntStateOf(0) }
    var pickerOpen by remember { mutableStateOf(false) }
    val loadError = state.error
    val rows =
        remember(pickerOpen, state.bots, state.botsLoading, loadError) {
            settingsRows(pickerOpen, state.bots, state.botsLoading, loadError)
        }
    val modeDetails =
        remember(state.prefs.startupMode, state.prefs.startupBotProfile, state.bots) {
            STARTUP_MODES.associateWith { startupModeDetail(it, state.prefs, state.bots) }
        }
    val botDetails =
        remember(state.prefs.startupBotProfile, state.bots) {
            state.bots.associateWith { botChoiceDetail(it, state.prefs) }
        }
    val connectionText =
        remember(state.profile, state.tokenPresent) {
            connectionDetail(state.profile, state.tokenPresent)
        }
    val pickerLoading = pickerOpen && state.botsLoading && state.bots.isEmpty()
    val pickerEmpty = pickerOpen && !state.botsLoading && state.bots.isEmpty() && loadError == null

    fun closePickerToBotMode() {
        pickerOpen = false
        focusRow = BOT_MODE_ROW
    }

    fun back() {
        if (pickerOpen) {
            pickerOpen = false
            if (focusRow >= FIRST_PICKER_ROW) focusRow = BOT_MODE_ROW
        } else {
            actions.onBack()
        }
    }

    fun activate(row: SettingsRow?) {
        when (row) {
            SettingsRow.Connection -> actions.onEditConnection()
            is SettingsRow.Mode ->
                when (row.mode) {
                    StartupMode.BotProfileSession -> {
                        pickerOpen = true
                        actions.onLoadBots()
                    }

                    else -> {
                        focusRow = FIRST_MODE_ROW + STARTUP_MODES.indexOf(row.mode)
                        pickerOpen = false
                        actions.onStartup(row.mode, null)
                    }
                }

            is SettingsRow.Bot -> {
                actions.onStartup(StartupMode.BotProfileSession, rawBotProfileName(row.bot))
                closePickerToBotMode()
            }

            is SettingsRow.Retry -> actions.onLoadBots()
            SettingsRow.Usage -> Unit
            SettingsRow.RefreshUsage -> actions.onRefreshUsage()
            null -> Unit
        }
    }

    LaunchedEffect(rows.size) {
        focusRow = focusRow.coerceIn(0, rows.lastIndex)
    }

    LaunchedEffect(focusRow, rows.size) {
        if (focusRow in rows.indices) {
            listState.animateScrollToItem(focusRow)
        }
    }

    WheelScroll(
        turnSensitivity = WheelTurnSensitivity.Deliberate,
        onUp = { focusRow = wheelRowBefore(focusRow) },
        onDown = { focusRow = wheelRowAfter(focusRow, rows.lastIndex) },
        onClick = { activate(rows.getOrNull(focusRow)) },
        onBack = { back() },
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
                        onClick = { back() },
                    ),
                center = LightTopBarCenter.Text("Settings"),
                modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
            )
            if (!pickerOpen) state.error?.let { HintLine(it) }

            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
            ) {
                itemsIndexed(items = rows, key = { _, row -> row.key }) { index, row ->
                    val focused = focusRow == index
                    when (row) {
                        SettingsRow.Connection ->
                            Column {
                                SectionLabel("Connection")
                                FramedBlock(
                                    borderColor = colors.contentSecondary,
                                    modifier = Modifier.padding(horizontal = 0.8f.gridUnitsAsDp()),
                                ) {
                                    FocusRow(
                                        focused = focused,
                                        onClick = { actions.onEditConnection() },
                                    ) {
                                        LightText(
                                            text = "Edit connection",
                                            variant = LightTextVariant.Copy,
                                            maxLines = 1,
                                        )
                                        LightText(
                                            text = state.endpointHost.ifBlank { "No endpoint configured" },
                                            variant = LightTextVariant.Superfine,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        LightText(
                                            text = connectionText,
                                            variant = LightTextVariant.Superfine,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                        is SettingsRow.Mode ->
                            Column {
                                if (row.mode == STARTUP_MODES.first()) {
                                    SectionLabel("Startup")
                                }
                                FocusRow(
                                    focused = focused,
                                    onClick = {
                                        focusRow = index
                                        activate(row)
                                    },
                                ) {
                                    LightText(
                                        text = row.mode.label,
                                        variant = LightTextVariant.Copy,
                                        maxLines = 1,
                                    )
                                    LightText(
                                        text = modeDetails.getValue(row.mode),
                                        variant = LightTextVariant.Superfine,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (pickerOpen && row.mode == StartupMode.BotProfileSession) {
                                    SectionLabel("Bot profile")
                                    when {
                                        pickerLoading -> HintLine("loading bot profiles…")
                                        pickerEmpty -> HintLine("No bot profiles returned.")
                                        else -> Unit
                                    }
                                }
                            }

                        is SettingsRow.Bot ->
                            FocusRow(
                                focused = focused,
                                onClick = { activate(row) },
                            ) {
                                LightText(
                                    text = row.bot.name.ifBlank { row.bot.id },
                                    variant = LightTextVariant.Copy,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                LightText(
                                    text = botDetails.getValue(row.bot),
                                    variant = LightTextVariant.Superfine,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                        is SettingsRow.Retry ->
                            FocusRow(
                                focused = focused,
                                onClick = { activate(row) },
                            ) {
                                LightText(
                                    text = if (row.error == null) "Scan again" else "Retry bot profiles",
                                    variant = LightTextVariant.Copy,
                                    maxLines = 1,
                                )
                                LightText(
                                    text = row.error ?: "ask the dashboard for bot profiles",
                                    variant = LightTextVariant.Superfine,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                        SettingsRow.Usage ->
                            Column {
                                SectionLabel("Usage")
                                UsageValues(
                                    usage = state.usage,
                                    focused = focused,
                                    now = System.currentTimeMillis(),
                                )
                            }

                        SettingsRow.RefreshUsage ->
                            FocusRow(
                                focused = focused,
                                onClick = actions.onRefreshUsage,
                            ) {
                                LightText(
                                    text = "Refresh usage",
                                    variant = LightTextVariant.Copy,
                                    maxLines = 1,
                                )
                                LightText(
                                    text =
                                        if (state.usage.refreshing) {
                                            "asking the dashboard…"
                                        } else {
                                            "ask the dashboard for current quotas"
                                        },
                                    variant = LightTextVariant.Superfine,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                    }
                }

                item(key = "settings-app") {
                    Column {
                        SectionLabel("App")
                        FramedBlock(
                            borderColor = colors.contentSecondary,
                            modifier =
                                Modifier.padding(
                                    start = 0.8f.gridUnitsAsDp(),
                                    end = 0.8f.gridUnitsAsDp(),
                                    bottom = 1f.verticalGridUnitsAsDp(),
                                ),
                        ) {
                            LightText(
                                text = "Hermes Light",
                                variant = LightTextVariant.Copy,
                            )
                            LightText(
                                text = if (state.version.isBlank()) "Version unavailable" else "Version ${state.version}",
                                variant = LightTextVariant.Superfine,
                                color = colors.contentSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Raw bot profile and credential presence; the endpoint host is the row's preceding line. */
private fun connectionDetail(
    profile: String,
    tokenPresent: Boolean,
): String = "profile ${profile.ifBlank { "none" }} · token ${if (tokenPresent) "present" else "absent"}"

/** The active destination is marked with the word "current", never a glyph or emoji. */
internal fun startupModeDetail(
    mode: StartupMode,
    prefs: Prefs,
    bots: List<BotRowUi>,
): String {
    val detail =
        when (mode) {
            StartupMode.NewSession -> "Starts a fresh session on open"
            StartupMode.BotProfileSession ->
                startupBotName(prefs, bots)?.let { "Opens $it" } ?: "Choose a bot profile"
            StartupMode.LastUsedSession -> "Reopens your last session"
            StartupMode.SessionsList -> "Opens the sessions list"
        }
    return if (prefs.startupMode == mode) "Current · $detail" else detail
}

/**
 * The dashboard's profile key, without the roster's `profile:` display id. That raw name is what
 * [Prefs.startupBotProfile] stores and what the startup route resolves against `GET api/profiles`.
 */
internal fun rawBotProfileName(bot: BotRowUi): String =
    bot.profileId?.trim()?.takeIf { it.isNotEmpty() }
        ?: bot.id
            .removePrefix("profile:")
            .trim()
            .ifEmpty { bot.name.trim() }

/** The chosen bot's display name when the roster is loaded, otherwise the persisted raw name. */
internal fun startupBotName(
    prefs: Prefs,
    bots: List<BotRowUi>,
): String? =
    prefs.startupBotProfile
        ?.takeIf { it.isNotBlank() }
        ?.let { raw ->
            bots.firstOrNull { rawBotProfileName(it) == raw }?.name?.takeIf { it.isNotBlank() } ?: raw
        }

/** Selection compares the stored profile key, not potentially colliding display names. */
internal fun isChosenBot(
    bot: BotRowUi,
    prefs: Prefs,
): Boolean {
    val chosen = prefs.startupBotProfile?.takeIf { it.isNotBlank() } ?: return false
    return chosen == rawBotProfileName(bot)
}

internal fun botChoiceDetail(
    bot: BotRowUi,
    prefs: Prefs,
): String =
    buildString {
        if (bot.source.isNotBlank()) append(bot.source.uppercase())
        if (isChosenBot(bot, prefs)) {
            if (isNotEmpty()) append(" · ")
            append("chosen")
        }
        bot.detail?.takeIf { it.isNotBlank() }?.let {
            if (isNotEmpty()) append(" · ")
            append(it)
        }
    }
