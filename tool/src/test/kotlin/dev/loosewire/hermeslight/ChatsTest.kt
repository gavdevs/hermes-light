package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.SessionSummary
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
                        chatCollapsedBots = listOf("chef"),
                    ),
            ).chatBotGroups().let { groups ->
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
}
