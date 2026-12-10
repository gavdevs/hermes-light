package dev.loosewire.hermeslight.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.snapshotFlow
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
import com.thelightphone.sdk.ui.lightTapAndLongPress
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp
import dev.loosewire.hermeslight.moveChatBot
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.StatusLine
import dev.loosewire.hermeslight.ui.common.WheelScroll
import dev.loosewire.hermeslight.ui.common.rememberTopListState
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filter

private const val PAGING_THROTTLE_MS = 250L

/** Wheel sentinels above the bot/chat list; the bar mirrors the focused one. */
private const val SEARCH_ROW = -2
private const val NEW_CHAT_ROW = -1

/** One focusable row: a bot header or a chat nested under it. Sentinels live outside this list. */
private sealed interface ChatRow {
    val bot: ChatBotUi

    data class Header(
        override val bot: ChatBotUi,
    ) : ChatRow

    data class Chat(
        override val bot: ChatBotUi,
        val chat: SessionRowUi,
    ) : ChatRow
}

private fun List<ChatBotUi>.focusRows(): List<ChatRow> =
    buildList {
        this@focusRows.forEach { bot ->
            add(ChatRow.Header(bot))
            if (!bot.collapsed) bot.chats.forEach { add(ChatRow.Chat(bot, it)) }
        }
    }

private fun ChatRow.key(): String =
    when (this) {
        is ChatRow.Header -> "bot:${bot.profile}"
        is ChatRow.Chat -> "chat:${chat.id}"
    }

/**
 * Chats: one ordered list of bots, each with its chats nested under it. Bot headers and chats are
 * one wheel focus list; a header click toggles its chats, a chat click opens the thread. `ORDER`
 * in the bar enters the phone's explicit order mode, where a click lifts, the wheel moves and a
 * click drops, while Back cancels without saving.
 */
@Composable
fun SessionsScreen(
    state: SessionsUi,
    actions: SessionsActions,
    entryRevision: Int = 0,
) {
    val colors = LightThemeTokens.colors
    val listState = rememberTopListState(state.profileId, entryRevision)
    val currentState by rememberUpdatedState(state)
    val currentActions by rememberUpdatedState(actions)
    val rows = remember(state.bots) { state.bots.focusRows() }
    var searching by remember(state.profileId) { mutableStateOf(false) }
    var displayedQuery by remember(state.profileId) { mutableStateOf(state.query) }
    var visibleKey by remember(state.profileId) { mutableStateOf<String?>(null) }
    var visibleOffset by remember(state.profileId) { mutableIntStateOf(0) }
    var focusRow by remember(state.profileId, entryRevision) { mutableIntStateOf(0) }
    var focusKey by remember(state.profileId, entryRevision) { mutableStateOf<String?>(null) }
    var initialApplied by remember(state.profileId, entryRevision) { mutableStateOf(false) }
    var lastPagingAt by remember(state.profileId) { mutableStateOf(0L) }

    var ordering by remember(state.profileId) { mutableStateOf(false) }
    var orderProfiles by remember(state.profileId) { mutableStateOf<List<String>>(emptyList()) }
    var orderFocus by remember(state.profileId) { mutableIntStateOf(0) }
    var lifted by remember(state.profileId) { mutableStateOf(false) }

    val footerIndex = rows.size
    val visibleChatCount = state.bots.sumOf { it.chats.size }
    val nestedContentPadding =
        PaddingValues(
            start = 1.7f.gridUnitsAsDp(),
            end = 1f.gridUnitsAsDp(),
            top = 0.45f.verticalGridUnitsAsDp(),
            bottom = 0.45f.verticalGridUnitsAsDp(),
        )

    fun moveFocus(index: Int) {
        focusRow = index
        focusKey = rows.getOrNull(index)?.key()
    }

    fun focusedBotProfile(): String? =
        rows
            .getOrNull(focusRow)
            ?.bot
            ?.profile
            ?.takeIf { it.isNotBlank() }

    fun back() {
        if (state.query.isNotEmpty()) actions.onQueryChange("") else actions.onBack()
    }

    fun enterOrderMode() {
        orderProfiles = state.bots.map { it.profile }
        orderFocus = 0
        lifted = false
        ordering = true
    }

    fun cancelOrderMode() {
        ordering = false
        lifted = false
    }

    fun orderUp() {
        when {
            orderFocus <= 0 -> Unit
            lifted -> {
                orderProfiles = moveChatBot(orderProfiles, orderFocus, orderFocus - 1)
                orderFocus--
            }

            else -> orderFocus--
        }
    }

    fun orderDown() {
        when {
            orderFocus >= orderProfiles.lastIndex -> Unit
            lifted -> {
                orderProfiles = moveChatBot(orderProfiles, orderFocus, orderFocus + 1)
                orderFocus++
            }

            else -> orderFocus++
        }
    }

    fun dropOrLift() {
        if (lifted) {
            actions.onSaveBotOrder(orderProfiles)
            ordering = false
            lifted = false
        } else {
            lifted = true
        }
    }

    fun requestPage(botProfile: String) {
        val now = SystemClock.elapsedRealtime()
        if (!currentState.loading && now - lastPagingAt > PAGING_THROTTLE_MS) {
            lastPagingAt = now
            currentActions.onLoadMore(botProfile)
        }
    }

    LaunchedEffect(state.profileId, entryRevision, rows, state.query, searching, state.action) {
        if (searching || state.action != null || ordering) return@LaunchedEffect
        val clearing = displayedQuery.isNotEmpty() && state.query.isEmpty()
        displayedQuery = state.query
        if (!initialApplied && rows.isNotEmpty()) {
            moveFocus(0)
            listState.scrollToItem(0, 0)
            initialApplied = true
        }
        val visible = rows.indexOfFirst { it.key() == visibleKey }
        if (clearing && visible >= 0) {
            moveFocus(visible)
            listState.scrollToItem(visible, visibleOffset)
        } else {
            val retained = rows.indexOfFirst { it.key() == focusKey }
            moveFocus(if (retained >= 0) retained else focusRow.coerceIn(SEARCH_ROW, rows.size))
        }
    }

    LaunchedEffect(focusRow, initialApplied, searching, state.action, ordering) {
        if (initialApplied && !searching && !ordering && state.action == null && focusRow in 0..rows.lastIndex &&
            listState.layoutInfo.visibleItemsInfo.none { it.index == focusRow }
        ) {
            listState.animateScrollToItem(focusRow)
        }
    }

    LaunchedEffect(listState, rows, initialApplied, searching, state.action) {
        if (!initialApplied || searching || state.action != null || rows.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }.filter { !it.third }
            .collect { (index, offset, _) ->
                val row = rows.getOrNull(index.coerceIn(0, rows.lastIndex)) ?: return@collect
                visibleKey = row.key()
                visibleOffset = offset
            }
    }

    val action = state.action
    if (action != null) {
        if (action.mode == SessionActionMode.Rename) {
            SessionTextEditor(
                title = "Rename",
                initial = action.title,
                state = state,
                actions = actions,
                onSave = actions.onRename,
                onBack = actions.onDismissActions,
            )
        } else {
            SessionActionsSheet(state, actions)
        }
        return
    }
    if (searching) {
        SessionTextEditor(
            title = if (state.query.isNotEmpty()) "$visibleChatCount of ${state.totalCount}" else "Search",
            initial = state.query,
            state = state,
            actions = actions,
            onChange = actions.onQueryChange,
            onSave = {
                actions.onQueryChange(it)
                searching = false
            },
            onBack = {
                actions.onQueryChange("")
                searching = false
            },
            search = true,
        )
        return
    }

    if (ordering) {
        WheelScroll(
            onUp = ::orderUp,
            onDown = ::orderDown,
            onClick = ::dropOrLift,
            onBack = ::cancelOrderMode,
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
                            onClick = ::cancelOrderMode,
                        ),
                    center = LightTopBarCenter.Text("Order bots"),
                    rightButton =
                        LightBarButton.Text(
                            text = "CANCEL",
                            onClick = ::cancelOrderMode,
                        ),
                    modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
                )
                StatusLine(status = state.status)
                HintLine(
                    if (lifted) {
                        "wheel moves · click drops · back cancels"
                    } else {
                        "click a bot to lift it · wheel moves · click drops"
                    },
                )
                LazyColumn(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                ) {
                    itemsIndexed(items = orderProfiles, key = { _, profile -> profile }) { index, profile ->
                        val bot = state.bots.firstOrNull { it.profile == profile } ?: return@itemsIndexed
                        FocusRow(
                            focused = orderFocus == index,
                            onClick = ::dropOrLift,
                        ) {
                            LightText(
                                text = "${index + 1}. ${bot.name}",
                                variant = LightTextVariant.Copy,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            LightText(
                                text =
                                    buildString {
                                        append(bot.chatCount)
                                        append(if (bot.chatCount == 1) " chat" else " chats")
                                        if (lifted && orderFocus == index) append(" · moving")
                                    },
                                variant = LightTextVariant.Superfine,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        return
    }

    WheelScroll(
        onUp = { moveFocus(wheelRowBefore(focusRow, firstRow = SEARCH_ROW)) },
        onDown = {
            val last = rows.lastIndex
            when {
                focusRow < last -> moveFocus(wheelRowAfter(focusRow, last))
                focusRow == last -> {
                    val bot = rows.getOrNull(last)?.bot
                    if (bot != null && bot.hasMore) {
                        requestPage(bot.profile)
                    } else {
                        moveFocus(wheelRowAfter(focusRow, footerIndex))
                    }
                }

                else -> Unit
            }
        },
        onClick = {
            when {
                focusRow == SEARCH_ROW -> searching = true
                focusRow == NEW_CHAT_ROW -> if (!state.creating) actions.onNewSession(focusedBotProfile())
                focusRow in 0..rows.lastIndex ->
                    when (val row = rows[focusRow]) {
                        is ChatRow.Header -> actions.onToggleBot(row.bot.profile)
                        is ChatRow.Chat -> actions.onOpenSession(row.chat.id)
                    }

                focusRow == footerIndex -> actions.onOpenBots()
                else -> Unit
            }
        },
        onBack = ::back,
        onLongBack = actions.onLongBack,
        onHoldStart = {
            (rows.getOrNull(focusRow) as? ChatRow.Chat)?.let { actions.onShowActions(it.chat.id) }
        },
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
                        onClick = ::back,
                    ),
                center =
                    LightTopBarCenter.Text(
                        when {
                            state.query.isNotEmpty() -> "$visibleChatCount of ${state.totalCount}"
                            else -> "Chats · ORDER"
                        },
                        onClick = if (state.query.isEmpty()) ::enterOrderMode else null,
                    ),
                rightButton =
                    LightBarButton.Text(
                        text = if (focusRow == SEARCH_ROW) "› SEARCH" else "SEARCH",
                        onClick = { searching = true },
                    ),
                modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
            )
            StatusLine(status = state.status)
            state.actionError?.let { HintLine(it) }

            FocusRow(
                focused = focusRow == NEW_CHAT_ROW,
                enabled = !state.creating,
                onClick = { actions.onNewSession(focusedBotProfile()) },
            ) {
                LightText(
                    text = if (state.creating) "creating chat…" else "New chat",
                    variant = LightTextVariant.Copy,
                    maxLines = 1,
                )
            }

            when {
                state.loading && rows.isEmpty() -> HintLine("loading chats…")
                state.query.isNotEmpty() && rows.isEmpty() -> HintLine("no chats match")
                state.loadError != null -> HintLine(state.loadError)
                rows.isEmpty() -> HintLine("No chats yet · turn up for New chat")
            }

            LazyColumn(
                state = listState,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
            ) {
                itemsIndexed(items = rows, key = { _, row -> row.key() }) { index, row ->
                    when (row) {
                        is ChatRow.Header ->
                            FocusRow(
                                focused = focusRow == index,
                                onClick = { actions.onToggleBot(row.bot.profile) },
                            ) {
                                LightText(
                                    text = row.bot.name,
                                    variant = LightTextVariant.Copy,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                LightText(
                                    text =
                                        buildString {
                                            append(row.bot.chatCount)
                                            append(if (row.bot.chatCount == 1) " chat" else " chats")
                                            if (row.bot.collapsed) append(" · collapsed")
                                        },
                                    variant = LightTextVariant.Superfine,
                                    maxLines = 1,
                                )
                            }

                        is ChatRow.Chat -> {
                            val selected = row.chat.id == state.selectedSessionId
                            FocusRow(
                                focused = focusRow == index,
                                contentPadding = nestedContentPadding,
                                modifier =
                                    Modifier.lightTapAndLongPress(
                                        onTap = { actions.onOpenSession(row.chat.id) },
                                        onLongPress = { actions.onShowActions(row.chat.id) },
                                        onLongClickLabel = "Rename or delete",
                                    ),
                            ) {
                                LightText(
                                    text = row.chat.title.ifBlank { "Untitled chat" },
                                    variant = LightTextVariant.Copy,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val detail =
                                    buildString {
                                        append(row.chat.source.uppercase())
                                        append(" · ")
                                        append(row.chat.age)
                                        if (row.chat.live) append(" · ● live")
                                        if (selected) append(" · current")
                                        row.chat.detail
                                            ?.takeIf { it.isNotBlank() }
                                            ?.let { append(" · ").append(it) }
                                    }
                                LightText(
                                    text = detail,
                                    variant = LightTextVariant.Superfine,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                item(key = "chats-bots-footer") {
                    FocusRow(
                        focused = focusRow == footerIndex,
                        onClick = actions.onOpenBots,
                    ) {
                        LightText(
                            text = "Bots",
                            variant = LightTextVariant.Copy,
                        )
                        LightText(
                            text = "profiles and chat counts",
                            variant = LightTextVariant.Superfine,
                        )
                    }
                }
            }

            if (state.loading && rows.isNotEmpty()) {
                HintLine(if (state.query.isNotEmpty()) "searching…" else "loading chats…")
            } else if (rows.isNotEmpty() && state.bots.none { it.hasMore }) {
                HintLine("end of chats")
            }
        }
    }
}
