package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.StartupMode
import dev.loosewire.hermeslight.ui.BotRowUi
import dev.loosewire.hermeslight.ui.botChoiceDetail
import dev.loosewire.hermeslight.ui.isChosenBot
import dev.loosewire.hermeslight.ui.startupBotName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsRowsTest {
    private val research =
        BotRowUi(
            id = "profile:research",
            name = "Research",
            source = "profile",
            sessionCount = 5,
            profileId = "research",
        )

    @Test
    fun `chosen bot resolves to its display name and falls back to the raw name`() {
        val prefs =
            Prefs(
                startupDestination = StartupMode.BotProfileSession.value,
                startupBotProfile = "research",
            )

        assertEquals("Research", startupBotName(prefs, listOf(research)))
        assertEquals("research", startupBotName(prefs, emptyList()))
        assertTrue(isChosenBot(research, prefs))
        assertTrue(botChoiceDetail(research, prefs).contains("chosen"))
        // Another profile's display name must not match the stored raw key.
        val other = research.copy(id = "profile:other", profileId = "other", name = "research")
        assertFalse(isChosenBot(other, prefs))
    }
}
