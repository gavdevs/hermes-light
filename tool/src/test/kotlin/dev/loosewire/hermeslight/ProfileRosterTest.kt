package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionSummary
import dev.loosewire.hermeslight.net.DashboardProfile
import dev.loosewire.hermeslight.ui.ThreadUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProfileRosterTest {
    @Test
    fun `empty roster maps to no bots`() {
        assertTrue(profileBots(emptyList()).isEmpty())
    }

    @Test
    fun `one profile stays visible without sessions`() {
        val bots = profileBots(listOf(DashboardProfile("chef", description = "Cooking assistant")))
        assertEquals(1, bots.size)
        val chef = bots.single()
        assertEquals("profile:chef", chef.id)
        assertEquals("Chef", chef.name)
        assertEquals("profile", chef.source)
        assertEquals("chef", chef.profile)
        assertEquals("Cooking assistant", chef.description)
    }

    @Test
    fun `many profiles keep dashboard order without consulting sessions`() {
        val profiles =
            listOf(
                DashboardProfile("default", isDefault = true, model = "qwen3"),
                DashboardProfile("chef", gatewayRunning = true),
                DashboardProfile("forge"),
            )

        val bots = profileBots(profiles)

        assertEquals(listOf("profile:default", "profile:chef", "profile:forge"), bots.map { it.id })
        assertEquals(listOf("Hermes", "Chef", "Forge"), bots.map { it.name })
        assertEquals("qwen3", bots[0].model)
        assertTrue(bots[1].gatewayRunning)
        assertFalse(bots[2].gatewayRunning)
    }

    @Test
    fun `dashboard title wins over the title-cased profile key`() {
        assertEquals("Wayfinder", profileDisplayName("productmanager", title = "Wayfinder"))
        assertEquals("Wayfinder", profileDisplayName("productmanager", isDefault = true, title = "Wayfinder"))
        assertEquals("Chef", profileDisplayName("chef", title = "   "))
        val titled = profileBots(listOf(DashboardProfile("productmanager", title = "Wayfinder")))
        assertEquals("Wayfinder", titled.single().name)
        val untitled = profileBots(listOf(DashboardProfile("spellbreaker")))
        assertEquals("Spellbreaker", untitled.single().name)
    }

    @Test
    fun `display names are default Hermes, title-cased profile, then Hermes`() {
        assertEquals("Hermes", profileDisplayName(null))
        assertEquals("Hermes", profileDisplayName("   "))
        assertEquals("Hermes", profileDisplayName("default", isDefault = true))
        assertEquals("Default", profileDisplayName("default"))
        assertEquals("Chef", profileDisplayName("chef"))
        assertEquals("Forge", profileDisplayName("forge"))
        assertEquals("Night Owl", profileDisplayName("night-owl"))
        assertEquals("My Bot", profileDisplayName("my_bot"))
    }

    @Test
    fun `thread name prefers the selected session profile`() {
        val bots =
            profileBots(
                listOf(DashboardProfile("default", isDefault = true), DashboardProfile("chef")),
            )
        assertEquals("Chef", threadBotName("chef", "profile:default", bots))
        assertEquals("Hermes", threadBotName("default", "profile:chef", bots))
        assertEquals("Chef", threadBotName("chef", null, emptyList()))
        assertEquals("Chef", threadBotName("  ", "profile:chef", bots))
        assertEquals("Hermes", threadBotName("  ", null, bots))
    }

    @Test
    fun `thread name falls back to selected bot then Hermes`() {
        val bots =
            profileBots(
                listOf(DashboardProfile("default", isDefault = true), DashboardProfile("chef")),
            )
        assertEquals("Chef", threadBotName(null, "profile:chef", bots))
        assertEquals("Hermes", threadBotName(null, "profile:default", bots))
        assertEquals("Hermes", threadBotName(null, null, bots))
        assertEquals("Hermes", threadBotName(null, "source:telegram", emptyList()))
        assertEquals("Ghost", threadBotName(null, "profile:ghost", emptyList()))
    }

    @Test
    fun `threadUi resolves the name from the session profile, not the title`() {
        val bots =
            profileBots(
                listOf(DashboardProfile("default", isDefault = true), DashboardProfile("chef")),
            )
        val state =
            AppState(
                sessions = listOf(session("s1", "chef")),
                bots = bots,
                selectedSession = "s1",
                selectedBot = "profile:default",
            )
        assertEquals("Chef", state.threadUi().botName)
        assertEquals(
            "Chef",
            AppState(
                sessions = listOf(session("s2", "  ")),
                bots = bots,
                selectedSession = "s2",
                selectedBot = "profile:chef",
            ).threadUi().botName,
        )
        assertEquals(
            "Hermes",
            AppState(
                sessions = listOf(session("s3", "default")),
                bots = bots,
                selectedSession = "s3",
            ).threadUi().botName,
        )
        assertEquals("Chef", AppState(bots = bots, selectedBot = "profile:chef").threadUi().botName)
        assertEquals(
            "Chef",
            AppState(menuSessions = listOf(session("s9", "chef")), selectedSession = "s9").threadUi().botName,
        )
        assertEquals("Hermes", AppState(bots = bots).threadUi().botName)
        assertEquals("Hermes", ThreadUi().botName)
    }

    @Test
    fun `row detail shows the model and gateway state`() {
        assertEquals("qwen3 · gateway running", botDetail("qwen3", gatewayRunning = true))
        assertEquals("gateway stopped", botDetail(null, gatewayRunning = false))
        assertEquals("gateway stopped", botDetail("  ", gatewayRunning = false))
        assertEquals("qwen3 · Cooking assistant · gateway running", botDetail("qwen3", true, "Cooking assistant"))
    }

    private fun session(
        id: String,
        profile: String?,
    ) = SessionSummary(
        id = id,
        title = id,
        source = "telegram",
        profile = profile,
        preview = null,
        displayName = null,
        model = null,
        messageCount = null,
        status = null,
        updatedAtEpochMs = null,
        unread = null,
        pinned = false,
        archived = false,
    )
}
