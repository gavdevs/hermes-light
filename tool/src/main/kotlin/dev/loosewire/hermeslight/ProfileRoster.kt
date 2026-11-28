package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionSummary
import dev.loosewire.hermeslight.net.DashboardProfile

private const val FALLBACK_BOT_NAME = "Hermes"

/**
 * The default profile is Hermes; other names are title-cased, and blank names fall back to Hermes.
 */
internal fun profileDisplayName(
    name: String?,
    isDefault: Boolean = false,
): String {
    val value = name?.trim().orEmpty()
    if (value.isEmpty() || isDefault) return FALLBACK_BOT_NAME
    return value
        .split(Regex("[\\s_-]+"))
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word -> word.lowercase().replaceFirstChar { it.uppercase() } }
        .ifBlank { FALLBACK_BOT_NAME }
}

/**
 * The dashboard roster, one row per real profile, in dashboard order.
 *
 * Profiles without sessions stay visible with a zero count. Counts are distinct session ids
 * explicitly labelled with the profile; unlabelled or blank profile sessions belong to no bot.
 * Ids keep the `profile:` prefix the controller uses for profile-filtered session requests.
 */
internal fun profileBots(
    profiles: List<DashboardProfile>,
    sessions: List<SessionSummary>,
): List<BotSource> {
    val counts = sessions.distinctBy { it.id }.groupingBy { it.profile?.trim() }.eachCount()
    val seen = mutableSetOf<String>()
    return profiles.mapNotNull { profile ->
        val key = profile.name.trim()
        if (key.isEmpty() || !seen.add(key)) return@mapNotNull null
        BotSource(
            id = "profile:$key",
            name = profileDisplayName(key, profile.isDefault),
            source = "profile",
            profile = key,
            count = counts[key] ?: 0,
            model = profile.model?.trim()?.takeIf { it.isNotEmpty() },
            gatewayRunning = profile.gatewayRunning,
        )
    }
}

/**
 * The bot name shown for a thread: the selected session's own profile when known, then the
 * selected bot's roster name, then Hermes.
 */
internal fun threadBotName(
    sessionProfile: String?,
    selectedBot: String?,
    bots: List<BotSource>,
): String {
    val sessionKey = sessionProfile?.trim()?.takeIf { it.isNotEmpty() }
    if (sessionKey != null) {
        return bots.firstOrNull { it.profile == sessionKey }?.name?.takeIf { it.isNotBlank() }
            ?: profileDisplayName(sessionKey)
    }
    bots
        .firstOrNull { it.id == selectedBot }
        ?.name
        ?.takeIf { it.isNotBlank() }
        ?.let { return it }
    return profileDisplayName(selectedBot?.takeIf { it.startsWith("profile:") }?.removePrefix("profile:"))
}

/** Per-row secondary line: the profile's model when known, plus its gateway state. */
internal fun botDetail(
    model: String?,
    gatewayRunning: Boolean,
): String {
    val modelLabel = model?.trim()?.takeIf { it.isNotEmpty() }
    val gateway = if (gatewayRunning) "gateway running" else "gateway stopped"
    return if (modelLabel == null) gateway else "$modelLabel · $gateway"
}
