/*
 * Copyright 2026 LooseWireDev
 *
 * REST contracts and tolerant field handling are derived from Hermes Mobile
 * (https://github.com/Hy4ri/hermes-mobile), licensed under the Apache
 * License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight.net

import dev.loosewire.hermeslight.data.CrossProfileSessionPage
import dev.loosewire.hermeslight.data.MessagePage
import dev.loosewire.hermeslight.data.MessageWindow
import dev.loosewire.hermeslight.data.SessionDetail
import dev.loosewire.hermeslight.data.SessionPage
import dev.loosewire.hermeslight.data.SessionSummary
import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.storedReasoning
import dev.loosewire.hermeslight.toolClarifications
import dev.loosewire.hermeslight.ui.detectFileResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID

@Serializable
data class CronJobSummary(
    val id: String,
    val name: String,
    val state: String? = null,
)

/**
 * One dashboard profile as listed by `GET api/profiles`.
 *
 * [name] is the profile's stable key and its fallback display name; [title] is the dashboard's own
 * agent name from `ui_meta["hermes-bots"].title` when it supplies one. [isDefault] marks the
 * dashboard's active profile; [gatewayRunning] reports whether that profile's gateway is up, which
 * lets the Bots roster separate reachable bots from configured-but-idle ones. [description] is the
 * profile's self-description, and [canonicalSession] is the chat session the dashboard names as
 * that profile's canonical one, when present.
 */
data class DashboardProfile(
    val name: String,
    val isDefault: Boolean = false,
    val model: String? = null,
    val gatewayRunning: Boolean = false,
    val description: String? = null,
    val canonicalSession: String? = null,
    val title: String? = null,
)

/** Owner counters a session-authority mutation must quote: revision, plus the execution generation. */
data class SessionFence(
    val revision: Int,
    val generation: Int?,
)

enum class ApiErrorKind {
    UNAUTHORIZED,
    HTTP,
    NETWORK,
    INVALID_RESPONSE,

    /** The dashboard cannot answer this request (for example, row-id paging without row ids). */
    UNSUPPORTED,
}

/** Honest, user-showable REST failure. Messages never contain request headers or credentials. */
class ApiException(
    message: String,
    val kind: ApiErrorKind,
    val httpCode: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * The only session-404 wording the user sees: it names the id the caller held and, when a resolved
 * tip was tried as well, that tip too. Kind and HTTP code stay those of the dashboard response.
 */
internal fun sessionNotFound(
    attemptedId: String,
    resolvedId: String? = null,
    cause: ApiException? = null,
): ApiException {
    val tried =
        resolvedId
            ?.takeIf { it.isNotBlank() && it != attemptedId }
            ?.let { " (tried $it)" }
            .orEmpty()
    return ApiException(
        message = "Session $attemptedId$tried was not found on the dashboard — reopen from Chats or create a new chat",
        kind = cause?.kind ?: ApiErrorKind.HTTP,
        httpCode = cause?.httpCode ?: 404,
        cause = cause,
    )
}

/**
 * Dashboard REST for sessions, profiles, menu snapshots and voice transcription.
 *
 * Loopback token mode authenticates REST with `Authorization: Bearer <token>` (the dashboard
 * rejects a cookie-only request there); gated password mode passes no bearer token and relies on
 * the session cookie held by the shared [OkHttpClient] cookie jar.
 */
class Api(
    private val client: OkHttpClient = defaultHttpClient(),
    private val json: Json = hermesJson,
    private val tokenProvider: () -> String? = { null },
    /**
     * Resolves a session 404 once before the operation gives up. The resolver is expected to
     * return the id it was given when it cannot prove a better one; a second 404 then becomes the
     * named session error. Non-404 failures and cancellation are never retried.
     */
    private val recoverSession: (suspend (Endpoint, String, String?) -> String)? = null,
    /** Maps a stale held id to its verified tip before the first request, avoiding a known 404. */
    private val canonicalSession: ((String) -> String)? = null,
) {
    /** Empty speech is a successful empty transcript; malformed text is a wire failure. */
    suspend fun transcribe(
        endpoint: Endpoint,
        dataUrl: String,
    ): String {
        val payload =
            buildJsonObject {
                put("data_url", dataUrl)
                put("mime_type", "audio/wav")
            }.toString()
        val builder =
            Request
                .Builder()
                .url(endpoint.resolve("api/audio/transcribe"))
                .header("Accept", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))
        tokenProvider()?.takeIf { it.isNotBlank() }?.let { token ->
            builder.header("Authorization", "Bearer $token")
        }
        try {
            client.newCall(builder.build()).awaitResponse().use { response ->
                val body = response.readBody()
                if (!response.isSuccessful) throw httpError(response.code)
                return decode<AudioTranscriptWire>(body).transcript.trim()
            }
        } catch (exception: IOException) {
            throw ApiException(
                message = "Dashboard unreachable — check address",
                kind = ApiErrorKind.NETWORK,
                cause = exception,
            )
        }
    }

    /**
     * Read one workspace file for the viewer. [path] is the absolute resolved path from a file tool
     * result and travels as a single encoded query value.
     */
    suspend fun readFile(
        endpoint: Endpoint,
        path: String,
    ): DashboardFile {
        require(path.isNotBlank()) { "File path must not be blank" }
        val body = getJson(endpoint, emptyList(), mapOf("path" to path), basePath = "api/files/read")
        val wire = decode<FileReadWire>(body)
        val dataUrl =
            wire.data_url?.takeIf { it.isNotBlank() }
                ?: throw ApiException(
                    message = "Dashboard returned an unreadable file payload",
                    kind = ApiErrorKind.INVALID_RESPONSE,
                )
        val size =
            wire.size.asLongOrNull()?.takeIf { it >= 0L }
                ?: throw ApiException(
                    message = "Dashboard returned an unreadable file size",
                    kind = ApiErrorKind.INVALID_RESPONSE,
                )
        val resolvedPath = wire.path?.takeIf { it.isNotBlank() } ?: path
        return DashboardFile(
            name = wire.name?.takeIf { it.isNotBlank() } ?: resolvedPath.substringAfterLast('/').ifBlank { resolvedPath },
            path = resolvedPath,
            size = size,
            mimeType = wire.mime_type?.takeIf { it.isNotBlank() } ?: "application/octet-stream",
            dataUrl = dataUrl,
        )
    }

    /** Read-only menu snapshot; zero is shown only after a successful jobs response. */
    suspend fun cronJobs(
        endpoint: Endpoint,
        profile: String? = null,
    ): List<CronJobSummary> = decode(getJson(endpoint, emptyList(), mapOf("profile" to profile), basePath = "api/cron/jobs"))

    /**
     * One authenticated quota read for the Settings usage panel. The dashboard owns the provider
     * keys and egress; the phone never contacts a provider. Every expected failure becomes the
     * panel's one-line taxonomy, and cancellation always propagates.
     */
    suspend fun quotaUsage(endpoint: Endpoint): UsageFetch =
        try {
            val payload = getJson(endpoint, emptyList(), emptyMap(), basePath = QUOTA_PATH)
            UsageFetch.Loaded(parseQuotas(payload), payload)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            UsageFetch.Failed(usageFailureLine(error))
        } catch (error: UsagePayloadException) {
            UsageFetch.Failed(UsageFailure.UNEXPECTED)
        }

    /** Dashboard profiles that make up the Bots roster; blank names are not bots. */
    suspend fun profiles(endpoint: Endpoint): List<DashboardProfile> {
        val body = getJson(endpoint, emptyList(), emptyMap(), basePath = "api/profiles")
        val wire = decode<ProfilesWire>(body)
        return wire.profiles.mapNotNull { profile ->
            val name = profile.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            DashboardProfile(
                name = name,
                isDefault = profile.is_default.asLenientBooleanOrNull() ?: false,
                model = profile.model?.takeIf { it.isNotBlank() },
                gatewayRunning = profile.gateway_running.asLenientBooleanOrNull() ?: false,
                description = profile.description?.takeIf { it.isNotBlank() },
                canonicalSession = profile.canonical_session.canonicalSessionIdOrNull(),
                title = profile.ui_meta.hermesBotTitle(),
            )
        }
    }

    /**
     * Cross-profile session aggregate: `GET api/profiles/sessions`. With [profile] `all` one call
     * answers every dashboard profile's first page, each row stamped with its owning profile.
     * A concrete [profile] scopes the call to one bot's paging window. `min_messages` and the
     * excluded sources match the single-profile list so both paths show the same chats.
     */
    suspend fun crossProfileSessions(
        endpoint: Endpoint,
        limit: Int = CHAT_PAGE_SIZE,
        offset: Int = 0,
        profile: String = "all",
        search: String? = null,
        excludeSources: String? = SESSION_LIST_EXCLUDE_SOURCES,
    ): CrossProfileSessionPage {
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        require(offset >= 0) { "offset must not be negative" }
        require(profile.isNotBlank()) { "profile must not be blank" }
        val body =
            getJson(
                endpoint,
                emptyList(),
                mapOf(
                    "profile" to profile,
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                    "min_messages" to "1",
                    "order" to "recent",
                    "exclude_sources" to excludeSources,
                    "search" to search?.takeIf { it.isNotBlank() },
                ),
                basePath = "api/profiles/sessions",
            )
        val wire = decode<SessionListWire>(body)
        val sessions = sessionRows(wire)
        val total = wire.total ?: sessions.size
        val pageLimit = wire.limit ?: limit
        val pageOffset = wire.offset ?: offset
        return CrossProfileSessionPage(
            sessions = sessions,
            profileTotals =
                wire.profile_totals
                    .orEmpty()
                    .mapNotNull { (key, value) ->
                        value.asIntOrNull()?.let { key to it }
                    }.toMap(),
            hasMore = sessionHasMore(wire, total, pageOffset, sessions.size, pageLimit),
        )
    }

    /**
     * Saved dashboard config. `model` is the profile's default model id and `providers` maps each
     * provider slug to its models, which is all the session model picker needs.
     */
    suspend fun config(
        endpoint: Endpoint,
        profile: String? = null,
    ): JsonObject =
        decode(
            getJson(
                endpoint,
                emptyList(),
                mapOf("profile" to profile, "include_defaults" to "false"),
                basePath = "api/config",
            ),
        )

    /** Authenticated provider/model catalog; optional enrichment for [config]. */
    suspend fun modelOptions(
        endpoint: Endpoint,
        profile: String? = null,
    ): JsonObject =
        decode(
            getJson(
                endpoint,
                emptyList(),
                mapOf(
                    "profile" to profile,
                    "refresh" to "false",
                    "include_unconfigured" to "false",
                ),
                basePath = "api/model/options",
            ),
        )

    /** Owner counters for a fenced gateway edit, read from the dashboard's session snapshot. */
    suspend fun sessionFence(
        endpoint: Endpoint,
        id: String,
    ): SessionFence =
        recoveringSession(endpoint, id, null) { target ->
            sessionFenceRaw(endpoint, target)
        }

    private suspend fun sessionFenceRaw(
        endpoint: Endpoint,
        id: String,
    ): SessionFence {
        val fence = mutationFence(endpoint, id)
        val revision =
            fence.revision.asIntOrNull()
                ?: throw ApiException(
                    message = "Dashboard returned an unexpected session revision",
                    kind = ApiErrorKind.INVALID_RESPONSE,
                )
        return SessionFence(revision, fence.generation?.asIntOrNull())
    }

    suspend fun sessions(
        endpoint: Endpoint,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
        order: String = "recent",
        source: String? = null,
        excludeSources: String? = SESSION_LIST_EXCLUDE_SOURCES,
        archived: String? = null,
        profile: String? = null,
        minMessages: Int = 1,
    ): SessionPage {
        require(limit in 1..SESSION_LIST_MAX) { "limit must be between 1 and $SESSION_LIST_MAX" }
        require(offset >= 0) { "offset must not be negative" }
        require(minMessages >= 0) { "min_messages must not be negative" }
        val body =
            getJson(
                endpoint,
                emptyList(),
                mapOf(
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                    "min_messages" to minMessages.toString(),
                    "order" to order,
                    "source" to source,
                    "exclude_sources" to excludeSources,
                    "archived" to archived,
                    "profile" to profile,
                ),
            )
        val wire = decode<SessionListWire>(body)
        val sessions = sessionRows(wire)
        val total = wire.total ?: 0
        val pageLimit = wire.limit ?: limit
        val pageOffset = wire.offset ?: offset
        return SessionPage(
            sessions = sessions,
            total = total,
            limit = pageLimit,
            offset = pageOffset,
            hasMore = sessionHasMore(wire, total, pageOffset, sessions.size, pageLimit),
        )
    }

    /**
     * Server-wide session search. The dashboard may answer with the list envelope (`sessions`) or
     * the reference search envelope (`results` + `has_more`); rows map through the same projection,
     * deduplicated by id. [SessionPage.total] is the response total when supplied, otherwise the
     * number of unique rows returned.
     */
    suspend fun searchSessions(
        endpoint: Endpoint,
        query: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
        profile: String? = null,
        source: String? = null,
        excludeSources: String? = SESSION_LIST_EXCLUDE_SOURCES,
    ): SessionPage {
        require(query.isNotBlank()) { "Search query must not be blank" }
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        require(offset >= 0) { "offset must not be negative" }
        val body =
            getJson(
                endpoint,
                emptyList(),
                mapOf(
                    "q" to query,
                    "profile" to profile,
                    "source" to source,
                    "exclude_sources" to excludeSources,
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                ),
                basePath = "api/sessions/search",
            )
        val wire = decode<SessionListWire>(body)
        val sessions = sessionRows(wire)
        val total = wire.total ?: sessions.size
        val pageLimit = wire.limit ?: limit
        val pageOffset = wire.offset ?: offset
        val hasMore = sessionHasMore(wire, total, pageOffset, sessions.size, pageLimit)
        return SessionPage(
            sessions = sessions,
            total = total,
            limit = pageLimit,
            offset = pageOffset,
            hasMore = hasMore,
        )
    }

    suspend fun session(
        endpoint: Endpoint,
        id: String,
        profile: String? = null,
    ): SessionDetail =
        recoveringSession(endpoint, id, profile) { target ->
            sessionRaw(endpoint, target, profile)
        }

    private suspend fun sessionRaw(
        endpoint: Endpoint,
        id: String,
        profile: String?,
    ): SessionDetail {
        val body =
            getJson(
                endpoint,
                sessionPath(id),
                mapOf("profile" to profile),
            )
        val wire = decode<SessionDetailWire>(body)
        return SessionDetail(
            id = wire.session_id ?: id,
            sessionKey = wire.session_key,
            title = wire.title,
            status = wire.status,
            messageCount = wire.message_count.asIntOrNull(),
            inputTokens = wire.input_tokens.asLongOrNull(),
            outputTokens = wire.output_tokens.asLongOrNull(),
            updatedAtEpochMs =
                wire.last_active.asEpochMillisOrNull()
                    ?: wire.last_activity_at.asEpochMillisOrNull(),
        )
    }

    /** Stored transcript tip, not a runtime id; resume it before submitting a prompt. */
    suspend fun latestDescendant(
        endpoint: Endpoint,
        id: String,
        profile: String? = null,
    ): String {
        val body = getJson(endpoint, sessionPath(id) + "latest-descendant", mapOf("profile" to profile))
        return decode<LatestDescendantWire>(body).session_id?.takeIf { it.isNotBlank() }
            ?: throw ApiException(
                message = "Dashboard did not return the session's current id",
                kind = ApiErrorKind.INVALID_RESPONSE,
            )
    }

    suspend fun messages(
        endpoint: Endpoint,
        id: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
        order: String = "latest",
        includeCompacted: Boolean = true,
        profile: String? = null,
    ): MessagePage =
        recoveringSession(endpoint, id, profile) { target ->
            messagesRaw(endpoint, target, limit, offset, order, includeCompacted, profile)
        }

    private suspend fun messagesRaw(
        endpoint: Endpoint,
        id: String,
        limit: Int,
        offset: Int,
        order: String,
        includeCompacted: Boolean,
        profile: String?,
    ): MessagePage {
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        require(offset >= 0) { "offset must not be negative" }
        val body =
            getJson(
                endpoint,
                sessionPath(id) + "messages",
                mapOf(
                    "limit" to limit.toString(),
                    "offset" to offset.toString(),
                    "order" to order,
                    "include_compacted" to includeCompacted.toString(),
                    "profile" to profile,
                ),
            )
        val wire = decode<MessagesWire>(body)
        val total = wire.total ?: 0
        val pageOffset = wire.pagination?.offset ?: wire.offset ?: offset
        val pageLimit = wire.pagination?.limit ?: limit
        val messages =
            wire.messages.mapIndexed { index, message ->
                toTranscriptMessage(
                    message = message,
                    syntheticBase = pageOffset,
                    viewIndex = index,
                    around = false,
                )
            }
        val pageOrder =
            wire.pagination?.order?.takeIf { it.isNotBlank() }
                ?: wire.order?.takeIf { it.isNotBlank() }
                ?: order
        val (hasOlder, hasNewer) = messagePageEdges(wire, latest = isLatestOrder(pageOrder))
        return MessagePage(
            messages = messages,
            total = total,
            offset = pageOffset,
            limit = pageLimit,
            hasOlder = hasOlder,
            hasNewer = hasNewer,
        )
    }

    suspend fun messagesAround(
        endpoint: Endpoint,
        id: String,
        rowId: Int,
        limit: Int = DEFAULT_PAGE_SIZE,
        profile: String? = null,
    ): MessageWindow =
        recoveringSession(endpoint, id, profile) { target ->
            messagesAroundRaw(endpoint, target, rowId, limit, profile)
        }

    private suspend fun messagesAroundRaw(
        endpoint: Endpoint,
        id: String,
        rowId: Int,
        limit: Int,
        profile: String?,
    ): MessageWindow {
        require(limit in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        if (rowId < 0) {
            throw ApiException(
                message = "Older history is unavailable for this dashboard — reopen from the latest page",
                kind = ApiErrorKind.UNSUPPORTED,
            )
        }
        val body =
            getJson(
                endpoint,
                sessionPath(id) + listOf("messages", "around"),
                mapOf(
                    "row_id" to rowId.toString(),
                    "limit" to limit.toString(),
                    "profile" to profile,
                ),
            )
        val wire = decode<MessagesAroundWire>(body)
        val windowBase =
            wire.pagination?.offset?.takeIf { it > 0 }
                ?: rowId
        val messages =
            wire.messages.mapIndexed { index, message ->
                toTranscriptMessage(
                    message = message,
                    syntheticBase = windowBase,
                    viewIndex = index,
                    around = true,
                )
            }
        return MessageWindow(
            messages = messages,
            hasOlder = wire.pagination?.has_older ?: wire.has_older ?: false,
            hasNewer = wire.pagination?.has_newer ?: wire.has_newer ?: false,
            total = wire.pagination?.total ?: wire.total,
        )
    }

    /**
     * Rename only after the dashboard agrees; callers must not show the title before this returns.
     * Current dashboards refuse an unfenced PATCH (409 client_upgrade_required), so read the
     * session's mutation snapshot first and quote its counters.
     */
    suspend fun renameSession(
        endpoint: Endpoint,
        id: String,
        title: String,
    ) = recoveringSession(endpoint, id, null) { target ->
        renameSessionRaw(endpoint, target, title)
    }

    private suspend fun renameSessionRaw(
        endpoint: Endpoint,
        id: String,
        title: String,
    ) {
        sendFencedMutation(endpoint, id) { fence, requestId ->
            val payload =
                buildJsonObject {
                    put("title", title)
                    put("request_id", requestId)
                    put("expected_revision", fence.revision)
                    fence.generation?.let { put("expected_generation", it) }
                }.toString()
            Request
                .Builder()
                .url(sessionUrl(endpoint, id))
                .header("Accept", "application/json")
                .patch(payload.toRequestBody("application/json".toMediaType()))
        }
    }

    /** Delete only after the dashboard agrees; an empty successful body (204) is expected. */
    suspend fun deleteSession(
        endpoint: Endpoint,
        id: String,
    ) = recoveringSession(endpoint, id, null) { target ->
        deleteSessionRaw(endpoint, target)
    }

    private suspend fun deleteSessionRaw(
        endpoint: Endpoint,
        id: String,
    ) {
        sendFencedMutation(endpoint, id) { fence, requestId ->
            Request
                .Builder()
                .url(
                    sessionUrl(
                        endpoint,
                        id,
                        mapOf(
                            "request_id" to requestId,
                            "expected_revision" to fence.revisionText,
                            "expected_generation" to fence.generationText,
                        ),
                    ),
                ).header("Accept", "application/json")
                .delete()
        }
    }

    /**
     * Runs one whole session operation, recovering exactly once from a 404. Internal calls are the
     * raw variants, so the retry can never nest another recovery. A non-404 failure, a cancellation
     * or a failure of the recovery itself is surfaced as-is; a retry that still 404s becomes the
     * named session error for the id the caller held.
     */
    private suspend fun <T> recoveringSession(
        endpoint: Endpoint,
        id: String,
        profile: String?,
        operation: suspend (String) -> T,
    ): T {
        val canonical = canonicalSession?.invoke(id)?.takeIf { it.isNotBlank() } ?: id
        var firstFailure: ApiException? = null
        try {
            return operation(canonical)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            if (error.httpCode != 404) throw error
            firstFailure = error
        }
        val recovery = recoverSession ?: throw sessionNotFound(id, cause = firstFailure)
        val resolved =
            try {
                // The resolver sees the id the caller actually held; it applies its own aliases.
                recovery(endpoint, id, profile)
            } catch (error: CancellationException) {
                throw error
            } catch (error: ApiException) {
                if (error.httpCode == 404) canonical else throw error
            }
        try {
            return operation(resolved)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            if (error.httpCode == 404) throw sessionNotFound(id, resolved, error)
            throw error
        }
    }

    /**
     * Sends one fenced mutation. A relevant conflict (409 client_upgrade_required) re-reads the
     * snapshot and retries once with a fresh request id; a second conflict is the caller's cue to
     * reload. Any other failure propagates immediately and is never retried.
     */
    private suspend fun sendFencedMutation(
        endpoint: Endpoint,
        id: String,
        build: (MutationFence, String) -> Request.Builder,
    ) {
        var fence = mutationFence(endpoint, id)
        var conflicts = 0
        while (true) {
            val requestId = UUID.randomUUID().toString()
            if (sendMutation(build(fence, requestId).authorize()) == MutationOutcome.SUCCESS) return
            conflicts++
            if (conflicts >= MAX_MUTATION_ATTEMPTS) {
                throw ApiException(
                    message = "changed elsewhere — retry",
                    kind = ApiErrorKind.HTTP,
                    httpCode = 409,
                )
            }
            fence = mutationFence(endpoint, id)
        }
    }

    private suspend fun sendMutation(builder: Request.Builder): MutationOutcome =
        try {
            client.newCall(builder.build()).awaitResponse().use { response ->
                val body = response.readBody()
                when {
                    response.isSuccessful -> MutationOutcome.SUCCESS
                    response.code == 409 && body.contains(CLIENT_UPGRADE_REQUIRED) ->
                        MutationOutcome.UPGRADE_REQUIRED

                    else -> throw httpError(response.code)
                }
            }
        } catch (exception: IOException) {
            throw ApiException(
                message = "Dashboard unreachable — check address",
                kind = ApiErrorKind.NETWORK,
                cause = exception,
            )
        }

    /**
     * Owner counters a destructive write must quote. Missing or malformed counters are rejected
     * rather than silently dropping a fence. Generation is optional only when absent or null.
     */
    private suspend fun mutationFence(
        endpoint: Endpoint,
        id: String,
    ): MutationFence {
        val body = getJson(endpoint, sessionPath(id) + "mutation-snapshot", emptyMap())
        val wire = decode<SessionMutationSnapshotWire>(body)
        if (wire.exists != true) {
            val stale = wire.exists == false
            throw ApiException(
                message =
                    if (stale) {
                        "Session is no longer on the dashboard"
                    } else {
                        "Dashboard returned an incomplete session snapshot"
                    },
                kind = if (stale) ApiErrorKind.HTTP else ApiErrorKind.INVALID_RESPONSE,
                httpCode = if (stale) 404 else null,
            )
        }
        val revision =
            wire.runtime_revision.mutationCounterOrNull()
                ?: throw ApiException(
                    message = "Dashboard did not return the session's current revision",
                    kind = ApiErrorKind.INVALID_RESPONSE,
                )
        val generationElement = wire.runtime_generation?.takeUnless { it == JsonNull }
        val generation = generationElement.mutationCounterOrNull()
        if (generationElement != null && generation == null) {
            throw ApiException(
                message = "Dashboard returned an unexpected session snapshot",
                kind = ApiErrorKind.INVALID_RESPONSE,
            )
        }
        return MutationFence(
            revision = revision,
            generation = generation,
        )
    }

    /**
     * The profile's canonical session id arrives either as a bare string or as a session row.
     * Blank or absent values mean the profile has no canonical session.
     */
    private fun JsonElement?.canonicalSessionIdOrNull(): String? {
        val value =
            when (this) {
                is JsonObject -> this["session_id"].asStringOrNull() ?: this["id"].asStringOrNull()
                else -> asStringOrNull()
            }
        return value?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Snapshot counters arrive as JSON numbers or numeric strings; both round-trip unchanged and
     * arbitrary-length integer strings are kept rather than narrowed through Long parsing.
     */
    private fun JsonElement?.mutationCounterOrNull(): JsonElement? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive == JsonNull) return null
        val text = primitive.content
        return primitive.takeIf { text.isNotEmpty() && text.all { it in '0'..'9' } }
    }

    /**
     * Rows from either the list envelope (`sessions`) or the search envelope (`results`), ordered
     * and deduplicated by id because message-hit results can repeat one session. A response with
     * neither collection is malformed, so search callers can fall back to local filtering.
     */
    private fun sessionRows(wire: SessionListWire): List<SessionSummary> {
        val rows =
            wire.sessions ?: wire.results
                ?: throw ApiException(
                    message = "Dashboard returned an unexpected response",
                    kind = ApiErrorKind.INVALID_RESPONSE,
                )
        return rows
            .mapNotNull { item ->
                val id =
                    item.id.takeIf { it.isNotBlank() }
                        ?: item.session_id?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                SessionSummary(
                    id = id,
                    title = item.title ?: item.display_name ?: "(untitled)",
                    rawTitle = item.title,
                    source = item.source,
                    profile = item.profile,
                    preview = item.preview ?: item.snippet,
                    displayName = item.display_name,
                    model = item.model,
                    messageCount = item.message_count.asIntOrNull(),
                    status = item.status,
                    updatedAtEpochMs =
                        item.last_activity_at.asEpochMillisOrNull()
                            ?: item.last_active.asEpochMillisOrNull()
                            ?: item.started_at.asEpochMillisOrNull()
                            ?: item.session_started.asEpochMillisOrNull(),
                    createdAtEpochMs =
                        item.created_at.asEpochMillisOrNull()
                            ?: item.session_started.asEpochMillisOrNull()
                            ?: item.started_at.asEpochMillisOrNull(),
                    unread = item.unread.asLenientBooleanOrNull(),
                    pinned = item.pinned.asLenientBooleanOrNull() ?: false,
                    archived = item.archived.asLenientBooleanOrNull() ?: false,
                )
            }.distinctBy { it.id }
    }

    private fun pageHasMore(
        total: Int,
        offset: Int,
        returned: Int,
        limit: Int,
    ): Boolean =
        if (total > 0) {
            offset + returned < total
        } else {
            returned > 0 && returned >= limit
        }

    /**
     * Session rosters must stop when the dashboard says so: an explicit `has_more` (top-level or
     * under `pagination`) or a next cursor wins over totals and row counts. Only responses with no
     * paging metadata fall back to inferring from total/offset/returned.
     */
    private fun sessionHasMore(
        wire: SessionListWire,
        total: Int,
        offset: Int,
        returned: Int,
        limit: Int,
    ): Boolean {
        val pagination = wire.pagination
        val explicit =
            pagination?.has_more
                ?: wire.has_more
                ?: hasNextCursor(
                    pagination?.next_cursor ?: pagination?.cursor ?: wire.next_cursor ?: wire.cursor,
                    pagination?.next_offset ?: wire.next_offset,
                )
        return explicit ?: pageHasMore(total, offset, returned, limit)
    }

    /**
     * Directional edges for a messages page. Explicit per-direction flags win; `has_more` means
     * "more in the page's reading direction" — older for latest-first pages, newer for
     * chronological ones — and a nonblank next cursor (or next offset) is the same signal. Absent
     * metadata leaves both edges false; totals and row counts are never interpreted.
     */
    private fun messagePageEdges(
        wire: MessagesWire,
        latest: Boolean,
    ): Pair<Boolean, Boolean> {
        val pagination = wire.pagination
        val hasMore =
            pagination?.has_more
                ?: wire.has_more
                ?: hasNextCursor(
                    pagination?.next_cursor ?: pagination?.cursor ?: wire.next_cursor ?: wire.cursor,
                    pagination?.next_offset ?: wire.next_offset,
                )
        val more = hasMore == true
        val hasOlder = pagination?.has_older ?: wire.has_older ?: (latest && more)
        val hasNewer = pagination?.has_newer ?: wire.has_newer ?: (!latest && more)
        return hasOlder to hasNewer
    }

    /** Latest-first is the dashboard default; anything explicitly ascending is chronological. */
    private fun isLatestOrder(order: String): Boolean =
        when (order.trim().lowercase()) {
            "oldest", "asc", "ascending", "chronological" -> false
            else -> true
        }

    /** A present cursor or follow-up offset is pagination metadata; absence is no signal. */
    private fun hasNextCursor(
        cursor: String?,
        nextOffset: JsonElement?,
    ): Boolean? =
        when {
            !cursor.isNullOrBlank() -> true
            nextOffset != null && nextOffset !is JsonNull -> true
            else -> null
        }

    private suspend fun getJson(
        endpoint: Endpoint,
        path: List<String>,
        query: Map<String, String?>,
        basePath: String = "api/sessions",
    ): String {
        val urlBuilder = endpoint.buildUrl(basePath, query).newBuilder()
        path.forEach { urlBuilder.addPathSegment(it) }
        return send(
            Request
                .Builder()
                .url(urlBuilder.build().toString())
                .header("Accept", "application/json")
                .get()
                .authorize(),
        )
    }

    private suspend fun send(builder: Request.Builder): String =
        try {
            client.newCall(builder.build()).awaitResponse().use { response ->
                val body = response.readBody()
                if (!response.isSuccessful) throw httpError(response.code)
                body
            }
        } catch (exception: IOException) {
            throw ApiException(
                message = "Dashboard unreachable — check address",
                kind = ApiErrorKind.NETWORK,
                cause = exception,
            )
        }

    private fun Request.Builder.authorize(): Request.Builder =
        apply {
            tokenProvider()?.takeIf { it.isNotBlank() }?.let { token ->
                header("Authorization", "Bearer $token")
            }
        }

    /** One encoded path segment, so ids containing `/` or reserved characters stay one id. */
    private fun sessionUrl(
        endpoint: Endpoint,
        id: String,
        query: Map<String, String?> = emptyMap(),
    ): String {
        val builder = endpoint.buildUrl("api/sessions", query).newBuilder()
        sessionPath(id).forEach { builder.addPathSegment(it) }
        return builder.build().toString()
    }

    private inline fun <reified T> decode(body: String): T =
        try {
            json.decodeFromString<T>(body)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            throw ApiException(
                message = "Dashboard returned an unexpected response",
                kind = ApiErrorKind.INVALID_RESPONSE,
                cause = exception,
            )
        }

    private fun httpError(code: Int): ApiException {
        val kind = if (code == 401 || code == 403) ApiErrorKind.UNAUTHORIZED else ApiErrorKind.HTTP
        val message =
            when {
                code == 401 || code == 403 -> "Sign-in expired — reconnect from Setup"
                code == 404 -> "Not found on the dashboard (HTTP 404)"
                code == 429 -> "Dashboard busy — try again"
                code in 500..599 -> "Dashboard error (HTTP $code)"
                else -> "Dashboard returned HTTP $code"
            }
        return ApiException(message = message, kind = kind, httpCode = code)
    }

    private fun sessionPath(id: String): List<String> {
        require(id.isNotBlank()) { "Session id must not be blank" }
        return listOf(id)
    }

    /** The dashboard's own agent name; absent or malformed `ui_meta` falls back to the key. */
    private fun JsonElement?.hermesBotTitle(): String? {
        val meta = this as? JsonObject ?: return null
        val bots = meta["hermes-bots"] as? JsonObject ?: return null
        return bots.stringOrNull("title")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun toTranscriptMessage(
        message: MessageWire,
        syntheticBase: Int,
        viewIndex: Int,
        around: Boolean,
    ): TranscriptMessage {
        val rowId =
            message.id.asIntOrNull()?.takeIf { it > 0 }
                ?: syntheticRowId(
                    base = syntheticBase,
                    index = viewIndex,
                    around = around,
                )
        val displayReasoning =
            message.display_reasoning
                ?.takeIf { it is JsonPrimitive && it.isString }
                ?.let(::flattenText)
        val reasoning =
            storedReasoning(
                displayReasoning,
                message.reasoning?.let(::flattenText),
                message.reasoning_text?.let(::flattenText),
            )
        val tool =
            if (message.role == "tool" || message.type == "tool") {
                toolMetadata(message.content, message.tool_name?.takeIf { it.isNotBlank() } ?: message.name)
            } else {
                null
            }
        val clarifications = if (tool != null) toolClarifications(message.content) else emptyList()
        val secure = clarifications.any { it.secure }
        return TranscriptMessage(
            rowId = rowId,
            role = message.role.orEmpty(),
            text =
                if (secure) {
                    clarifications.joinToString("\n") {
                        it.question + (
                            it.answer?.let { answer ->
                                "\n$answer"
                            } ?: ""
                        )
                    }
                } else {
                    displayText(message.display_content, message.content)
                },
            reasoning = if (secure) null else reasoning,
            type = message.type,
            toolCallId = message.tool_call_id,
            timestampEpochMs = message.timestamp.asEpochMillisOrNull(),
            displayKind = message.display_kind,
            toolName = tool?.name,
            toolOutcome = tool?.outcome,
            toolCalls = toolCallNames(message.tool_calls),
            toolClarifications = clarifications,
            file = if (tool != null && !secure) detectFileResult(flattenText(message.content)) else null,
        )
    }

    /**
     * Missing ids become negative ids in two disjoint ranges, so a thread can hold latest-page and
     * around-window rows without duplicate Compose keys. The same page refetched maps to the same
     * synthetic id, which lets the reducer dedupe instead of duplicating.
     */
    private fun syntheticRowId(
        base: Int,
        index: Int,
        around: Boolean,
    ): Int {
        val rangeBase = if (around) AROUND_SYNTHETIC_BASE else 0L
        val value = rangeBase + base.coerceAtLeast(0).toLong() + index + 1L
        return -value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun displayText(
        preferred: JsonElement?,
        fallback: JsonElement?,
    ): String {
        val element = preferred?.takeUnless { it is JsonNull } ?: fallback
        return flattenText(element)
    }

    private fun flattenText(element: JsonElement?): String =
        when (element) {
            null, JsonNull -> ""
            is JsonPrimitive -> element.content
            is JsonArray ->
                element
                    .mapNotNull { part ->
                        when (part) {
                            is JsonPrimitive -> part.takeIf { it.isString }?.content
                            is JsonObject -> {
                                val type = part.stringOrNull("type")
                                if (type != null && type != "text") null else part.stringOrNull("text")
                            }

                            else -> null
                        }
                    }.joinToString("\n")
            is JsonObject -> element.stringOrNull("text") ?: element.toString()
        }

    companion object {
        const val DEFAULT_PAGE_SIZE: Int = 50
        const val MAX_PAGE_SIZE: Int = 500

        /** First Chats page across every profile; the aggregate route accepts up to 500. */
        const val CHAT_PAGE_SIZE: Int = 100

        /**
         * `GET /api/sessions` is bounded at `le=100` by the dashboard; a larger page is an HTTP 422.
         * Other transcript routes allow up to [MAX_PAGE_SIZE], so keep this separate.
         */
        const val SESSION_LIST_MAX: Int = 100

        /**
         * Sources the desktop sidebar hides from human-facing session lists (`SIDEBAR_EXCLUDED_SOURCES`,
         * minus the external-messaging sources the phone has no separate section for). Without this the
         * list fills with kanban runs, oneshot rows and subagent transcripts the web/desktop UI never shows.
         */
        const val SESSION_LIST_EXCLUDE_SOURCES: String = "acp,cron,kanban,oneshot,subagent,tool"

        private const val AROUND_SYNTHETIC_BASE: Long = 1_000_000_000L
        private const val MAX_MUTATION_ATTEMPTS: Int = 2
        private const val CLIENT_UPGRADE_REQUIRED: String = "client_upgrade_required"

        /** Dashboard plugin route owned by `gavdevs/hermes-usage`; the phone calls nothing else. */
        private const val QUOTA_PATH: String = "api/plugins/hermes-usage/quotas"
    }
}

/** Owner counters a fenced mutation quotes; elements keep the dashboard's number/string encoding. */
private data class MutationFence(
    val revision: JsonElement,
    val generation: JsonElement?,
) {
    val revisionText: String get() = (revision as JsonPrimitive).content
    val generationText: String? get() = (generation as? JsonPrimitive)?.content
}

private enum class MutationOutcome {
    SUCCESS,
    UPGRADE_REQUIRED,
}

@Serializable
private data class SessionMutationSnapshotWire(
    val session_id: String? = null,
    val exists: Boolean? = null,
    val runtime_revision: JsonElement? = null,
    val runtime_generation: JsonElement? = null,
)

@Serializable
private data class AudioTranscriptWire(
    val transcript: String,
)

@Serializable
private data class FileReadWire(
    val name: String? = null,
    val path: String? = null,
    val size: JsonElement? = null,
    val mime_type: String? = null,
    val data_url: String? = null,
)

@Serializable
private data class LatestDescendantWire(
    val session_id: String? = null,
)

@Serializable
private data class ProfilesWire(
    val profiles: List<ProfileWire> = emptyList(),
)

@Serializable
private data class ProfileWire(
    val name: String? = null,
    val path: String? = null,
    val is_default: JsonElement? = null,
    val model: String? = null,
    val provider: String? = null,
    val has_env: JsonElement? = null,
    val skill_count: JsonElement? = null,
    val gateway_running: JsonElement? = null,
    val description: String? = null,
    val canonical_session: JsonElement? = null,
    val ui_meta: JsonElement? = null,
)

@Serializable
private data class SessionListWire(
    val sessions: List<SessionWire>? = null,
    val results: List<SessionWire>? = null,
    val total: Int? = null,
    val limit: Int? = null,
    val offset: Int? = null,
    val has_more: Boolean? = null,
    val next_cursor: String? = null,
    val cursor: String? = null,
    val next_offset: JsonElement? = null,
    val pagination: SessionPaginationWire? = null,
    val profile_totals: Map<String, JsonElement>? = null,
)

@Serializable
private data class SessionPaginationWire(
    val has_more: Boolean? = null,
    val next_cursor: String? = null,
    val cursor: String? = null,
    val next_offset: JsonElement? = null,
)

@Serializable
private data class SessionWire(
    val id: String = "",
    val session_id: String? = null,
    val title: String? = null,
    val display_name: String? = null,
    val source: String? = null,
    val profile: String? = null,
    val preview: String? = null,
    val snippet: String? = null,
    val model: String? = null,
    val message_count: JsonElement? = null,
    val status: String? = null,
    val created_at: JsonElement? = null,
    val last_active: JsonElement? = null,
    val last_activity_at: JsonElement? = null,
    val session_started: JsonElement? = null,
    val started_at: JsonElement? = null,
    val unread: JsonElement? = null,
    val pinned: JsonElement? = null,
    val archived: JsonElement? = null,
)

@Serializable
private data class SessionDetailWire(
    val session_id: String? = null,
    val session_key: String? = null,
    val title: String? = null,
    val status: String? = null,
    val message_count: JsonElement? = null,
    val input_tokens: JsonElement? = null,
    val output_tokens: JsonElement? = null,
    val last_active: JsonElement? = null,
    val last_activity_at: JsonElement? = null,
)

@Serializable
private data class MessagesWire(
    val messages: List<MessageWire> = emptyList(),
    val total: Int? = null,
    val offset: Int? = null,
    val order: String? = null,
    val has_older: Boolean? = null,
    val has_newer: Boolean? = null,
    val has_more: Boolean? = null,
    val next_cursor: String? = null,
    val cursor: String? = null,
    val next_offset: JsonElement? = null,
    val pagination: PaginationWire? = null,
)

@Serializable
private data class MessagesAroundWire(
    val session_id: String? = null,
    val messages: List<MessageWire> = emptyList(),
    val total: Int? = null,
    val has_older: Boolean? = null,
    val has_newer: Boolean? = null,
    val pagination: AroundPaginationWire? = null,
)

@Serializable
private data class PaginationWire(
    val limit: Int? = null,
    val offset: Int? = null,
    val order: String? = null,
    val returned: Int? = null,
    val has_older: Boolean? = null,
    val has_newer: Boolean? = null,
    val has_more: Boolean? = null,
    val next_cursor: String? = null,
    val cursor: String? = null,
    val next_offset: JsonElement? = null,
)

@Serializable
private data class AroundPaginationWire(
    val row_id: Int? = null,
    val limit: Int? = null,
    val returned: Int? = null,
    val order: String? = null,
    val offset: Int? = null,
    val total: Int? = null,
    val has_older: Boolean? = null,
    val has_newer: Boolean? = null,
)

@Serializable
private data class MessageWire(
    val id: JsonElement? = null,
    val role: String? = null,
    val content: JsonElement? = null,
    val display_content: JsonElement? = null,
    val timestamp: JsonElement? = null,
    val type: String? = null,
    val reasoning: JsonElement? = null,
    val reasoning_text: JsonElement? = null,
    val display_reasoning: JsonElement? = null,
    val tool_call_id: String? = null,
    val display_kind: String? = null,
    val name: String? = null,
    val tool_name: String? = null,
    val tool_calls: JsonElement? = null,
)
