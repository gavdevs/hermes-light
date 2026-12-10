/*
 * Copyright 2026 LooseWireDev
 *
 * GENERATED FILE - DO NOT EDIT. Source: scripts/gen-canonical-models.py
 * Contract: contracts/canonical-methods.txt + the pinned hermes-gateway-v1 OpenRPC catalog.
 * Provenance of the catalog: tool/src/main/resources/contract/PROVENANCE.md
 */
package dev.loosewire.hermeslight.net.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** Method names from the pinned catalog; never type a wire method name by hand. */
object CanonicalMethods {
    const val RUNTIME_DESCRIBE = "runtime.describe"
    const val CLIENT_CAPABILITIES = "client.capabilities"
    const val CLIENT_HELLO = "client.hello"
    const val SESSION_CREATE = "session.create"
    const val SESSION_LIST = "session.list"
    const val SESSION_RESUME = "session.resume"
    const val SESSION_HISTORY = "session.history"
    const val SESSION_STATUS = "session.status"
    const val SESSION_EVENTS_SINCE = "session.events.since"
    const val SESSION_INTERRUPT = "session.interrupt"
    const val SESSION_STEER = "session.steer"
    const val PROMPT_SUBMIT = "prompt.submit"
    const val REQUEST_ANSWER = "request.answer"
    const val APPROVAL_RESPOND = "approval.respond"
    const val CLARIFY_RESPOND = "clarify.respond"
    const val MODEL_OPTIONS = "model.options"
    const val CONFIG_GET = "config.get"
    const val PROFILES_LIST = "profiles.list"
    const val COMMANDS_CATALOG = "commands.catalog"
    const val SESSION_MUTATE = "session.mutate"
}

/** `runtime.describe` params: an open contract object. */
typealias RuntimeDescribeParams = JsonObject

/** `runtime.describe` result (`runtimeDescribe`). Generated; do not edit. */
@Serializable
data class RuntimeDescribeResult(
    @SerialName("instance_id") val instanceId: String,
    @SerialName("profile_id") val profileId: String,
    @SerialName("authority_epoch") val authorityEpoch: Long,
    @SerialName("capabilities") val capabilities: List<String>,
    @SerialName("session_create") val sessionCreate: JsonElement,
    @SerialName("skin") val skin: JsonElement? = null,
)

/** `client.capabilities` params (`clientCapabilities`). Generated; do not edit. */
@Serializable
data class ClientCapabilitiesParams(
    @SerialName("server_requests") val serverRequests: Boolean? = null,
    @SerialName("desktop_local") val desktopLocal: Boolean? = null,
    @SerialName("client") val client: JsonElement? = null,
    @SerialName("device") val device: JsonElement? = null,
)

/** `client.capabilities` result (`clientCapabilities`). Generated; do not edit. */
@Serializable
data class ClientCapabilitiesResult(
    @SerialName("server_requests") val serverRequests: List<String>,
    @SerialName("declines_not_shown") val declinesNotShown: Boolean? = null,
    @SerialName("canonical_clarify_batch") val canonicalClarifyBatch: Boolean? = null,
    @SerialName("client_activity") val clientActivity: Boolean? = null,
    @SerialName("project_sessions_paging") val projectSessionsPaging: Boolean? = null,
    @SerialName("device_bridge") val deviceBridge: Boolean? = null,
)

/** `client.hello` params (`clientHello`). Generated; do not edit. */
@Serializable
data class ClientHelloParams(
    @SerialName("capabilities") val capabilities: JsonElement? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
    @SerialName("watermarks") val watermarks: JsonObject? = null,
    @SerialName("session_epochs") val sessionEpochs: JsonObject? = null,
    @SerialName("session_profiles") val sessionProfiles: JsonObject? = null,
)

/** `client.hello` result (`clientHello`). Generated; do not edit. */
@Serializable
data class ClientHelloResult(
    @SerialName("capabilities_result") val capabilitiesResult: JsonElement,
    @SerialName("skin_etag") val skinEtag: String? = null,
    @SerialName("per_session_replay") val perSessionReplay: List<JsonElement>? = null,
    @SerialName("open_requests") val openRequests: List<JsonElement>? = null,
)

/** `session.create` params (`sessionCreate`). Generated; do not edit. */
@Serializable
data class SessionCreateParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("source") val source: String? = null,
    @SerialName("cwd") val cwd: String? = null,
    @SerialName("row_cwd") val rowCwd: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("provider") val provider: String? = null,
    @SerialName("base_url") val baseUrl: String? = null,
    @SerialName("api_key") val apiKey: String? = null,
    @SerialName("toolsets") val toolsets: List<String>? = null,
    @SerialName("reasoning") val reasoning: String? = null,
    @SerialName("max_turns") val maxTurns: JsonElement? = null,
    @SerialName("ignore_rules") val ignoreRules: Boolean? = null,
    @SerialName("yolo") val yolo: Boolean? = null,
    @SerialName("safe_mode") val safeMode: Boolean? = null,
    @SerialName("ignore_user_config") val ignoreUserConfig: Boolean? = null,
    @SerialName("skills") val skills: List<String>? = null,
    @SerialName("checkpoints") val checkpoints: Boolean? = null,
    @SerialName("accept_hooks") val acceptHooks: Boolean? = null,
    @SerialName("pass_session_id") val passSessionId: Boolean? = null,
    @SerialName("editor") val editor: JsonObject? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("hidden") val hidden: Boolean? = null,
    @SerialName("follow_profile_config") val followProfileConfig: Boolean? = null,
    @SerialName("service_tier") val serviceTier: String? = null,
    @SerialName("cwd_explicit") val cwdExplicit: Boolean? = null,
    @SerialName("run_budget") val runBudget: Double? = null,
    @SerialName("verbose") val verbose: Boolean? = null,
    @SerialName("client_env") val clientEnv: JsonObject? = null,
    @SerialName("client") val client: JsonElement? = null,
)

/** `session.create` result (`sessionCreate`). Generated; do not edit. */
@Serializable
data class SessionCreateResult(
    @SerialName("session_id") val sessionId: String,
    @SerialName("stored_session_id") val storedSessionId: String,
    @SerialName("messages") val messages: List<JsonElement>,
    @SerialName("messages_omitted") val messagesOmitted: Boolean? = null,
    @SerialName("display_messages") val displayMessages: List<JsonElement>? = null,
    @SerialName("message_count") val messageCount: Long,
    @SerialName("running") val running: Boolean,
    @SerialName("authority_epoch") val authorityEpoch: Long,
    @SerialName("replay_epoch") val replayEpoch: String,
    @SerialName("last_sequence") val lastSequence: Long,
    @SerialName("subscription_id") val subscriptionId: String,
    @SerialName("revision") val revision: Long,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("pending") val pending: List<JsonElement>,
    @SerialName("queue_held") val queueHeld: Boolean? = null,
    @SerialName("prompts") val prompts: List<JsonElement>,
    @SerialName("info") val info: JsonElement,
    @SerialName("pending_connection") val pendingConnection: JsonElement? = null,
    @SerialName("todo_state") val todoState: JsonElement? = null,
    @SerialName("open_requests") val openRequests: List<JsonElement>? = null,
)

/** `session.list` params (`sessionList`). Generated; do not edit. */
@Serializable
data class SessionListParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("scope") val scope: String? = null,
    @SerialName("limit") val limit: Long? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("include_hidden") val includeHidden: Boolean? = null,
    @SerialName("workspace") val workspace: String? = null,
    @SerialName("picker") val picker: Boolean? = null,
    @SerialName("query") val query: String? = null,
    @SerialName("cursor") val cursor: String? = null,
)

/** `session.list` result (`sessionList`). Generated; do not edit. */
@Serializable
data class SessionListResult(
    @SerialName("sessions") val sessions: List<JsonElement>,
    @SerialName("scope") val scope: String,
    @SerialName("next_cursor") val nextCursor: String? = null,
)

/** `session.resume` params (`sessionResume`). Generated; do not edit. */
@Serializable
data class SessionResumeParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("latest") val latest: String? = null,
    @SerialName("workspace") val workspace: String? = null,
    @SerialName("source") val source: String? = null,
    @SerialName("editor") val editor: JsonObject? = null,
    @SerialName("api_key") val apiKey: String? = null,
    @SerialName("defer_history") val deferHistory: Boolean? = null,
    @SerialName("omit_messages") val omitMessages: Boolean? = null,
    @SerialName("cols") val cols: Long? = null,
    @SerialName("display_projection") val displayProjection: Boolean? = null,
)

/** `session.resume` result (`sessionResume`). Generated; do not edit. */
@Serializable
data class SessionResumeResult(
    @SerialName("session_id") val sessionId: String,
    @SerialName("stored_session_id") val storedSessionId: String,
    @SerialName("messages") val messages: List<JsonElement>,
    @SerialName("messages_omitted") val messagesOmitted: Boolean? = null,
    @SerialName("display_messages") val displayMessages: List<JsonElement>? = null,
    @SerialName("message_count") val messageCount: Long,
    @SerialName("running") val running: Boolean,
    @SerialName("authority_epoch") val authorityEpoch: Long,
    @SerialName("replay_epoch") val replayEpoch: String,
    @SerialName("last_sequence") val lastSequence: Long,
    @SerialName("subscription_id") val subscriptionId: String,
    @SerialName("revision") val revision: Long,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("pending") val pending: List<JsonElement>,
    @SerialName("queue_held") val queueHeld: Boolean? = null,
    @SerialName("prompts") val prompts: List<JsonElement>,
    @SerialName("info") val info: JsonElement,
    @SerialName("pending_connection") val pendingConnection: JsonElement? = null,
    @SerialName("todo_state") val todoState: JsonElement? = null,
    @SerialName("open_requests") val openRequests: List<JsonElement>? = null,
)

/** `session.history` params (`sessionHistory`). Generated; do not edit. */
@Serializable
data class SessionHistoryParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("profile") val profile: String? = null,
)

/** `session.history` result (`sessionHistory`). Generated; do not edit. */
@Serializable
data class SessionHistoryResult(
    @SerialName("count") val count: Long,
    @SerialName("messages") val messages: List<JsonElement>,
    @SerialName("fork_after_row_id") val forkAfterRowId: Long? = null,
)

/** `session.status` params (`sessionStatus`). Generated; do not edit. */
@Serializable
data class SessionStatusParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("profile") val profile: String? = null,
)

/** `session.status` result (`sessionStatus`). Generated; do not edit. */
@Serializable
data class SessionStatusResult(
    @SerialName("output") val output: String,
)

/** `session.events.since` params (`sessionEventsSince`). Generated; do not edit. */
@Serializable
data class SessionEventsSinceParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("session_id") val sessionId: String,
    @SerialName("last_sequence") val lastSequence: Long? = null,
    @SerialName("last_seen") val lastSeen: Long? = null,
    @SerialName("replay_epoch") val replayEpoch: String? = null,
)

/** `session.events.since` result (`sessionEventsSince`). Generated; do not edit. */
@Serializable
data class SessionEventsSinceResult(
    @SerialName("events") val events: List<JsonElement>,
    @SerialName("latest_seq") val latestSeq: Long,
    @SerialName("last_sequence") val lastSequence: Long,
    @SerialName("epoch") val epoch: String,
    @SerialName("replay_epoch") val replayEpoch: String,
    @SerialName("truncated") val truncated: Boolean,
    @SerialName("snapshot_required") val snapshotRequired: Boolean,
    @SerialName("count") val count: Long,
    @SerialName("open_requests") val openRequests: List<JsonElement>? = null,
)

/** `session.interrupt` params (`sessionInterrupt`). Generated; do not edit. */
@Serializable
data class SessionInterruptParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("session_id") val sessionId: String,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("hold_queue") val holdQueue: Boolean? = null,
)

/** `session.interrupt` result (`sessionInterrupt`). Generated; do not edit. */
@Serializable
data class SessionInterruptResult(
    @SerialName("ref") val ref: JsonElement,
    @SerialName("instance_id") val instanceId: String,
    @SerialName("authority_epoch") val authorityEpoch: Long,
    @SerialName("revision") val revision: Long,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("execution_state") val executionState: String,
)

/** `session.steer` params (`sessionSteer`). Generated; do not edit. */
@Serializable
data class SessionSteerParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("session_id") val sessionId: String,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("text") val text: String,
)

/** `session.steer` result: one of several contract shapes. */
typealias SessionSteerResult = JsonElement

/** `prompt.submit` params (`promptSubmit`). Generated; do not edit. */
@Serializable
data class PromptSubmitParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("session_id") val sessionId: String,
    @SerialName("text") val text: String,
    @SerialName("submission_id") val submissionId: String? = null,
    @SerialName("input_id") val inputId: String? = null,
    @SerialName("queued") val queued: Boolean? = null,
    @SerialName("attachments") val attachments: List<JsonElement>? = null,
    @SerialName("finite") val finite: Boolean? = null,
    @SerialName("unattended") val unattended: Boolean? = null,
    @SerialName("hermes_launched") val hermesLaunched: Boolean? = null,
    @SerialName("surface") val surface: String? = null,
    @SerialName("voice_context") val voiceContext: String? = null,
    @SerialName("interrupted") val interrupted: Boolean? = null,
    @SerialName("voice_turn") val voiceTurn: Boolean? = null,
    @SerialName("display_kind") val displayKind: String? = null,
    @SerialName("title_preview") val titlePreview: String? = null,
    @SerialName("turn_author") val turnAuthor: JsonElement? = null,
    @SerialName("api_text") val apiText: String? = null,
    @SerialName("model_override") val modelOverride: JsonElement? = null,
    @SerialName("clarify_batch") val clarifyBatch: Boolean? = null,
)

/** `prompt.submit` result: one of several contract shapes. */
typealias PromptSubmitResult = JsonElement

/** `request.answer` params (`requestAnswer`). Generated; do not edit. */
@Serializable
data class RequestAnswerParams(
    @SerialName("id") val id: String,
    @SerialName("result") val result: JsonObject,
    @SerialName("profile") val profile: String? = null,
)

/** `request.answer` result (`requestAnswer`). Generated; do not edit. */
@Serializable
data class RequestAnswerResult(
    @SerialName("status") val status: JsonElement,
)

/** `approval.respond` params (`approvalRespond`). Generated; do not edit. */
@Serializable
data class ApprovalRespondParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("session_id") val sessionId: String,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("prompt_id") val promptId: String,
    @SerialName("choice") val choice: String,
)

/** `approval.respond` result (`approvalRespond`). Generated; do not edit. */
@Serializable
data class ApprovalRespondResult(
    @SerialName("status") val status: String,
    @SerialName("prompt_id") val promptId: String,
)

/** `clarify.respond` params (`clarifyRespond`). Generated; do not edit. */
@Serializable
data class ClarifyRespondParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("execution_generation") val executionGeneration: Long,
    @SerialName("prompt_id") val promptId: String,
    @SerialName("answer") val answer: String,
)

/** `clarify.respond` result (`clarifyRespond`). Generated; do not edit. */
@Serializable
data class ClarifyRespondResult(
    @SerialName("status") val status: String,
    @SerialName("prompt_id") val promptId: String,
)

/** `model.options` params (`modelOptions`). Generated; do not edit. */
@Serializable
data class ModelOptionsParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("explicit_only") val explicitOnly: Boolean? = null,
    @SerialName("include_unconfigured") val includeUnconfigured: Boolean? = null,
    @SerialName("refresh") val refresh: Boolean? = null,
)

/** `model.options` result (`modelOptions`). Generated; do not edit. */
@Serializable
data class ModelOptionsResult(
    @SerialName("providers") val providers: List<JsonElement>,
    @SerialName("model") val model: String? = null,
    @SerialName("provider") val provider: String? = null,
)

/** `config.get` params (`configGet`). Generated; do not edit. */
@Serializable
data class ConfigGetParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("key") val key: String,
    @SerialName("cwd") val cwd: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
)

/** `config.get` result (`configGet`). Generated; do not edit. */
@Serializable
data class ConfigGetResult(
    @SerialName("value") val value: JsonElement? = null,
    @SerialName("display") val display: String? = null,
    @SerialName("tool_progress") val toolProgress: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("provider") val provider: String? = null,
    @SerialName("providers") val providers: List<JsonElement>? = null,
    @SerialName("home") val home: String? = null,
    @SerialName("cwd") val cwd: String? = null,
    @SerialName("branch") val branch: String? = null,
    @SerialName("config") val config: JsonObject? = null,
    @SerialName("prompt") val prompt: String? = null,
    @SerialName("mtime") val mtime: Double? = null,
    @SerialName("mcp_rev") val mcpRev: String? = null,
    @SerialName("key") val key: String? = null,
    @SerialName("scope") val scope: String? = null,
    @SerialName("options") val options: List<String>? = null,
)

/** `profiles.list` params (`profilesList`). Generated; do not edit. */
@Serializable
data class ProfilesListParams(
    @SerialName("profile") val profile: String? = null,
    @SerialName("include_sessions") val includeSessions: Boolean? = null,
)

/** `profiles.list` result (`profilesList`). Generated; do not edit. */
@Serializable
data class ProfilesListResult(
    @SerialName("profiles") val profiles: List<JsonElement>,
    @SerialName("bot_mode_protocol") val botModeProtocol: Boolean? = null,
    @SerialName("install_id") val installId: String? = null,
)

/** `commands.catalog` params (`commandsCatalog`). Generated; do not edit. */
@Serializable
data class CommandsCatalogParams(
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("profile") val profile: String? = null,
)

/** `commands.catalog` result (`commandsCatalog`). Generated; do not edit. */
@Serializable
data class CommandsCatalogResult(
    @SerialName("pairs") val pairs: List<JsonElement>? = null,
    @SerialName("sub") val sub: JsonObject? = null,
    @SerialName("canon") val canon: JsonObject? = null,
    @SerialName("commands") val commands: JsonObject? = null,
    @SerialName("categories") val categories: List<JsonElement>? = null,
    @SerialName("skills") val skills: JsonObject? = null,
    @SerialName("skill_count") val skillCount: Long? = null,
    @SerialName("warning") val warning: String? = null,
    @SerialName("plugin_discovery_error") val pluginDiscoveryError: String? = null,
    @SerialName("plugin_commands") val pluginCommands: JsonObject? = null,
    @SerialName("plugin_busy_commands") val pluginBusyCommands: List<String>? = null,
    @SerialName("retired") val retired: JsonObject? = null,
)

/** `session.mutate` params (`sessionMutate`). Generated; do not edit. */
@Serializable
data class SessionMutateParams(
    @SerialName("session_id") val sessionId: String,
    @SerialName("request_id") val requestId: String,
    @SerialName("expected_revision") val expectedRevision: Long,
    @SerialName("operation") val operation: String,
    @SerialName("payload") val payload: JsonObject,
    @SerialName("expected_generation") val expectedGeneration: Long? = null,
)

/** `session.mutate` result (`sessionMutate`). Generated; do not edit. */
@Serializable
data class SessionMutateResult(
    @SerialName("session_id") val sessionId: String,
    @SerialName("operation") val operation: String,
    @SerialName("revision") val revision: Long? = null,
)

/**
 * One encoding for every canonical frame: unknown owner fields are tolerated, absent optionals are
 * omitted, and defaults are not sent unless the caller set them.
 */
object CanonicalWire {
    val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = false
        }

    inline fun <reified T> decode(text: String): T = json.decodeFromString(text)

    inline fun <reified T> encode(value: T): JsonObject = json.encodeToJsonElement(value).jsonObject
}

object CanonicalSamples {
    const val RUNTIME_DESCRIBE_PARAMS = """
{}
"""
    const val RUNTIME_DESCRIBE_RESULT = """
{
  "instance_id": "x",
  "profile_id": "x",
  "authority_epoch": 0,
  "capabilities": [],
  "session_create": {}
}
"""
    const val CLIENT_CAPABILITIES_PARAMS = """
{}
"""
    const val CLIENT_CAPABILITIES_RESULT = """
{
  "server_requests": []
}
"""
    const val CLIENT_HELLO_PARAMS = """
{}
"""
    const val CLIENT_HELLO_RESULT = """
{
  "capabilities_result": {}
}
"""
    const val SESSION_CREATE_PARAMS = """
{}
"""
    const val SESSION_CREATE_RESULT = """
{
  "session_id": "x",
  "stored_session_id": "x",
  "messages": [],
  "message_count": 0,
  "running": false,
  "authority_epoch": 0,
  "replay_epoch": "x",
  "last_sequence": 0,
  "subscription_id": "x",
  "revision": 0,
  "execution_generation": 0,
  "pending": [],
  "prompts": [],
  "info": {}
}
"""
    const val SESSION_LIST_PARAMS = """
{}
"""
    const val SESSION_LIST_RESULT = """
{
  "sessions": [],
  "scope": "stored"
}
"""
    const val SESSION_RESUME_PARAMS = """
{}
"""
    const val SESSION_RESUME_RESULT = """
{
  "session_id": "x",
  "stored_session_id": "x",
  "messages": [],
  "message_count": 0,
  "running": false,
  "authority_epoch": 0,
  "replay_epoch": "x",
  "last_sequence": 0,
  "subscription_id": "x",
  "revision": 0,
  "execution_generation": 0,
  "pending": [],
  "prompts": [],
  "info": {}
}
"""
    const val SESSION_HISTORY_PARAMS = """
{
  "session_id": "x"
}
"""
    const val SESSION_HISTORY_RESULT = """
{
  "count": 0,
  "messages": []
}
"""
    const val SESSION_STATUS_PARAMS = """
{
  "session_id": "x"
}
"""
    const val SESSION_STATUS_RESULT = """
{
  "output": "x"
}
"""
    const val SESSION_EVENTS_SINCE_PARAMS = """
{
  "session_id": "x"
}
"""
    const val SESSION_EVENTS_SINCE_RESULT = """
{
  "events": [],
  "latest_seq": 0,
  "last_sequence": 0,
  "epoch": "x",
  "replay_epoch": "x",
  "truncated": false,
  "snapshot_required": false,
  "count": 0
}
"""
    const val SESSION_INTERRUPT_PARAMS = """
{
  "session_id": "x",
  "execution_generation": 0
}
"""
    const val SESSION_INTERRUPT_RESULT = """
{
  "ref": {},
  "instance_id": "x",
  "authority_epoch": 0,
  "revision": 0,
  "execution_generation": 0,
  "execution_state": "idle"
}
"""
    const val SESSION_STEER_PARAMS = """
{
  "session_id": "x",
  "execution_generation": 0,
  "text": "x"
}
"""
    const val SESSION_STEER_RESULT = """
{}
"""
    const val PROMPT_SUBMIT_PARAMS = """
{
  "session_id": "x",
  "text": "x"
}
"""
    const val PROMPT_SUBMIT_RESULT = """
{}
"""
    const val REQUEST_ANSWER_PARAMS = """
{
  "id": "x",
  "result": {}
}
"""
    const val REQUEST_ANSWER_RESULT = """
{
  "status": "ok"
}
"""
    const val APPROVAL_RESPOND_PARAMS = """
{
  "session_id": "x",
  "execution_generation": 0,
  "prompt_id": "x",
  "choice": "x"
}
"""
    const val APPROVAL_RESPOND_RESULT = """
{
  "status": "resolved",
  "prompt_id": "x"
}
"""
    const val CLARIFY_RESPOND_PARAMS = """
{
  "session_id": "x",
  "execution_generation": 0,
  "prompt_id": "x",
  "answer": "x"
}
"""
    const val CLARIFY_RESPOND_RESULT = """
{
  "status": "resolved",
  "prompt_id": "x"
}
"""
    const val MODEL_OPTIONS_PARAMS = """
{}
"""
    const val MODEL_OPTIONS_RESULT = """
{
  "providers": []
}
"""
    const val CONFIG_GET_PARAMS = """
{
  "key": "x"
}
"""
    const val CONFIG_GET_RESULT = """
{}
"""
    const val PROFILES_LIST_PARAMS = """
{}
"""
    const val PROFILES_LIST_RESULT = """
{
  "profiles": []
}
"""
    const val COMMANDS_CATALOG_PARAMS = """
{}
"""
    const val COMMANDS_CATALOG_RESULT = """
{}
"""
    const val SESSION_MUTATE_PARAMS = """
{
  "session_id": "x",
  "request_id": "x",
  "expected_revision": 0,
  "operation": "x",
  "payload": {}
}
"""
    const val SESSION_MUTATE_RESULT = """
{
  "session_id": "x",
  "operation": "x"
}
"""
}
