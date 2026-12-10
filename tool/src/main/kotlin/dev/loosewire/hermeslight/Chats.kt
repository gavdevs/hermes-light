package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionSummary

/** One bot header and the chats nested under it, already ordered and filtered for display. */
internal data class ChatBotGroup(
    val profile: String,
    val name: String,
    val chats: List<SessionSummary>,
    val collapsed: Boolean,
    val hasMore: Boolean,
)

/**
 * Saved bot order first, then any dashboard profile the saved order has never seen, in dashboard
 * order. A stale saved name matches nothing and therefore draws nothing; it never hides a bot.
 */
internal fun mergeBotOrder(
    saved: List<String>,
    dashboard: List<String>,
): List<String> {
    val known = dashboard.toSet()
    val merged = LinkedHashSet<String>()
    saved.forEach { key -> if (key in known) merged.add(key) }
    dashboard.forEach { key -> merged.add(key) }
    return merged.toList()
}

/** Lift [from] out and drop it at [to], clamped to the list. The order function owns no state. */
internal fun moveChatBot(
    order: List<String>,
    from: Int,
    to: Int,
): List<String> {
    if (order.isEmpty()) return order
    val source = from.coerceIn(0, order.lastIndex)
    val target = to.coerceIn(0, order.lastIndex)
    if (source == target) return order
    return order.toMutableList().apply { add(target, removeAt(source)) }
}

/** The transient order-mode list. Nothing is persisted until the owner drops the lifted bot. */
internal data class ChatOrderDraft(
    val order: List<String>,
    val focus: Int = 0,
    val lifted: Boolean = false,
) {
    /** Touch or wheel focus; a lifted bot follows the tapped row so a tap drops it there. */
    fun focusOn(index: Int): ChatOrderDraft {
        if (order.isEmpty()) return this
        val target = index.coerceIn(0, order.lastIndex)
        return if (lifted && target != focus) {
            copy(order = moveChatBot(order, focus, target), focus = target)
        } else {
            copy(focus = target)
        }
    }

    fun up(): ChatOrderDraft =
        when {
            order.isEmpty() || focus <= 0 -> this
            lifted -> copy(order = moveChatBot(order, focus, focus - 1), focus = focus - 1)
            else -> copy(focus = focus - 1)
        }

    fun down(): ChatOrderDraft =
        when {
            order.isEmpty() || focus >= order.lastIndex -> this
            lifted -> copy(order = moveChatBot(order, focus, focus + 1), focus = focus + 1)
            else -> copy(focus = focus + 1)
        }

    /** A click lifts the focused bot; a second click drops it and yields the order to save. */
    fun click(): ChatOrderClick = if (lifted) ChatOrderClick.Dropped(order) else ChatOrderClick.Lifted(copy(lifted = true))

    /**
     * After a drop the mode stays open on the order just saved, so one visit can move several
     * agents: the draft keeps the order and the focus and only loses the lift.
     */
    fun afterDrop(): ChatOrderDraft = copy(lifted = false)
}

internal sealed interface ChatOrderClick {
    data class Lifted(
        val draft: ChatOrderDraft,
    ) : ChatOrderClick

    data class Dropped(
        val order: List<String>,
    ) : ChatOrderClick
}

/** A row titled exactly `Bot Chat` is the bot's own placeholder, never a listed conversation. */
internal fun SessionSummary.isBotChatPlaceholder(): Boolean = (rawTitle ?: title) == BOT_CHAT_TITLE

/**
 * The Chats list: bot headers in the phone's saved order with their chats nested beneath.
 *
 * Aggregate mode draws every dashboard profile, even one with no chats. The single-profile
 * fallback draws exactly one header and never claims to know the other bots. During a search only
 * bots with matching chats are drawn.
 */
internal fun AppState.chatBotGroups(): List<ChatBotGroup> {
    val searching = sessionsSearch != null || sessionsQuery.isNotBlank()
    val visible = visibleSessions().filterNot { it.isBotChatPlaceholder() }
    // An allow list, not a deny list: an agent nobody expanded is collapsed, which is the default.
    val expanded = prefs.chatExpandedBots.toSet()
    val selectedKey = selectedBot?.takeIf { it.startsWith("profile:") }?.removePrefix("profile:")
    val names = bots.mapNotNull { bot -> bot.profile?.let { it to bot.name } }.toMap()

    if (sessionsFallback) {
        val key = sessionsFallbackProfile?.takeIf { it.isNotBlank() } ?: selectedKey ?: ""
        val name =
            names[key]
                ?: profileDisplayName(key.takeIf { it.isNotBlank() }, isDefault = key.isBlank())
        return listOf(
            ChatBotGroup(
                profile = key,
                name = name,
                chats = visible.orderedSessions(),
                collapsed = key.isNotEmpty() && key !in expanded,
                hasMore = sessionsHaveMore,
            ),
        )
    }

    val dashboard = bots.mapNotNull { it.profile }
    val ordered = mergeBotOrder(prefs.chatBotOrder, dashboard)
    val extras =
        visible
            .mapNotNull { it.profile?.takeIf { profile -> profile.isNotBlank() && profile !in ordered } }
            .distinct()
    val groups =
        (ordered + extras).map { profile ->
            val chats = visible.filter { it.profile == profile }.orderedSessions()
            val rawLoaded = sessions.count { it.profile == profile }
            val total = sessionsBotTotals[profile]
            ChatBotGroup(
                profile = profile,
                name = names[profile] ?: profileDisplayName(profile),
                chats = chats,
                collapsed = profile !in expanded,
                hasMore = !searching && total != null && total > rawLoaded,
            )
        }
    return if (searching) groups.filter { it.chats.isNotEmpty() } else groups
}

/** Visible chat total for the search header; placeholders never inflate it. */
internal fun AppState.chatTotalCount(): Int = sessionsSearch?.total ?: visibleSessions().count { !it.isBotChatPlaceholder() }
