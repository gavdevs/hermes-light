package dev.loosewire.hermeslight.data

import kotlinx.serialization.Serializable

/** Stable wire values: unknown future values remain readable and land on Sessions. */
enum class StartupMode(
    val value: String,
    val label: String,
) {
    NewSession("new_session", "New session"),
    BotProfileSession("bot_profile_session", "Bot profile session"),
    LastUsedSession("last_used_session", "Last used session"),
    SessionsList("sessions_list", "Sessions list"),
}

/** App preferences share the encrypted profile's atomic persistence, without storing credentials. */
@Serializable
data class Prefs(
    val startupDestination: String = StartupMode.SessionsList.value,
    val startupBotProfile: String? = null,
    val lastSessionId: String? = null,
    val lastSessionProfile: String? = null,
    /** Last successful dashboard quota document, and when the phone fetched it. */
    val usageJson: String? = null,
    val usageFetchedAt: Long = 0L,
    /** Phone-owned bot order for Chats, by dashboard profile key. Unknown names draw nothing. */
    val chatBotOrder: List<String> = emptyList(),
    /** Agents the owner expanded in Chats; absent therefore means collapsed, which is the default. */
    val chatExpandedBots: List<String> = emptyList(),
) {
    val startupMode: StartupMode
        get() = StartupMode.entries.firstOrNull { it.value == startupDestination } ?: StartupMode.SessionsList
}
