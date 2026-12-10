package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.SessionSummary
import dev.loosewire.hermeslight.ui.ChatBotUi
import dev.loosewire.hermeslight.ui.ChatsFocusStop
import dev.loosewire.hermeslight.ui.ChatsRowAction
import dev.loosewire.hermeslight.ui.SessionRowUi
import dev.loosewire.hermeslight.ui.action
import dev.loosewire.hermeslight.ui.chatsFocusStops
import dev.loosewire.hermeslight.ui.focusRows
import dev.loosewire.hermeslight.ui.pagingBotAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatsTest {
    private val forge = BotSource("profile:forge", "Forge", "profile", "forge")
    private val chef = BotSource("profile:chef", "Chef", "profile", "chef")
    private val wayfinder = BotSource("profile:productmanager", "Wayfinder", "profile", "productmanager")

    @Test
    fun `rows group under their own bot and placeholders are not listed`() {
        val state =
            AppState(
                bots = listOf(forge, chef),
                sessions =
                    listOf(
                        session("f1", "forge", "Fix the fence", at = 30),
                        session("c1", "chef", "Dinner plan", at = 20),
                        session("f2", "forge", "Bot Chat", at = 10),
                        session("c2", "chef", "Bot Chat", at = 40),
                    ),
            )

        val groups = state.chatBotGroups()

        assertEquals(listOf("forge", "chef"), groups.map { it.profile })
        assertEquals(listOf("f1"), groups[0].chats.map { it.id })
        assertEquals(listOf("c1"), groups[1].chats.map { it.id })
        assertEquals(1, groups[0].chats.size)
        assertEquals(1, groups[1].chats.size)
    }

    @Test
    fun `every listed profile gets a header even with no chats`() {
        val groups =
            AppState(
                bots = listOf(forge, chef, wayfinder),
                sessions = listOf(session("f1", "forge", "Only Forge", at = 1)),
            ).chatBotGroups()

        assertEquals(listOf("forge", "chef", "productmanager"), groups.map { it.profile })
        assertEquals(0, groups[1].chats.size)
        assertEquals(0, groups[2].chats.size)
    }

    @Test
    fun `saved order wins, unseen profiles append and stale names hide nothing`() {
        assertEquals(
            listOf("chef", "forge", "productmanager"),
            AppState(
                bots = listOf(forge, chef, wayfinder),
                prefs =
                    Prefs(
                        chatBotOrder = listOf("chef", "ghost", "forge"),
                        chatExpandedBots = listOf("forge"),
                    ),
            ).chatBotGroups().let { groups ->
                assertFalse(groups.first { it.profile == "forge" }.collapsed)
                assertTrue(groups.first { it.profile == "chef" }.collapsed)
                groups.map { it.profile }
            },
        )
    }

    @Test
    fun `order merge keeps known saved order and appends dashboard newcomers`() {
        assertEquals(
            listOf("chef", "forge", "productmanager"),
            mergeBotOrder(saved = listOf("chef", "stale"), dashboard = listOf("forge", "chef", "productmanager")),
        )
    }

    @Test
    fun `moving a bot lifts it to the drop index`() {
        assertEquals(listOf("b", "a", "c"), moveChatBot(listOf("a", "b", "c"), from = 1, to = 0))
        assertEquals(listOf("a", "c", "b"), moveChatBot(listOf("a", "b", "c"), from = 1, to = 2))
        assertEquals(listOf("a", "b", "c"), moveChatBot(listOf("a", "b", "c"), from = 1, to = 1))
        assertEquals(listOf("a", "b", "c"), moveChatBot(listOf("a", "b", "c"), from = 9, to = 9))
    }

    @Test
    fun `aggregate totals decide per-bot load-more`() {
        val groups =
            AppState(
                bots = listOf(forge, chef),
                sessions = listOf(session("f1", "forge", "One", at = 1)),
                sessionsBotTotals = mapOf("forge" to 3, "chef" to 0),
            ).chatBotGroups()

        assertTrue(groups.first { it.profile == "forge" }.hasMore)
        assertFalse(groups.first { it.profile == "chef" }.hasMore)
    }

    @Test
    fun `a bot pages from its own last chat even when it is not the final bot`() {
        val bots =
            listOf(
                bot("forge", hasMore = true, chats = listOf("f1", "f2")),
                bot("chef", hasMore = true, chats = listOf("c1")),
            )

        // Row 0 is Forge's header, rows 1-2 its chats, row 3 Chef's header, row 4 its chat.
        assertEquals("forge", bots.pagingBotAt(2))
        assertEquals(null, bots.pagingBotAt(1))
        assertEquals("chef", bots.pagingBotAt(4))
        assertEquals(null, bots.pagingBotAt(3))
    }

    @Test
    fun `a bot with no loaded chats pages from its header and collapsed bots do not page`() {
        val bots =
            listOf(
                bot("forge", hasMore = true, chats = emptyList()),
                bot("chef", hasMore = true, chats = listOf("c1"), collapsed = true),
            )

        assertEquals("forge", bots.pagingBotAt(0))
        // Chef is row 1; its chats are hidden, so the wheel moves on instead of paging.
        assertEquals(null, bots.pagingBotAt(1))
    }

    @Test
    fun `search chats is the first focusable row and activating it enters search`() {
        val rows = listOf(bot("forge", hasMore = false, chats = listOf("f1"))).focusRows()
        val stops = chatsFocusStops(rows)

        assertEquals(ChatsFocusStop.Search, stops.first())
        assertEquals(
            listOf(
                ChatsFocusStop.Search,
                ChatsFocusStop.NewChat,
                ChatsFocusStop.Bot(0),
                ChatsFocusStop.Bot(1),
            ),
            stops,
        )
        assertEquals(ChatsRowAction.Search, stops.first().action(rows))
        assertEquals(
            listOf(ChatsFocusStop.Search, ChatsFocusStop.NewChat),
            chatsFocusStops(emptyList()),
        )
    }

    @Test
    fun `bot rows activate their header or chat and nothing else`() {
        val rows = listOf(bot("forge", hasMore = false, chats = listOf("f1"))).focusRows()

        assertEquals(ChatsRowAction.ToggleBot, ChatsFocusStop.Bot(0).action(rows))
        assertEquals(ChatsRowAction.OpenChat, ChatsFocusStop.Bot(1).action(rows))
        assertEquals(ChatsRowAction.None, ChatsFocusStop.Bot(2).action(rows))
    }

    @Test
    fun `order mode lift move drop yields the new order and focus follows the tap`() {
        var draft = ChatOrderDraft(listOf("forge", "chef", "productmanager"))
        draft = (draft.click() as ChatOrderClick.Lifted).draft
        assertTrue(draft.lifted)
        draft = draft.down()
        assertEquals(1, draft.focus)
        assertEquals(listOf("chef", "forge", "productmanager"), draft.order)
        assertEquals(listOf("chef", "forge", "productmanager"), (draft.click() as ChatOrderClick.Dropped).order)

        var tapped = ChatOrderDraft(listOf("forge", "chef", "productmanager"))
        tapped = (tapped.click() as ChatOrderClick.Lifted).draft
        tapped = tapped.focusOn(2)
        assertEquals(2, tapped.focus)
        assertEquals(listOf("chef", "productmanager", "forge"), tapped.order)
    }

    @Test
    fun `cancelling order mode leaves the persisted order unchanged`() {
        val saved = listOf("forge", "chef")
        var draft = ChatOrderDraft(saved)
        draft = (draft.click() as ChatOrderClick.Lifted).draft
        draft = draft.down()
        assertEquals(listOf("chef", "forge"), draft.order)
        // Back drops the draft without calling save, so the source order is still the saved one.
        assertEquals(listOf("forge", "chef"), saved)
    }

    @Test
    fun `fallback draws exactly one bot from the selected profile`() {
        val groups =
            AppState(
                bots = listOf(forge, chef),
                selectedBot = "profile:chef",
                sessions = listOf(session("c1", "chef", "Dinner plan", at = 1)),
                sessionsFallback = true,
                sessionsFallbackProfile = "chef",
            ).chatBotGroups()

        assertEquals(listOf("chef"), groups.map { it.profile })
        assertEquals("Chef", groups.single().name)
        assertEquals(listOf("c1"), groups.single().chats.map { it.id })
    }

    private fun bot(
        profile: String,
        hasMore: Boolean,
        chats: List<String>,
        collapsed: Boolean = false,
    ) = ChatBotUi(
        profile = profile,
        name = profile,
        chatCount = chats.size,
        collapsed = collapsed,
        hasMore = hasMore,
        chats = chats.map { SessionRowUi(id = it, title = it, source = "telegram", age = "now") },
    )

    private fun session(
        id: String,
        profile: String,
        title: String,
        at: Long,
    ) = SessionSummary(
        id = id,
        title = title,
        source = "telegram",
        profile = profile,
        preview = null,
        displayName = null,
        model = null,
        messageCount = null,
        status = null,
        updatedAtEpochMs = at,
        unread = null,
        pinned = false,
        archived = false,
    )

    @Test
    fun `an agent nobody expanded is collapsed until the owner opens it`() {
        val fresh = AppState(bots = listOf(forge, chef), sessions = emptyList()).chatBotGroups()
        assertTrue(fresh.all { it.collapsed })

        val opened =
            AppState(
                bots = listOf(forge, chef),
                prefs = Prefs(chatExpandedBots = listOf("chef")),
            ).chatBotGroups()
        assertTrue(opened.first { it.profile == "forge" }.collapsed)
        assertFalse(opened.first { it.profile == "chef" }.collapsed)
    }

    @Test
    fun `a drop leaves the order mode open on the order it just saved`() {
        val draft = ChatOrderDraft(order = listOf("a", "b", "c"), focus = 0)
        val lifted = draft.click() as ChatOrderClick.Lifted
        val moved = lifted.draft.down()
        val dropped = (moved.click() as ChatOrderClick.Dropped).order

        assertEquals(listOf("b", "a", "c"), dropped)
        val staying = moved.afterDrop()
        assertFalse(staying.lifted)
        assertEquals(dropped, staying.order)
        // The next lift starts from the saved order, not from the pre-drop draft.
        val second = (staying.focusOn(0).click() as ChatOrderClick.Lifted).draft
        assertEquals(listOf("b", "a", "c"), second.order)
        assertEquals(0, second.focus)
    }
}
