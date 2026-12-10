/*
 * Copyright 2026 LooseWireDev
 *
 * Metadata-only diagnostics ring. Entries are deliberately low-entropy state transitions: no
 * request params, credentials, gateway reply text, prompts, transcripts, or user-entered text ever
 * enter the ring. The report is a single plain payload so it can be shared in one turn.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayRpcException
import dev.loosewire.hermeslight.net.GatewayState
import dev.loosewire.hermeslight.net.RpcFailureKind
import dev.loosewire.hermeslight.voice.Listener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import java.net.URI
import java.time.Instant

/** Maximum metadata entries retained by [DiagnosticsBuffer]; shared by the UI event view. */
const val DIAGNOSTICS_BUFFER_CAPACITY = 200

/** One metadata-only ring entry. [detail] is always a bounded, app-generated identifier. */
data class DiagnosticEvent(
    val timestampMillis: Long,
    val category: String,
    val detail: String,
) {
    fun line(): String = "${Instant.ofEpochMilli(timestampMillis)} $category $detail"
}

/**
 * Bounded, thread-safe diagnostics ring for the last [DIAGNOSTICS_BUFFER_CAPACITY] metadata
 * transitions.
 *
 * Arbitrary gateway error prose is intentionally dropped: an error message can echo request text
 * or user content even when it matches no known parameter, so the RPC entry records only the
 * method, failure kind, numeric code, and a trusted category. [revision] changes only when an entry
 * is appended; repeated connection/voice state is coalesced so status callbacks cannot churn
 * the UI. Page loads and RPC outcomes are occurrences and are always retained.
 */
class DiagnosticsBuffer(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val events = ArrayDeque<DiagnosticEvent>(DIAGNOSTICS_BUFFER_CAPACITY)
    private val _revision = MutableStateFlow(0L)
    private var lastConnection: String? = null
    private var lastVoice: String? = null

    /** Monotonic counter that advances only when the ring's metadata actually changes. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    val eventCount: Int
        get() = synchronized(lock) { events.size }

    /** Oldest-to-newest copy of the ring, at most [DIAGNOSTICS_BUFFER_CAPACITY] entries. */
    fun snapshot(): List<DiagnosticEvent> = synchronized(lock) { events.toList() }

    /** Record a connection transition. [GatewayState] payload messages/reasons are never stored. */
    fun connection(state: GatewayState) {
        val detail =
            when (state) {
                GatewayState.Disconnected -> "state=disconnected"
                GatewayState.Connecting -> "state=connecting"
                GatewayState.Connected -> "state=connected"
                is GatewayState.Reconnecting ->
                    "state=reconnecting attempt=${state.attempt} delayMs=${state.delayMillis}"
                is GatewayState.AuthFailed -> "state=auth-failed"
                is GatewayState.Unsupported -> "state=unsupported"
            }
        record(CATEGORY_CONNECTION, detail, dedupe = true)
    }

    /**
     * Record one JSON-RPC outcome. A failure contributes only its method, kind, code, and a trusted
     * category; [failure] prose is never copied. [params] and [credential] are accepted so callers
     * pass the failure context through one API, but they are not read into the ring.
     */
    fun rpc(
        method: String,
        failure: GatewayRpcException? = null,
        params: JsonObject? = null,
        credential: String? = null,
    ) {
        val safeMethod = identifier(method, MAX_METHOD_LENGTH, INVALID_METHOD)
        val detail =
            if (failure == null) {
                "method=$safeMethod status=ok code=none message=ok"
            } else {
                val code = failure.code?.toString() ?: "none"
                "method=$safeMethod status=${failureKind(failure.kind)} " +
                    "code=$code message=${failureCategory(failure)}"
            }
        record(CATEGORY_RPC, detail)
    }

    /** Record only the trusted voice phase, never dictation text or failure details. */
    internal fun voice(state: Listener.State) {
        val phase =
            when (state) {
                Listener.State.Idle -> "idle"
                Listener.State.Listening -> "listening"
                Listener.State.Transcribing -> "transcribing"
                Listener.State.NoSpeech -> "no-speech"
                Listener.State.TextKept -> "text-kept"
                Listener.State.Error -> "error"
            }
        record(CATEGORY_VOICE, "state=$phase", dedupe = true)
    }

    /** Record a page/window name, normalized to a lower-case bounded identifier. */
    fun page(name: String) {
        val safeName = identifier(name, MAX_PAGE_LENGTH, INVALID_PAGE).lowercase()
        record(CATEGORY_PAGE, "name=$safeName")
    }

    /**
     * Record a static error source such as `gateway` or `attachment`. This is a source identifier,
     * never an error body; arbitrary text becomes [INVALID_SOURCE].
     */
    fun error(source: String) {
        val safeSource = identifier(source, MAX_SOURCE_LENGTH, INVALID_SOURCE).lowercase()
        record(CATEGORY_ERROR, "source=$safeSource")
    }

    /**
     * Build the one-message diagnostics report: version, endpoint host, entry count, and the whole
     * ordered ring. Endpoint credentials, paths, and query values are removed by
     * [diagnosticEndpointHost].
     */
    fun report(
        version: String,
        endpoint: String,
    ): String {
        val entries = snapshot()
        return buildString {
            appendLine("Hermes Light diagnostics")
            appendLine("version: ${safeVersion(version)}")
            appendLine("host: ${diagnosticEndpointHost(endpoint)}")
            appendLine("events: ${entries.size}")
            entries.forEach { appendLine(it.line()) }
        }.trimEnd()
    }

    private fun record(
        category: String,
        detail: String,
        dedupe: Boolean = false,
    ) {
        synchronized(lock) {
            // State callbacks can repeat unchanged values (for example voice Idle on every cancel);
            // only an actual transition belongs in the ring and in revision.
            if (dedupe) {
                val previous = if (category == CATEGORY_CONNECTION) lastConnection else lastVoice
                if (previous == detail) return
                if (category == CATEGORY_CONNECTION) lastConnection = detail else lastVoice = detail
            }
            if (events.size == DIAGNOSTICS_BUFFER_CAPACITY) events.removeFirst()
            events.addLast(DiagnosticEvent(clock(), category, detail))
            _revision.value += 1
        }
    }

    private fun failureKind(kind: RpcFailureKind): String =
        when (kind) {
            RpcFailureKind.NOT_CONNECTED -> "not-connected"
            RpcFailureKind.TIMEOUT -> "timeout"
            RpcFailureKind.REJECTED -> "rejected"
            RpcFailureKind.CONNECTION_LOST -> "connection-lost"
        }

    /** Trusted category; never derived from gateway-supplied message prose. */
    private fun failureCategory(failure: GatewayRpcException): String =
        when (failure.kind) {
            RpcFailureKind.NOT_CONNECTED -> "not-sent"
            RpcFailureKind.TIMEOUT, RpcFailureKind.CONNECTION_LOST -> "outcome-unknown"
            RpcFailureKind.REJECTED ->
                if (failure.code == null) "invalid-reply" else "dashboard-rejected"
        }

    private fun safeVersion(version: String): String {
        val text = version.trim()
        return if (VERSION.matches(text)) text else UNKNOWN_VERSION
    }

    private companion object {
        const val CATEGORY_CONNECTION = "connection"
        const val CATEGORY_RPC = "rpc"
        const val CATEGORY_VOICE = "voice"
        const val CATEGORY_PAGE = "page"
        const val CATEGORY_ERROR = "error"

        const val MAX_METHOD_LENGTH = 48
        const val MAX_PAGE_LENGTH = 24
        const val MAX_SOURCE_LENGTH = 32
        const val INVALID_METHOD = "invalid-method"
        const val INVALID_PAGE = "invalid-page"
        const val INVALID_SOURCE = "invalid-source"
        const val UNKNOWN_VERSION = "unknown"

        val IDENTIFIER = Regex("[A-Za-z][A-Za-z0-9_.-]*")
        val VERSION = Regex("[A-Za-z0-9][A-Za-z0-9._+() -]{0,63}")
    }

    private fun identifier(
        value: String,
        maxLength: Int,
        fallback: String,
    ): String {
        val text = value.trim()
        if (text.length !in 1..maxLength) return fallback
        if (OPAQUE_TOKEN.matches(text)) return fallback
        return if (IDENTIFIER.matches(text)) text else fallback
    }
}

/**
 * Reduce an endpoint to its host only. Userinfo, port, path, query, and fragment never
 * reach a report, so a token-shaped query or credential cannot leak. Anything unparseable becomes
 * `unknown-host` rather than an echoed raw string.
 */
fun diagnosticEndpointHost(endpoint: String): String {
    val raw = endpoint.trim()
    if (raw.isEmpty()) return "unknown-host"
    if (!raw.contains("://") && OPAQUE_TOKEN.matches(raw.removePrefix("//"))) return "unknown-host"
    val candidate =
        when {
            raw.contains("://") -> raw
            raw.startsWith("//") -> "http:$raw"
            else -> "http://$raw"
        }
    val parsed =
        try {
            URI(candidate)
        } catch (_: Exception) {
            return "unknown-host"
        }
    val host =
        parsed.host
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() } ?: return "unknown-host"
    if (!isValidHost(host)) return "unknown-host"
    val safeHost = host.split('.').joinToString(".") { label -> if (OPAQUE_TOKEN.matches(label)) "<redacted>" else label }
    return safeHost
}

private fun isValidHost(host: String): Boolean {
    if (host.startsWith("[") && host.endsWith("]")) {
        return host.substring(1, host.length - 1).all { it.isDigit() || it == ':' || it in 'a'..'f' }
    }
    return host.split('.').all { label -> label.isNotEmpty() && label.matches(HOST_LABEL) }
}

private val HOST_LABEL = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val OPAQUE_TOKEN = Regex("[A-Za-z0-9_+/=-]{32,}")
