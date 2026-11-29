package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionPage
import dev.loosewire.hermeslight.data.SessionSummary

/** Exact title of the one Bot Chat session in a profile's Bots roster. */
internal const val BOT_CHAT_TITLE = "Bot Chat"

private const val FALLBACK_PAGE_LIMIT = 3

/**
 * Resolves the canonical Bot Chat for [profile].
 *
 * A nonblank [canonicalSession] is opened directly. Otherwise the registry is queried with the
 * exact title filter, then unfiltered for at most three pages. A row is the Bot Chat only when its
 * trimmed title is exactly [BOT_CHAT_TITLE], its id is nonblank, and its profile is absent or
 * matches [profile]. Recency, message counts, previews, and visibility never select a session.
 * When no row matches, [create] runs. Failures and cancellation propagate without creating.
 */
internal suspend fun openCanonicalBotSession(
    profile: String,
    canonicalSession: String?,
    sessions: suspend (profile: String, title: String?, offset: Int) -> SessionPage,
    open: (String) -> Unit,
    create: () -> Unit,
) {
    if (!canonicalSession.isNullOrBlank()) {
        open(canonicalSession)
        return
    }

    val filtered = sessions(profile, BOT_CHAT_TITLE, 0)
    val filteredMatch = canonicalBotChat(filtered.sessions, profile)
    if (filteredMatch != null) {
        open(filteredMatch.id)
        return
    }

    var offset = 0
    var pages = 0
    while (pages < FALLBACK_PAGE_LIMIT) {
        val page = sessions(profile, null, offset)
        pages++
        if (page.sessions.isEmpty()) break
        val match = canonicalBotChat(page.sessions, profile)
        if (match != null) {
            open(match.id)
            return
        }
        offset += page.sessions.size
        if (!page.hasMore) break
    }
    create()
}

private fun canonicalBotChat(
    rows: List<SessionSummary>,
    profile: String,
): SessionSummary? =
    rows.firstOrNull { row ->
        row.rawTitle?.trim() == BOT_CHAT_TITLE &&
            row.id.isNotBlank() &&
            (row.profile == null || row.profile.trim() == profile)
    }
