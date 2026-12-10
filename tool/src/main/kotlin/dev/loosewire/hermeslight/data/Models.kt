/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Dashboard shapes are derived from Hermes Mobile
 * (https://github.com/Hy4ri/hermes-mobile), licensed under the Apache
 * License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight.data

import dev.loosewire.hermeslight.ToolClarification
import dev.loosewire.hermeslight.ui.FileResult
import kotlinx.serialization.Serializable

/** How the stored profile authenticates against the dashboard. */
@Serializable
enum class AuthMode {
    /** Loopback/ungated dashboard: the SPA token rides the WebSocket query. */
    TOKEN,

    /** Gated dashboard: username/password login plus a short-lived WS ticket. */
    PASSWORD,
}

/**
 * Persisted connection profile. Encrypted at rest by [ProfileStore]; never written as plain JSON.
 *
 * [token] is the loopback session token, [password] the gated login secret. Only one mode's
 * credential is meaningful, but keeping both lets the setup screen switch modes without losing the
 * typed value.
 *
 * [readPositions] maps a session id to the last visible transcript row id; [readOffsets] keeps the
 * pixel offset within that row so reopening a thread restores both the anchor and the scroll.
 */
@Serializable
data class Profile(
    val endpoint: String,
    val authMode: AuthMode = AuthMode.TOKEN,
    val token: String? = null,
    val username: String? = null,
    val password: String? = null,
    val provider: String? = null,
    val botProfile: String? = null,
    val selectedSessionId: String? = null,
    val readPositions: Map<String, Int> = emptyMap(),
    val readOffsets: Map<String, Int> = emptyMap(),
    val menuCounts: MenuCounts = MenuCounts(),
    val prefs: Prefs = Prefs(),
)

/** Last known app-wide counts; a failed attempt is throttled just like a successful refresh. */
@Serializable
data class MenuCounts(
    val sessions: Int? = null,
    val bots: Int? = null,
    val cron: Int? = null,
    val lastAttemptEpochMs: Long? = null,
) {
    fun shouldRefresh(now: Long): Boolean {
        val last = lastAttemptEpochMs ?: return true
        // A wall-clock rollback must not strand the cache until the old clock catches up.
        return now < last || now - last >= 5 * 60 * 1000L
    }
}

/** A dashboard session row as shown by the Sessions screen. */
data class SessionSummary(
    val id: String,
    val title: String,
    val source: String?,
    /**
     * Dashboard profile label when the backend sends one. The Bots roster resolves this to a
     * profile display name; rows without one use the selected profile, then `Hermes`.
     */
    val profile: String?,
    val preview: String?,
    val displayName: String?,
    val model: String?,
    val messageCount: Int?,
    val status: String?,
    val updatedAtEpochMs: Long?,
    /**
     * Real creation time (`created_at`, else the legacy start columns), never the last activity.
     * Recovery uses this window so an old chat that was active a moment ago cannot be mistaken for
     * a newly created one.
     */
    val createdAtEpochMs: Long? = null,
    val unread: Boolean?,
    val pinned: Boolean,
    val archived: Boolean,
    /** Unprojected registry title; a display-name fallback must never identify a Bot Chat. */
    val rawTitle: String? = title,
)

/** One page of `GET api/sessions`. */
data class SessionPage(
    val sessions: List<SessionSummary>,
    val total: Int,
    val limit: Int,
    val offset: Int,
    val hasMore: Boolean,
)

/**
 * One page of the cross-profile aggregate `GET api/profiles/sessions`.
 *
 * [profileTotals] is the dashboard's per-profile total, used only to decide whether a bot still has
 * older chats; absent totals never invent a "load more" affordance.
 */
data class CrossProfileSessionPage(
    val sessions: List<SessionSummary>,
    val profileTotals: Map<String, Int> = emptyMap(),
    val hasMore: Boolean = false,
)

/** `GET api/sessions/{id}` fields the phone renders. */
data class SessionDetail(
    val id: String,
    val sessionKey: String?,
    val title: String?,
    val status: String?,
    val messageCount: Int?,
    val inputTokens: Long?,
    val outputTokens: Long?,
    val updatedAtEpochMs: Long?,
)

/**
 * One transcript row. [text] is the display projection when the dashboard supplied one, otherwise
 * the raw content flattened from string or text-part arrays.
 *
 * [rowId] is the gateway's durable SQLite row id when it sent one (always positive). Older backends
 * omit ids; those rows get a stable negative synthetic id derived from the page offset/index so list
 * keys stay unique and refetching the same page deduplicates. Negative ids are display-only: passing
 * one to `messagesAround` is refused because the dashboard cannot address it.
 */
data class TranscriptMessage(
    val rowId: Int,
    val role: String,
    val text: String,
    val reasoning: String?,
    val type: String?,
    val toolCallId: String?,
    val timestampEpochMs: Long?,
    val displayKind: String?,
    val toolName: String? = null,
    val toolOutcome: String? = null,
    /** Assistant call ids to names; retained across paging so result rows can resolve their tool. */
    val toolCalls: Map<String, String> = emptyMap(),
    /** Parsed from raw tool content, never from the dashboard's lossy display caption. */
    val toolClarifications: List<ToolClarification> = emptyList(),
    /** Detected from raw tool content before a dashboard display projection can discard its path. */
    val file: FileResult? = null,
)

/**
 * One page of `GET api/sessions/{id}/messages`.
 *
 * [hasOlder] and [hasNewer] come from the response's pagination metadata only (`has_older`,
 * `has_newer`, directional `has_more`, or a next cursor); totals and row counts never imply an
 * edge. Both default to `false` when the dashboard sends no metadata.
 */
data class MessagePage(
    val messages: List<TranscriptMessage>,
    val total: Int,
    val offset: Int,
    val limit: Int,
    val hasOlder: Boolean,
    val hasNewer: Boolean = false,
)

/** A bounded window returned by `GET api/sessions/{id}/messages/around`. */
data class MessageWindow(
    val messages: List<TranscriptMessage>,
    val hasOlder: Boolean,
    val hasNewer: Boolean,
    val total: Int?,
)
