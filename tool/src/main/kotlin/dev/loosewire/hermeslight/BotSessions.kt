package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionPage
import dev.loosewire.hermeslight.data.SessionSummary

/** Resolve against the profile-filtered list, not the currently loaded global/session page. */
internal suspend fun openMainBotSession(
    profile: String,
    sessions: suspend (profile: String, offset: Int) -> SessionPage,
    open: (SessionSummary) -> Unit,
    create: () -> Unit,
) {
    var newest: SessionSummary? = null
    var offset = 0
    do {
        val page = sessions(profile, offset)
        for (row in page.sessions) {
            // A known zero wins over a stale preview. Old gateways may omit message_count.
            val nonEmpty = row.messageCount?.let { it > 0 } ?: !row.preview.isNullOrBlank()
            if (!nonEmpty || (row.profile != null && row.profile != profile)) continue
            if (newest == null || (row.updatedAtEpochMs ?: Long.MIN_VALUE) > (newest.updatedAtEpochMs ?: Long.MIN_VALUE)) {
                newest = row
            }
        }
        offset += page.sessions.size
    } while (page.hasMore && page.sessions.isNotEmpty())
    val main = newest
    if (main == null) create() else open(main)
}
