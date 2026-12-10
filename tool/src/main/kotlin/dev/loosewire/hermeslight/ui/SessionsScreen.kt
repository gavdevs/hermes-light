package dev.loosewire.hermeslight.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.thelightphone.sdk.ui.lightTapAndLongPress
import com.thelightphone.sdk.ui.verticalGridUnitsAsDp
import dev.loosewire.hermeslight.ChatOrderClick
import dev.loosewire.hermeslight.ChatOrderDraft
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.HintLine
import dev.loosewire.hermeslight.ui.common.StatusLine
import dev.loosewire.hermeslight.ui.common.WheelScroll
import dev.loosewire.hermeslight.ui.common.rememberTopListState
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filter

private const val PAGING_THROTTLE_MS = 250L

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
    val stops = remember(rows) { chatsFocusStops(rows) }
    var searching by remember(state.profileId) { mutableStateOf(false) }
    var displayedQuery by remember(state.profileId) { mutableStateOf(state.query) }
    var visibleKey by remember(state.profileId) { mutableStateOf<String?>(null) }
    var visibleOffset by remember(state.profileId) { mutableIntStateOf(0) }
    var focus by remember(state.profileId, entryRevision) { mutableStateOf<ChatsFocusStop>(ChatsFocusStop.Search) }
    var focusKey by remember(state.profileId, entryRevision) { mutableStateOf<String?>(null) }
    var initialApplied by remember(state.profileId, entryRevision) { mutableStateOf(false) }
    var lastPagingAt by remember(state.profileId) { mutableStateOf(0L) }

    var orderDraft by remember(state.profileId) { mutableStateOf<ChatOrderDraft?>(null) }
    val ordering = orderDraft != null
    // The agent a new chat belongs to: set by focusing or tapping a header, kept for this visit.
    var agentInContext by remember(state.profileId, entryRevision) { mutableStateOf<String?>(null) }
    var orderSaved by remember(state.profileId) { mutableStateOf(false) }

    val visibleChatCount = state.bots.sumOf { it.chats.size }
    val nestedContentPadding =
        PaddingValues(
            start = 1.7f.gridUnitsAsDp(),
            end = 1f.gridUnitsAsDp(),
            top = 0.45f.verticalGridUnitsAsDp(),
            bottom = 0.45f.verticalGridUnitsAsDp(),
        )

    fun stopKey(stop: ChatsFocusStop): String =
        when (stop) {
            ChatsFocusStop.Search -> "search"
            ChatsFocusStop.NewChat -> "new-chat"
            is ChatsFocusStop.Bot -> rows.getOrNull(stop.row)?.key() ?: "row:${stop.row}"
        }

    fun botAt(stop: ChatsFocusStop): String? =
        (stop as? ChatsFocusStop.Bot)
            ?.let { rows.getOrNull(it.row) }
            ?.bot
            ?.profile
            ?.takeIf { it.isNotBlank() }

    fun agentLabel(profile: String): String = state.bots.firstOrNull { it.profile == profile }?.name ?: profile

    fun moveFocus(stop: ChatsFocusStop) {
        focus = stop
        focusKey = stopKey(stop)
        // Remembering the agent is what makes New chat land somewhere specific instead of defaulting.
        botAt(stop)?.let { agentInContext = it }
    }

    fun stopIndex(stop: ChatsFocusStop): Int = stops.indexOf(stop).takeIf { it >= 0 } ?: 0

    fun back() {
        if (state.query.isNotEmpty()) actions.onQueryChange("") else actions.onBack()
    }

    fun enterOrderMode() {
        orderSaved = false
        orderDraft = ChatOrderDraft(state.bots.map { it.profile })
    }

    fun cancelOrderMode() {
        // Every drop has already been saved, so leaving the mode discards nothing.
        orderDraft = null
        orderSaved = false
    }

    fun dropOrLift() {
        when (val click = orderDraft?.click() ?: return) {
            is ChatOrderClick.Lifted -> orderDraft = click.draft
            is ChatOrderClick.Dropped -> {
                actions.onSaveBotOrder(click.order)
                // Stay in the mode on the order just saved: ordering several agents is one visit.
                orderDraft = (orderDraft ?: return).afterDrop()
                orderSaved = true
            }
        }
    }

    fun moveOrderFocus(index: Int) {
        orderDraft = orderDraft?.focusOn(index)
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
        if (!initialApplied) {
            moveFocus(stops.first())
            if (rows.isNotEmpty()) listState.scrollToItem(0, 0)
            initialApplied = true
        }
        val visible = rows.indexOfFirst { it.key() == visibleKey }
        if (clearing && visible >= 0) {
            moveFocus(ChatsFocusStop.Bot(visible))
            listState.scrollToItem(visible, visibleOffset)
        } else {
            val retained = stops.indexOfFirst { stopKey(it) == focusKey }
            moveFocus(stops[if (retained >= 0) retained else stopIndex(focus).coerceIn(0, stops.lastIndex)])
        }
    }

    LaunchedEffect(focus, initialApplied, searching, state.action, ordering) {
        val botRow = (focus as? ChatsFocusStop.Bot)?.row
        if (initialApplied && !searching && !ordering && state.action == null && botRow != null &&
            listState.layoutInfo.visibleItemsInfo.none { it.index == botRow }
        ) {
            listState.animateScrollToItem(botRow)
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
        val draft = orderDraft ?: return
        WheelScroll(
            onUp = { orderDraft = orderDraft?.up() },
            onDown = { orderDraft = orderDraft?.down() },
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
                            text = "DONE",
                            onClick = ::cancelOrderMode,
                        ),
                    modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
                )
                StatusLine(status = state.status)
                HintLine(
                    when {
                        draft.lifted -> "wheel moves · click drops · stays open"
                        orderSaved -> "saved · click another bot to keep reordering"
                        else -> "click a bot to lift it · wheel moves · click drops"
                    },
                )
                LazyColumn(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                ) {
                    itemsIndexed(items = draft.order, key = { _, profile -> profile }) { index, profile ->
                        val bot = state.bots.firstOrNull { it.profile == profile } ?: return@itemsIndexed
                        FocusRow(
                            focused = draft.focus == index,
                            onClick = {
                                moveOrderFocus(index)
                                dropOrLift()
                            },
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
                                        if (draft.lifted && draft.focus == index) append(" · moving")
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
        onUp = {
            val index = stopIndex(focus)
            if (index > 0) moveFocus(stops[index - 1])
        },
        onDown = {
            // Passing a bot's last loaded chat (or a header with no chats) pages that bot in place.
            val pagingBot = (focus as? ChatsFocusStop.Bot)?.row?.let { currentState.bots.pagingBotAt(it) }
            val index = stopIndex(focus)
            when {
                pagingBot != null -> requestPage(pagingBot)
                index < stops.lastIndex -> moveFocus(stops[index + 1])
                else -> Unit
            }
        },
        onClick = {
            val botRow = (focus as? ChatsFocusStop.Bot)?.let { rows.getOrNull(it.row) }
            when (focus.action(rows)) {
                ChatsRowAction.Search -> searching = true
                ChatsRowAction.NewChat -> if (!state.creating) actions.onNewSession(agentInContext)
                ChatsRowAction.ToggleBot -> botRow?.let { actions.onToggleBot(it.bot.profile) }
                ChatsRowAction.OpenChat -> (botRow as? ChatRow.Chat)?.let { actions.onOpenSession(it.chat.id) }
                ChatsRowAction.None -> Unit
            }
        },
        onBack = ::back,
        onLongBack = actions.onLongBack,
        onHoldStart = {
            ((focus as? ChatsFocusStop.Bot)?.let { rows.getOrNull(it.row) } as? ChatRow.Chat)
                ?.let { actions.onShowActions(it.chat.id) }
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
                            else -> "Chats"
                        },
                    ),
                rightButton =
                    LightBarButton.Text(
                        text = "ORDER",
                        onClick = ::enterOrderMode,
                    ),
                modifier = Modifier.padding(bottom = 0.4f.verticalGridUnitsAsDp()),
            )
            StatusLine(status = state.status)
            state.actionError?.let { HintLine(it) }

            FocusRow(
                focused = focus == ChatsFocusStop.Search,
                onClick = { searching = true },
            ) {
                LightText(
                    text = "Search chats",
                    variant = LightTextVariant.Copy,
                    maxLines = 1,
                )
            }

            FocusRow(
                focused = focus == ChatsFocusStop.NewChat,
                enabled = !state.creating,
                onClick = { if (!state.creating) actions.onNewSession(agentInContext) },
            ) {
                LightText(
                    text =
                        when {
                            state.creating -> "creating chat…"
                            agentInContext != null -> "New chat in ${agentLabel(agentInContext!!)}"
                            else -> "New chat"
                        },
                    variant = LightTextVariant.Copy,
                    maxLines = 1,
                )
            }

            when {
                state.loading && rows.isEmpty() -> HintLine("loading chats…")
                state.query.isNotEmpty() && rows.isEmpty() -> HintLine("no chats match")
                state.loadError != null -> HintLine(state.loadError)
                rows.isEmpty() -> HintLine("No chats yet · turn down for New chat")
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
                                focused = focus == ChatsFocusStop.Bot(index),
                                onClick = {
                                    row.bot.profile
                                        .takeIf { it.isNotBlank() }
                                        ?.let { agentInContext = it }
                                    actions.onToggleBot(row.bot.profile)
                                },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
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
                                    // The agent's own add control: a chat lands on THIS agent, never on
                                    // whatever the default profile happens to be. The header's click
                                    // still only toggles, so the two gestures cannot fight.
                                    LightIcon(
                                        icon = LightIcons.ADD,
                                        modifier =
                                            Modifier
                                                .padding(start = 0.6f.gridUnitsAsDp())
                                                .size(1.2f.gridUnitsAsDp())
                                                .lightClickable {
                                                    val target = row.bot.profile.takeIf { it.isNotBlank() }
                                                    agentInContext = target
                                                    if (!state.creating) actions.onNewSession(target)
                                                },
                                        contentDescription = "New chat in ${row.bot.name}",
                                    )
                                }
                            }

                        is ChatRow.Chat -> {
                            val selected = row.chat.id == state.selectedSessionId
                            FocusRow(
                                focused = focus == ChatsFocusStop.Bot(index),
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
            }

            if (state.loading && rows.isNotEmpty()) {
                HintLine(if (state.query.isNotEmpty()) "searching…" else "loading chats…")
            } else if (rows.isNotEmpty() && state.bots.none { it.hasMore }) {
                HintLine("end of chats")
            }
        }
    }
}
