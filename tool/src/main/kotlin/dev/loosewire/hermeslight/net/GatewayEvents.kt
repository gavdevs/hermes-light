/*
 * Copyright 2026 LooseWireDev
 *
 * Gateway event names and payload fields are derived from Hermes Mobile
 * (https://github.com/Hy4ri/hermes-mobile), licensed under the Apache
 * License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight.net

import dev.loosewire.hermeslight.SECURE_ANSWER_MASK
import dev.loosewire.hermeslight.redactSecureAnswers
import dev.loosewire.hermeslight.secureQuestion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class ToolPhase {
    START,
    PROGRESS,
    COMPLETE,
    GENERATING,
}

enum class ApprovalKind {
    COMMAND,
    ACCESS,
    NETWORK,
}

data class ClarifyQuestion(
    val id: String,
    val question: String,
    val choices: List<String>,
    val multiSelect: Boolean,
    /** Never offer or echo [choices] as a visible answer; the editor masks typed input. */
    val secure: Boolean = false,
)

/**
 * One parsed server-push event. [sessionId] is present whenever the gateway included it, so the app
 * can route events to the open thread without re-parsing the raw frame.
 */
sealed interface GatewayEvent {
    val sessionId: String?

    data class Ready(
        val changeEvents: Boolean,
        val replayEpoch: String?,
    ) : GatewayEvent {
        override val sessionId: String? = null
    }

    data class SessionInfo(
        val status: String?,
        val title: String?,
        override val sessionId: String?,
        /** Resume-style prompt snapshot; the socket delivers these through the normal event path. */
        val clarifications: List<ClarifyRequested> = emptyList(),
        /** Session-authoritative model after a `/model` commit; absent when the event omits it. */
        val model: String? = null,
        val provider: String? = null,
        /** Owner counters the next fenced edit must quote. */
        val revision: Int? = null,
        val executionGeneration: Int? = null,
    ) : GatewayEvent

    data class SessionStatus(
        val status: String?,
        val running: Boolean?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class MessageStart(
        val turnId: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class MessageDelta(
        val text: String,
        override val sessionId: String?,
    ) : GatewayEvent

    data class MessageInterim(
        override val sessionId: String?,
        /** Interim text when the gateway sends it; null on segment-seal-only frames. */
        val text: String? = null,
    ) : GatewayEvent

    data class MessageComplete(
        val text: String,
        val reasoning: String?,
        val paused: Boolean,
        override val sessionId: String?,
    ) : GatewayEvent

    data class MessageDone(
        override val sessionId: String?,
    ) : GatewayEvent

    data class ReasoningDelta(
        val text: String,
        override val sessionId: String?,
    ) : GatewayEvent

    data class ReasoningAvailable(
        val text: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class Tool(
        val phase: ToolPhase,
        val name: String?,
        val detail: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class ApprovalRequested(
        val requestId: String?,
        val kind: ApprovalKind,
        val command: String?,
        val description: String?,
        val path: String?,
        val host: String?,
        val label: String?,
        val risk: String?,
        val choices: List<String>,
        override val sessionId: String?,
        /**
         * True only when the payload explicitly grants a blanket "always" choice (`allow_all`,
         * `all`, or `allow_permanent`, or an "always" entry in the provided choices). An explicit
         * false in any of those permission fields wins over a contradictory "always" choice.
         * Absent permission stays false; the UI never invents an Always row.
         */
        val allowAll: Boolean = false,
        /** Canonical owner prompt generation when present; approvals ignore it on legacy gateways. */
        val executionGeneration: Int? = null,
        /** Canonical owner prompt id (`prompt_id`), echoed by canonical approval.respond. */
        val promptId: String? = null,
        /** Requesting tool name when the dashboard sends it; never inferred from the command. */
        val toolName: String? = null,
    ) : GatewayEvent

    data class ApprovalPending(
        override val sessionId: String?,
    ) : GatewayEvent

    data class ApprovalReceived(
        val requestId: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    /**
     * `approval.cancelled`: the gateway dropped pending approvals because the turn was interrupted,
     * reaped, or torn down. The wait resolved as deny, not because the user refused. Absence from
     * `approval.pending` on reconnect is the other (query-only) settlement signal.
     */
    data class ApprovalCancelled(
        override val sessionId: String?,
        val storedSessionId: String? = null,
        val reason: String? = null,
        val cancelledCount: Int = 0,
        val requestIds: List<String> = emptyList(),
    ) : GatewayEvent

    data class ClarifyRequested(
        val clarifyId: String?,
        val questionId: String?,
        val text: String?,
        val options: List<String>,
        val multiSelect: Boolean,
        val questions: List<ClarifyQuestion>,
        override val sessionId: String?,
        /** Canonical owner prompt id (`prompt_id`), echoed by a canonical clarify.respond. */
        val promptId: String? = null,
        /** Canonical prompt fence (`execution_generation`); null on legacy gateways. */
        val executionGeneration: Int? = null,
        /** Replay-only locked answers; an empty value represents a server-accepted skip. */
        val lockedAnswers: Map<String, String> = emptyMap(),
        /** Requesting tool name when the dashboard sends it; never inferred from the question. */
        val toolName: String? = null,
        /** Requesting site/host when the dashboard sends it; never inferred from the question. */
        val host: String? = null,
        /** Request carries a secret question; its answers must never enter visible state. */
        val secure: Boolean = false,
    ) : GatewayEvent

    data class ClarifyExpired(
        val clarifyId: String?,
        val settled: Boolean,
        override val sessionId: String?,
    ) : GatewayEvent

    /**
     * `request.cancel`: the owner withdrew one open server→client request. Only the prompt with
     * this frame id closes; every other question stays answerable.
     */
    data class RequestCancelled(
        val requestId: String,
        val method: String?,
        val reason: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    /** The owner's replay window could not cover the gap; the caller resumes for a snapshot. */
    data class ReplayGap(
        val latestSequence: Long?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class Process(
        val type: String,
        val payload: JsonObject,
        override val sessionId: String?,
    ) : GatewayEvent

    data class Status(
        val kind: String?,
        val text: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class Done(
        override val sessionId: String?,
    ) : GatewayEvent

    data class Failure(
        val message: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class Notice(
        val text: String,
        val level: String?,
        val kind: String?,
        override val sessionId: String?,
    ) : GatewayEvent

    data class Change(
        val type: String,
    ) : GatewayEvent {
        override val sessionId: String? = null
    }

    data class Unknown(
        val type: String,
        val raw: String,
    ) : GatewayEvent {
        override val sessionId: String? = null
    }
}

data class GatewayRpcError(
    val code: Int?,
    val message: String?,
)

/** Classification of one inbound JSON-RPC frame. */
sealed interface ParsedFrame {
    data class Event(
        val event: GatewayEvent,
    ) : ParsedFrame

    data class Response(
        val id: String,
        val result: JsonElement?,
    ) : ParsedFrame

    data class ResponseError(
        val id: String,
        val error: GatewayRpcError,
    ) : ParsedFrame

    data class ServerRequest(
        val id: String,
        val method: String,
        val params: JsonObject,
        /**
         * Projection for approval/clarify requests the gateway expects a response to. The client
         * keeps `server_requests:false` and never answers the same id; the app answers with an
         * explicit approval.respond / clarify.respond call instead of dropping the prompt.
         */
        val event: GatewayEvent? = null,
    ) : ParsedFrame

    data class Invalid(
        val raw: String,
    ) : ParsedFrame
}

/**
 * Tolerant parser for the dashboard's JSON-RPC WebSocket.
 *
 * Regular RPC responses carry `id` without `method`; server-to-client requests carry both. Server
 * events arrive as `method: "event"` notifications whose `params.type` names the family and whose
 * `params.payload` carries the body. Unknown families become [GatewayEvent.Unknown]; malformed
 * frames become [ParsedFrame.Invalid]. The parser never throws.
 */
object GatewayEventParser {
    private val changeTypes =
        setOf(
            "cron.changed",
            "sessions.changed",
            "platforms.changed",
            "pairing.changed",
            "projects.changed",
        )

    private val liveStatuses =
        setOf(
            "starting",
            "waiting",
            "working",
            "streaming",
            "resuming",
        )

    private val serverRequestMethods =
        setOf(
            "approval.request",
            "approval.pending",
            "approval.received",
            "clarify.request",
            "clarify.expire",
            "clarify.settled",
        )

    /** Fields only a real approval prompt carries; a bare `approval.pending` refresh has none. */
    private val approvalPromptFields =
        setOf(
            "request_id",
            "prompt_id",
            "command",
            "description",
            "path",
            "host",
            "label",
            "risk",
            "kind",
            "choices",
            "tool_name",
            "allow_all",
            "allow_permanent",
            "allow_session",
            "smart_denied",
        )

    fun parse(
        raw: String,
        json: Json = hermesJson,
    ): ParsedFrame =
        try {
            parseFrame(raw, json)
        } catch (_: Exception) {
            ParsedFrame.Invalid(raw)
        }

    /** Still-open clarify prompts are returned separately from the replay event ring. */
    internal fun recoveredClarifications(
        result: JsonObject,
        sessionId: String?,
    ): List<GatewayEvent.ClarifyRequested> {
        if (sessionId.isNullOrBlank()) return emptyList()

        fun recover(
            payload: JsonObject,
            id: String? = null,
        ): GatewayEvent.ClarifyRequested? {
            val event = parseClarifyRequested(payload, sessionId, id)
            return event.takeIf {
                !it.clarifyId.isNullOrBlank() &&
                    (it.questions.isNotEmpty() || !it.text.isNullOrBlank() || it.options.isNotEmpty())
            }
        }

        // These are alternate representations of the same blocking prompt, not extra questions.
        result.objectOrNull("pending_clarify")?.let { payload ->
            recover(payload)?.let { return listOf(it) }
        }
        val open =
            (result["open_requests"] as? JsonArray).orEmpty().mapNotNull { item ->
                val request = item as? JsonObject ?: return@mapNotNull null
                val method = request.stringOrNull("method")
                if (method != "clarify" && method != "clarify.request") return@mapNotNull null
                val payload = request.objectOrNull("params") ?: return@mapNotNull null
                if (payload.stringOrNull("session_id") != sessionId) return@mapNotNull null
                recover(payload, request.stringOrNull("id"))
            }
        if (open.isNotEmpty()) return open
        return (result["prompts"] as? JsonArray).orEmpty().mapNotNull { item ->
            val prompt = item as? JsonObject ?: return@mapNotNull null
            if (prompt.stringOrNull("kind") != "clarify") return@mapNotNull null
            recover(prompt)
        }
    }

    /**
     * Recover a waiting approval from a `session.resume` snapshot.
     *
     * `approval.pending` names an approval but carries none of the fences the canonical
     * `approval.respond` frame needs, so an approval learned only from that projection can never be
     * answered. The resume snapshot is the surface that still holds them: its `prompts` array and
     * an `open_requests` entry carry `prompt_id` with `execution_generation`, the same pair the
     * clarify recovery above reads. A payload missing either fence is not recovered — the card
     * stays, and the press states why it cannot be answered.
     */
    internal fun recoveredApprovals(
        result: JsonObject,
        sessionId: String?,
    ): List<GatewayEvent.ApprovalRequested> {
        if (sessionId.isNullOrBlank()) return emptyList()

        fun recover(payload: JsonObject): GatewayEvent.ApprovalRequested? =
            parseApprovalRequested(payload, sessionId).takeIf {
                !it.requestId.isNullOrBlank() && !it.promptId.isNullOrBlank() && it.executionGeneration != null
            }

        // Alternate representations of the same waiting prompt; each is kept only when the payload
        // still carries both answer fences.
        result.objectOrNull("pending_approval")?.let { payload ->
            recover(payload)?.let { return listOf(it) }
        }
        val open =
            (result["open_requests"] as? JsonArray).orEmpty().mapNotNull { item ->
                val request = item as? JsonObject ?: return@mapNotNull null
                val method = request.stringOrNull("method")
                if (method != "approval" && method != "approval.request") return@mapNotNull null
                val payload = request.objectOrNull("params") ?: return@mapNotNull null
                if (payload.stringOrNull("session_id") != sessionId) return@mapNotNull null
                recover(payload)
            }
        if (open.isNotEmpty()) return open
        return (result["prompts"] as? JsonArray).orEmpty().mapNotNull { item ->
            val prompt = item as? JsonObject ?: return@mapNotNull null
            if (prompt.stringOrNull("kind") != "approval") return@mapNotNull null
            recover(prompt)
        }
    }

    /** One `session.events.since` answer: the missed events and any prompts still open. */
    data class ReplayWindow(
        val events: List<GatewayEvent>,
        val openRequests: List<GatewayEvent>,
        val latestSequence: Long,
        val truncated: Boolean,
        val snapshotRequired: Boolean,
    )

    internal fun replayWindow(
        result: JsonObject,
        sessionId: String,
    ): ReplayWindow {
        val events =
            (result["events"] as? JsonArray).orEmpty().mapNotNull { item ->
                val event = item as? JsonObject ?: return@mapNotNull null
                val type = event.stringOrNull("type") ?: return@mapNotNull null
                parseEvent(type, event, event.toString())
            }
        val open =
            (result["open_requests"] as? JsonArray).orEmpty().mapNotNull { item ->
                val request = item as? JsonObject ?: return@mapNotNull null
                val method = request.stringOrNull("method") ?: return@mapNotNull null
                if (method !in setOf("approval", "clarify")) return@mapNotNull null
                val id = request.stringOrNull("id") ?: return@mapNotNull null
                val params = request.objectOrNull("params") ?: JsonObject(emptyMap())
                projectServerRequestEvent(method, params, request.toString(), id)
            }
        val truncated = result.booleanOrNull("truncated") ?: false
        val snapshotRequired = result.booleanOrNull("snapshot_required") ?: false
        val latest = result.longOrNull("latest_seq") ?: 0L
        val eventsWithGap = events + if (truncated || snapshotRequired) listOf(GatewayEvent.ReplayGap(latest, sessionId)) else emptyList()
        return ReplayWindow(eventsWithGap, open, latest, truncated, snapshotRequired)
    }

    /**
     * The live turn a resume snapshot carries, projected as the events that rebuild its bubbles.
     * The user row comes from the persisted transcript; only assistant text is emitted, so a
     * reconnect cannot duplicate the prompt. A non-human `display_kind` is not shown at all.
     */
    internal fun inflightEvents(
        snapshot: JsonObject,
        sessionId: String?,
    ): List<GatewayEvent> {
        if (sessionId.isNullOrBlank()) return emptyList()
        val inflight = snapshot.objectOrNull("inflight")
        if (inflight != null) {
            val displayKind = inflight.stringOrNull("display_kind")
            if (displayKind == "hidden") return emptyList()
            val assistant = inflight.stringOrNull("assistant").orEmpty()
            val user = inflight.stringOrNull("user").orEmpty()
            val streaming = inflight.booleanOrNull("streaming") ?: false
            val error = inflight.stringOrNull("error")
            val result = mutableListOf<GatewayEvent>()
            if (user.isNotBlank() || assistant.isNotBlank()) {
                result += GatewayEvent.MessageStart(turnId = null, sessionId = sessionId)
                if (assistant.isNotBlank()) result += GatewayEvent.MessageDelta(assistant, sessionId)
            }
            if (!streaming) {
                when {
                    error != null -> result += GatewayEvent.Failure(error, sessionId)
                    result.isNotEmpty() -> result += GatewayEvent.Done(sessionId)
                }
            }
            return result
        }
        val started =
            (snapshot["pending"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.any {
                it.stringOrNull("status") == "started"
            }
        if (!started) return emptyList()
        return listOf(GatewayEvent.MessageStart(turnId = null, sessionId = sessionId))
    }

    private fun parseFrame(
        raw: String,
        json: Json,
    ): ParsedFrame {
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return ParsedFrame.Invalid(raw)
        val method = root.stringOrNull("method")
        val id = root.stringOrNull("id") ?: root["id"].asLongOrNull()?.toString()

        if (id != null && method != null) {
            val params = root.objectOrNull("params") ?: JsonObject(emptyMap())
            return ParsedFrame.ServerRequest(
                id = id,
                method = method,
                params = params,
                event = projectServerRequestEvent(method, params, raw, id),
            )
        }
        if (id != null) {
            val error = root.objectOrNull("error")
            if (error != null) {
                return ParsedFrame.ResponseError(
                    id = id,
                    error =
                        GatewayRpcError(
                            code = error.intOrNull("code"),
                            message = error.stringOrNull("message"),
                        ),
                )
            }
            return ParsedFrame.Response(id = id, result = root["result"])
        }

        val params = root.objectOrNull("params") ?: return ParsedFrame.Invalid(raw)
        val type =
            params.stringOrNull("type")
                ?: method?.takeIf { it != "event" }
                ?: return ParsedFrame.Invalid(raw)
        return ParsedFrame.Event(parseEvent(type, params, raw))
    }

    /**
     * The client advertises `server_requests: false`, but an older or forgetful gateway can still
     * send a same-id request. Approval and clarify requests are projected to the same events as
     * their notification form so the app can answer them explicitly; no response frame is sent.
     */
    private fun projectServerRequestEvent(
        method: String,
        params: JsonObject,
        raw: String,
        requestId: String,
    ): GatewayEvent? {
        // Same-id server requests name the prompt family `approval`/`clarify`; the push event
        // vocabulary appends `.request`, so both forms project to one event.
        val type =
            when (method) {
                "approval" -> "approval.request"
                "clarify" -> "clarify.request"
                else -> method
            }
        if (type !in serverRequestMethods) return null
        val envelope =
            JsonObject(
                params +
                    mapOf(
                        "type" to JsonPrimitive(type),
                        "payload" to params,
                    ),
            )
        return parseEvent(type, envelope, raw, requestId)
    }

    private fun parseEvent(
        type: String,
        params: JsonObject,
        raw: String,
        outerRequestId: String? = null,
    ): GatewayEvent {
        // Canonical notifications wrap the body in `payload`; older/plain frames put the same
        // fields directly in `params`. Merge both, letting an object payload win, so neither a
        // direct notification nor a partially wrapped one loses a prompt field.
        val payload = params.objectOrNull("payload")?.let { JsonObject(params + it) } ?: params
        val sessionId =
            params.stringOrNull("session_id")
                ?: payload.stringOrNull("session_id")
                ?: payload.stringOrNull("stored_session_id")

        return when (type) {
            "gateway.ready" ->
                GatewayEvent.Ready(
                    changeEvents = payload.booleanOrNull("change_events") ?: false,
                    replayEpoch = payload.stringOrNull("replay_epoch"),
                )

            "session.info" -> {
                val info = payload.objectOrNull("info")
                GatewayEvent.SessionInfo(
                    status = payload.stringOrNull("status"),
                    title = payload.stringOrNull("title"),
                    sessionId = sessionId,
                    clarifications = recoveredClarifications(payload, sessionId),
                    model = payload.stringOrNull("model") ?: info?.stringOrNull("model"),
                    provider = payload.stringOrNull("provider") ?: info?.stringOrNull("provider"),
                    revision = payload.intOrNull("revision"),
                    executionGeneration = payload.intOrNull("execution_generation"),
                )
            }

            "request.cancel" ->
                GatewayEvent.RequestCancelled(
                    requestId = payload.stringOrNull("id") ?: return GatewayEvent.Unknown(type, raw),
                    method = payload.stringOrNull("method"),
                    reason = payload.stringOrNull("reason"),
                    sessionId = sessionId,
                )

            "session.status" -> {
                val status = payload.stringOrNull("status")
                GatewayEvent.SessionStatus(
                    status = status,
                    running = status?.lowercase()?.let { it in liveStatuses },
                    sessionId = sessionId,
                )
            }

            "message.start" ->
                GatewayEvent.MessageStart(
                    turnId = payload.stringOrNull("turn_id"),
                    sessionId = sessionId,
                )

            "message.token", "message.delta" ->
                GatewayEvent.MessageDelta(
                    text = eventText(payload, params),
                    sessionId = sessionId,
                )

            "message.interim" ->
                GatewayEvent.MessageInterim(
                    sessionId = sessionId,
                    text = eventText(payload, params).takeIf { it.isNotEmpty() },
                )

            "message.complete" ->
                GatewayEvent.MessageComplete(
                    text = eventText(payload, params),
                    reasoning = payload.stringOrNull("reasoning"),
                    paused = payload.booleanOrNull("paused") ?: false,
                    sessionId = sessionId,
                )

            "message.done" -> GatewayEvent.MessageDone(sessionId = sessionId)

            "thinking.delta", "reasoning.delta", "reasoning" ->
                GatewayEvent.ReasoningDelta(
                    text = eventText(payload, params),
                    sessionId = sessionId,
                )

            "reasoning.available" ->
                GatewayEvent.ReasoningAvailable(
                    text = payload.stringOrNull("text"),
                    sessionId = sessionId,
                )

            "tool.start" ->
                GatewayEvent.Tool(
                    phase = ToolPhase.START,
                    name = payload.stringOrNull("name"),
                    detail = payload.stringOrNull("description"),
                    sessionId = sessionId,
                )

            "tool.progress" ->
                GatewayEvent.Tool(
                    phase = ToolPhase.PROGRESS,
                    name = payload.stringOrNull("name"),
                    detail = payload.stringOrNull("preview"),
                    sessionId = sessionId,
                )

            "tool.generating" ->
                GatewayEvent.Tool(
                    phase = ToolPhase.GENERATING,
                    name = payload.stringOrNull("name"),
                    detail = null,
                    sessionId = sessionId,
                )

            "tool.complete" ->
                GatewayEvent.Tool(
                    phase = ToolPhase.COMPLETE,
                    name = payload.stringOrNull("name"),
                    detail =
                        payload.stringOrNull("summary")
                            ?: payload.stringOrNull("error")
                            ?: payload.stringOrNull("description"),
                    sessionId = sessionId,
                )

            "tool.output_risk" ->
                GatewayEvent.Tool(
                    phase = ToolPhase.PROGRESS,
                    name = payload.stringOrNull("name"),
                    detail = payload.stringOrNull("risk"),
                    sessionId = sessionId,
                )

            "approval.request" -> parseApprovalRequested(payload, sessionId, outerRequestId)
            "approval.pending" -> parseApprovalPending(payload, sessionId, outerRequestId)
            "approval.cancelled" -> {
                val requestIds = stringList(payload["request_ids"])
                val storedSessionId = payload.stringOrNull("stored_session_id")
                GatewayEvent.ApprovalCancelled(
                    // App state is keyed by the stored REST id, so prefer it over a runtime id.
                    sessionId = storedSessionId ?: sessionId,
                    storedSessionId = storedSessionId,
                    reason = payload.stringOrNull("reason"),
                    cancelledCount = payload.intOrNull("cancelled_count") ?: requestIds.size,
                    requestIds = requestIds,
                )
            }
            "approval.received" ->
                GatewayEvent.ApprovalReceived(
                    requestId = payload.stringOrNull("request_id"),
                    sessionId = sessionId,
                )

            "clarify.request" -> parseClarifyRequested(payload, sessionId, outerRequestId)
            "clarify.expire" ->
                GatewayEvent.ClarifyExpired(
                    clarifyId = clarifyId(payload, outerRequestId),
                    settled = false,
                    sessionId = sessionId,
                )

            "clarify.settled" ->
                GatewayEvent.ClarifyExpired(
                    clarifyId = clarifyId(payload, outerRequestId),
                    settled = true,
                    sessionId = sessionId,
                )

            "error" ->
                GatewayEvent.Failure(
                    message =
                        payload.stringOrNull("message")
                            ?: payload.stringOrNull("error")
                            ?: params.stringOrNull("message")
                            ?: params.stringOrNull("error"),
                    sessionId = sessionId,
                )

            "done" -> GatewayEvent.Done(sessionId = sessionId)

            "status.update" ->
                GatewayEvent.Status(
                    kind = payload.stringOrNull("kind"),
                    text = payload.stringOrNull("text"),
                    sessionId = sessionId,
                )

            "notification.show" -> {
                val text = payload.stringOrNull("text")
                if (text.isNullOrBlank()) {
                    GatewayEvent.Unknown(type, raw)
                } else {
                    GatewayEvent.Notice(
                        text = text,
                        level = payload.stringOrNull("level"),
                        kind = payload.stringOrNull("kind"),
                        sessionId = sessionId,
                    )
                }
            }

            in changeTypes -> GatewayEvent.Change(type)

            else -> {
                if (type.startsWith("process.")) {
                    GatewayEvent.Process(type = type, payload = payload, sessionId = sessionId)
                } else {
                    GatewayEvent.Unknown(type, raw)
                }
            }
        }
    }

    /**
     * A push `approval.pending` can carry the request body (recovered prompt); a bare refresh asks
     * the client to re-read the pending snapshot and stays a notice-only event.
     */
    private fun parseApprovalPending(
        payload: JsonObject,
        sessionId: String?,
        outerRequestId: String?,
    ): GatewayEvent =
        if (hasApprovalPromptBody(payload)) {
            parseApprovalRequested(payload, sessionId, outerRequestId)
        } else {
            GatewayEvent.ApprovalPending(sessionId = sessionId)
        }

    private fun hasApprovalPromptBody(payload: JsonObject): Boolean =
        approvalPromptFields.any { field ->
            when (val value = payload[field]) {
                null, is JsonNull -> false
                is JsonArray -> value.isNotEmpty()
                is JsonObject -> value.isNotEmpty()
                is JsonPrimitive -> value.isString && value.content.isNotBlank()
                else -> false
            }
        }

    private fun parseApprovalRequested(
        payload: JsonObject,
        sessionId: String?,
        outerRequestId: String? = null,
    ): GatewayEvent.ApprovalRequested {
        val rawKind = payload.stringOrNull("kind")?.lowercase()
        val kind =
            when (rawKind) {
                "access" -> ApprovalKind.ACCESS
                "network" -> ApprovalKind.NETWORK
                else -> ApprovalKind.COMMAND
            }
        val rawChoices = stringList(payload["choices"])
        val smartDenied = payload.booleanOrNull("smart_denied")
        val allowSession = payload.booleanOrNull("allow_session")
        val explicitAllowAll = payload.booleanOrNull("allow_all")
        val explicitAll = payload.booleanOrNull("all")
        val explicitAllowPermanent = payload.booleanOrNull("allow_permanent")
        // Only explicit permission counts: a bare request never offers "always". An explicit
        // false must not be overridden by a contradictory "always" entry in the choices.
        val explicitlyDenied =
            explicitAllowAll == false || explicitAll == false || explicitAllowPermanent == false
        val explicitlyGranted =
            explicitAllowAll == true || explicitAll == true || explicitAllowPermanent == true
        val choicesAlways = rawChoices.any { it.equals("always", ignoreCase = true) }
        val allowAll =
            smartDenied != true &&
                (explicitlyGranted || (!explicitlyDenied && choicesAlways))
        val providedChoices =
            if (allowAll) {
                rawChoices
            } else {
                rawChoices.filterNot { it.equals("always", ignoreCase = true) }
            }
        val choices =
            providedChoices.ifEmpty {
                if (smartDenied == true) {
                    listOf("once", "deny")
                } else {
                    buildList {
                        add("once")
                        if (allowSession == true) add("session")
                        if (allowAll) add("always")
                        add("deny")
                    }
                }
            }
        return GatewayEvent.ApprovalRequested(
            requestId =
                payload.stringOrNull("request_id")?.takeIf { it.isNotBlank() }
                    ?: payload.stringOrNull("prompt_id")?.takeIf { it.isNotBlank() }
                    ?: outerRequestId?.takeIf { it.isNotBlank() },
            kind = kind,
            command = payload.stringOrNull("command"),
            description = payload.stringOrNull("description"),
            path = payload.stringOrNull("path"),
            host = payload.stringOrNull("host"),
            label = payload.stringOrNull("label"),
            risk = payload.stringOrNull("risk"),
            choices = choices,
            sessionId = sessionId,
            allowAll = allowAll,
            executionGeneration = payload.intOrNull("execution_generation"),
            promptId = payload.stringOrNull("prompt_id")?.takeIf { it.isNotBlank() },
            toolName = payload.stringOrNull("tool_name"),
        )
    }

    private fun parseClarifyRequested(
        payload: JsonObject,
        sessionId: String?,
        outerRequestId: String? = null,
    ): GatewayEvent.ClarifyRequested {
        val legacyText =
            payload.stringOrNull("question") ?: payload.stringOrNull("text")
        val payloadSecure = secureQuestion(legacyText, payload)
        val rawQuestions = payload["questions"] as? JsonArray
        val questions =
            rawQuestions
                ?.mapIndexedNotNull { index, item ->
                    val question = item as? JsonObject ?: return@mapIndexedNotNull null
                    val text = question.stringOrNull("question") ?: return@mapIndexedNotNull null
                    ClarifyQuestion(
                        id = question.stringOrNull("qid") ?: "q$index",
                        question = text,
                        choices = stringList(question["choices_offered"] ?: question["choices"]),
                        multiSelect = question.booleanOrNull("multi_select") ?: false,
                        secure = payloadSecure || secureQuestion(text, question),
                    )
                }.orEmpty()
        val primary = questions.firstOrNull()
        val legacyOptions = stringList(payload["choices_offered"] ?: payload["choices"] ?: payload["options"])
        val text =
            when {
                questions.size > 1 ->
                    questions
                        .mapIndexed { index, question -> "${index + 1}. ${question.question}" }
                        .joinToString("\n\n")
                primary != null -> primary.question
                else -> legacyText
            }
        val secure = payloadSecure || questions.any { it.secure }
        val lockedAnswers =
            stringMap(payload["answers"] ?: payload["locked_answers"]).let { answers ->
                if (questions.any { it.secure }) {
                    redactSecureAnswers(questions, answers)
                } else if (secure) {
                    answers.mapValues { (_, answer) -> if (answer.isEmpty()) answer else SECURE_ANSWER_MASK }
                } else {
                    answers
                }
            }
        return GatewayEvent.ClarifyRequested(
            clarifyId = clarifyId(payload, outerRequestId),
            questionId =
                primary?.id
                    ?: payload.stringOrNull("qid")
                    ?: payload.stringOrNull("question_id"),
            text = text,
            options = primary?.choices ?: legacyOptions,
            multiSelect = primary?.multiSelect ?: payload.booleanOrNull("multi_select") ?: false,
            questions = questions,
            sessionId = sessionId,
            promptId = payload.stringOrNull("prompt_id")?.takeIf { it.isNotBlank() },
            executionGeneration = payload.intOrNull("execution_generation"),
            lockedAnswers = lockedAnswers,
            toolName = payload.stringOrNull("tool_name"),
            host = payload.stringOrNull("host"),
            secure = secure,
        )
    }

    /** Retain null/skipped answer keys so replay cannot offer an already-closed question again. */
    private fun stringMap(element: JsonElement?): Map<String, String> =
        (element as? JsonObject)
            ?.mapNotNull { (key, value) ->
                when (value) {
                    kotlinx.serialization.json.JsonNull -> key to ""
                    else -> value.asStringOrNull()?.let { key to it }
                }
            }?.toMap()
            .orEmpty()

    private fun clarifyId(
        payload: JsonObject,
        outerRequestId: String?,
    ): String? =
        payload.stringOrNull("clarify_id")?.takeIf { it.isNotBlank() }
            ?: payload.stringOrNull("request_id")?.takeIf { it.isNotBlank() }
            ?: payload.stringOrNull("prompt_id")?.takeIf { it.isNotBlank() }
            ?: outerRequestId?.takeIf { it.isNotBlank() }

    private fun eventText(
        payload: JsonObject,
        params: JsonObject,
    ): String =
        payload.stringOrNull("text")
            ?: payload.stringOrNull("delta")
            ?: payload.stringOrNull("content")
            ?: params.stringOrNull("text")
            ?: ""

    private fun stringList(element: JsonElement?): List<String> =
        (element as? JsonArray)?.mapNotNull { part ->
            (part as? JsonPrimitive)?.takeIf { it.isString }?.content
        } ?: emptyList()
}
