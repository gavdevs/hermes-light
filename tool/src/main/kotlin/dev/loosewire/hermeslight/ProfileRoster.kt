package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.DashboardProfile

private const val FALLBACK_BOT_NAME = "Hermes"

/**
 * A dashboard title wins verbatim; otherwise the default profile is Hermes, other names are
 * title-cased, and blank names fall back to Hermes.
 */
internal fun profileDisplayName(
    name: String?,
    isDefault: Boolean = false,
    title: String? = null,
): String {
    title?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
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
 * Ids keep the `profile:` prefix for profile routing. The roster never scans session history.
 */
internal fun profileBots(profiles: List<DashboardProfile>): List<BotSource> {
    val seen = mutableSetOf<String>()
    return profiles.mapNotNull { profile ->
        val key = profile.name.trim()
        if (key.isEmpty() || !seen.add(key)) return@mapNotNull null
        BotSource(
            id = "profile:$key",
            name = profileDisplayName(key, profile.isDefault, profile.title),
            source = "profile",
            profile = key,
            description = profile.description?.trim()?.takeIf { it.isNotEmpty() },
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

/** Per-row secondary line: profile metadata, never session counts or a side-chat preview. */
internal fun botDetail(
    model: String?,
    gatewayRunning: Boolean,
    description: String? = null,
): String {
    val modelLabel = model?.trim()?.takeIf { it.isNotEmpty() }
    val gateway = if (gatewayRunning) "gateway running" else "gateway stopped"
    return listOfNotNull(modelLabel, description?.trim()?.takeIf { it.isNotEmpty() }, gateway).joinToString(" · ")
}
