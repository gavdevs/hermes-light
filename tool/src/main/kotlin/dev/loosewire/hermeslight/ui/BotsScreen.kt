package dev.loosewire.hermeslight.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import com.thelightphone.sdk.ui.lightTapAndLongPress
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.StatusLine
import dev.loosewire.hermeslight.ui.common.WheelScroll
import dev.loosewire.hermeslight.ui.common.rememberTopListState

private const val RETRY_THROTTLE_MS = 250L
internal val IGNORE_BOT_HOLD: () -> Unit = {}

/**
 * Bots/profiles with honest loading and retry. Bot Chat failures stay on the actionable bot row;
 * roster failures keep a focusable retry row for wheel-only use.
 */
@Composable
fun BotsScreen(
    state: BotsUi,
    actions: BotsActions,
    entryRevision: Int = 0,
) {
    val colors = LightThemeTokens.colors
    val listState = rememberTopListState(state.profileId, entryRevision)
    val currentState by rememberUpdatedState(state)
    val currentActions by rememberUpdatedState(actions)
    val retryIndex = state.bots.size
    val showRetry = state.loadError != null || (!state.loading && state.bots.isEmpty())
    var focusRow by remember(state.profileId, entryRevision) { mutableIntStateOf(0) }
    var initialApplied by remember(state.profileId, entryRevision) { mutableStateOf(false) }
    var lastRetryAt by remember(state.profileId) { mutableStateOf(0L) }

    fun retry() {
        val now = SystemClock.elapsedRealtime()
        if (!currentState.loading && now - lastRetryAt > RETRY_THROTTLE_MS) {
            lastRetryAt = now
            currentActions.onLoadBots()
        }
    }

    LaunchedEffect(state.profileId, entryRevision, state.bots.size, state.loading, state.loadError) {
        if (!initialApplied && state.bots.isNotEmpty()) {
            focusRow = 0
            listState.scrollToItem(0, 0)
            initialApplied = true
        }
        val maxRow = if (showRetry) state.bots.size else state.bots.lastIndex.coerceAtLeast(0)
        focusRow = focusRow.coerceIn(0, maxRow)
    }

    LaunchedEffect(focusRow, initialApplied, showRetry) {
        val maxRow = if (showRetry) state.bots.size else state.bots.lastIndex.coerceAtLeast(0)
        if (initialApplied && (showRetry || state.bots.isNotEmpty()) && focusRow in 0..maxRow &&
            listState.layoutInfo.visibleItemsInfo.none { it.index == focusRow }
        ) {
            listState.animateScrollToItem(focusRow)
        }
    }

    WheelScroll(
        onUp = {
            focusRow = wheelRowBefore(focusRow)
        },
        onDown = {
            when {
                focusRow < state.bots.lastIndex -> focusRow = wheelRowAfter(focusRow, state.bots.lastIndex)
                showRetry && focusRow < retryIndex -> focusRow = retryIndex
                else -> Unit
            }
        },
        onClick = {
            val bot = state.bots.getOrNull(focusRow)
            if (bot != null) {
                actions.onOpenBotSessions(bot.id)
            } else if (showRetry) {
                retry()
            }
        },
        // Consume holds without opening a browser or turning release into a tap.
        onHoldStart = IGNORE_BOT_HOLD,
        onBack = actions.onBack,
        onLongBack = actions.onLongBack,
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
                center = LightTopBarCenter.Text("Bots"),
                modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
            )
            StatusLine(status = state.status)

            when {
                state.openingBotId != null ->
                    HintLine("opening ${state.bots.firstOrNull { it.id == state.openingBotId }?.name ?: state.openingBotId}…")
                state.loading && state.bots.isEmpty() -> HintLine("scanning bots…")
                state.loadError != null -> HintLine("Bots failed: ${state.loadError}")
                state.bots.isEmpty() -> HintLine(state.emptyText)
            }

            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
            ) {
                itemsIndexed(items = state.bots, key = { _, bot -> bot.id }) { index, bot ->
                    FocusRow(
                        focused = focusRow == index,
                        modifier =
                            Modifier.lightTapAndLongPress(
                                onTap = { actions.onOpenBotSessions(bot.id) },
                                onLongPress = IGNORE_BOT_HOLD,
                                hapticsEnabled = false,
                            ),
                    ) {
                        LightText(
                            text = bot.name.ifBlank { bot.id },
                            variant = LightTextVariant.Copy,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val detail = bot.detail.orEmpty()
                        LightText(
                            text = detail,
                            variant = LightTextVariant.Superfine,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        bot.error?.let { error ->
                            LightText(
                                text = "$error — select to retry",
                                variant = LightTextVariant.Superfine,
                            )
                        }
                    }
                }

                if (showRetry) {
                    item(key = "bots-retry-row") {
                        FocusRow(
                            focused = focusRow == retryIndex,
                            onClick = { retry() },
                        ) {
                            LightText(
                                text = if (state.loadError == null) "Scan again" else "Retry profiles",
                                variant = LightTextVariant.Copy,
                            )
                            LightText(
                                text = state.loadError ?: "ask the dashboard for bot profiles",
                                variant = LightTextVariant.Superfine,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
