/*
 * Copyright 2026 LooseWireDev
 *
 * Gateway handshake, reconnect, and event vocabulary are derived from Hermes
 * Mobile (https://github.com/Hy4ri/hermes-mobile), licensed under the Apache
 * License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight.net

import android.util.Log
import dev.loosewire.hermeslight.DiagnosticsBuffer
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlin.math.ln

/** Connection state rendered by the app's status line. */
sealed interface GatewayState {
    data object Disconnected : GatewayState

    data object Connecting : GatewayState

    data object Connected : GatewayState

    data class Reconnecting(
        val attempt: Int,
        val delayMillis: Long,
        val lastError: String? = null,
    ) : GatewayState

    /**
     * The dashboard rejected the credential. This is recoverable: the Gateway keeps retrying on
     * the sign-in ladder and re-runs the credential provider on every dial, so [message] is
     * context for diagnostics, not a terminal error.
     */
    data class AuthFailed(
        val message: String,
        val attempt: Int = 1,
        val delayMillis: Long = 0L,
    ) : GatewayState
}

/** Everything needed to open one WebSocket connection. */
data class GatewayConnection(
    val endpoint: Endpoint,
    val authParam: WsAuthParam,
    val credential: String,
    /**
     * Gated mode mints a single-use ticket per connection. When present this is called before
     * every dial; returning null/blank is a connection failure and the gateway backs off.
     */
    val credentialProvider: (suspend () -> String?)? = null,
)

data class GatewayConfig(
    val initialBackoffMillis: Long = 1_000L,
    val maxBackoffMillis: Long = 30_000L,
    val factor: Double = 2.0,
    val handshakeTimeoutMillis: Long = 15_000L,
    /**
     * Sign-in rejection retries. The ladder is walked in order and its last entry repeats for
     * every later attempt: 30s, 60s, 120s, then 300s forever.
     */
    val authRetryDelaysMillis: List<Long> = listOf(30_000L, 60_000L, 120_000L, 300_000L),
) {
    init {
        require(initialBackoffMillis > 0) { "initialBackoffMillis must be positive" }
        require(maxBackoffMillis >= initialBackoffMillis) {
            "maxBackoffMillis must be at least initialBackoffMillis"
        }
        require(factor >= 1.0) { "Backoff factor must be at least 1" }
        require(handshakeTimeoutMillis > 0) { "handshakeTimeoutMillis must be positive" }
        require(authRetryDelaysMillis.isNotEmpty()) { "authRetryDelaysMillis must not be empty" }
        require(authRetryDelaysMillis.all { it > 0 }) { "authRetryDelaysMillis entries must be positive" }
    }
}

/**
 * Delay before the next sign-in retry. [attempt] is 1-based and saturates at [MAX_RETRY_STEPS] so
 * a long outage cannot overflow; the final ladder entry repeats for every later attempt.
 */
internal fun authRetryDelayMillis(
    config: GatewayConfig,
    attempt: Int,
): Long {
    require(attempt >= 1) { "attempt must be at least 1" }
    val delays = config.authRetryDelaysMillis
    return delays[minOf(attempt - 1, MAX_RETRY_STEPS, delays.lastIndex)]
}

/** Retry counters saturate here: far beyond any real outage, small enough to stay overflow-safe. */
private const val MAX_RETRY_STEPS = 1_000_000

private const val MAX_BACKOFF_STEPS = 64

internal fun backoffDelayMillis(
    config: GatewayConfig,
    attempt: Int,
): Long {
    require(attempt >= 1) { "attempt must be at least 1" }
    if (config.factor == 1.0) return config.initialBackoffMillis
    // Cost is bounded by the number of doublings needed to reach the ceiling, not by the total
    // number of retries: a phone offline for weeks does not walk thousands of steps per attempt.
    val ratio = config.maxBackoffMillis.toDouble() / config.initialBackoffMillis
    val maxSteps =
        ceil(ln(ratio) / ln(config.factor))
            .toInt()
            .coerceIn(0, MAX_BACKOFF_STEPS)
    val steps = minOf(attempt - 1, maxSteps)
    var delay = config.initialBackoffMillis.toDouble()
    repeat(steps) {
        delay = (delay * config.factor).coerceAtMost(config.maxBackoffMillis.toDouble())
    }
    return delay.toLong().coerceIn(1L, config.maxBackoffMillis)
}

/** Rejection/no-connection are known failures; timeout/connection-loss leave the outcome unknown. */
enum class RpcFailureKind {
    /** No live socket, so the command was never sent. */
    NOT_CONNECTED,

    /** No reply arrived in time. The dashboard may still have applied the command. */
    TIMEOUT,

    /** The dashboard answered with a JSON-RPC error; the command was refused. */
    REJECTED,

    /** The socket was replaced, backgrounded, or lost after the command was sent. */
    CONNECTION_LOST,
}

/**
 * Honest, user-showable failure for one JSON-RPC command. The message names the method and the
 * outcome, never the params (which can carry prompt text).
 */
class GatewayRpcException(
    message: String,
    val kind: RpcFailureKind,
    val code: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Debug logcat line for one failed command. A gateway may echo request values in its error
 * message, so redact those values as well as credential formats before crossing the log boundary.
 */
internal fun rpcFailureLogLine(
    method: String,
    failure: GatewayRpcException,
    params: JsonObject? = null,
    credential: String? = null,
): String {
    val code = failure.code?.toString() ?: "none"
    // A batch answer can contain several secrets; a server may echo just one fragment.
    val message = if (method == "clarify.respond") "answer rejected" else redactGatewayText(failure.message.orEmpty(), params, credential)
    return "rpc $method failed: code=$code kind=${failure.kind} message=$message"
}

private val CREDENTIAL_WORD =
    Regex(
        """["']?\b(token|ticket|password|secret|api[_-]?key)["']?\s*[:=]\s*("(?:\\.|[^"\\])*"|'[^']*'|[^&\s,}\]]+)""",
        RegexOption.IGNORE_CASE,
    )
private val BEARER_CREDENTIAL = Regex("""\bBearer\s+[^\s"',;}]+""", RegexOption.IGNORE_CASE)

/**
 * Long opaque strings are credentials even when no parameter name or known value identifies them.
 * Thirty-two characters is long enough to avoid ordinary words while covering bearer, base64, and
 * hex/API token shapes.
 */
private val TOKEN_LIKE = Regex("""[A-Za-z0-9_+/=-]{32,}""")

private fun redactGatewayText(
    message: String,
    params: JsonObject? = null,
    credential: String? = null,
): String {
    // Match against the original message: replacing one secret must not hide another match.
    val ranges = mutableListOf<IntRange>()
    CREDENTIAL_WORD.findAll(message).forEach { ranges.add(it.range) }
    BEARER_CREDENTIAL.findAll(message).forEach { ranges.add(it.range) }
    TOKEN_LIKE.findAll(message).forEach { ranges.add(it.range) }
    if (params != null) addRequestRedactions(message, params, ranges)
    if (!credential.isNullOrEmpty()) addLiteralRedactions(message, credential, ranges)
    if (ranges.isEmpty()) return message
    ranges.sortBy { it.first }
    return buildString {
        var cursor = 0
        for (range in ranges) {
            if (range.last < cursor) continue
            if (range.first >= cursor) {
                append(message, cursor, range.first)
                append("<redacted>")
            }
            cursor = range.last + 1
        }
        append(message, cursor, message.length)
    }
}

private fun addRequestRedactions(
    message: String,
    value: JsonElement,
    ranges: MutableList<IntRange>,
) {
    when (value) {
        is JsonObject -> value.values.forEach { addRequestRedactions(message, it, ranges) }
        is JsonArray -> value.forEach { addRequestRedactions(message, it, ranges) }
        is JsonPrimitive ->
            if (value.isString && value.content.isNotEmpty()) {
                addLiteralRedactions(message, value.content, ranges)
                val escaped = value.toString().removeSurrounding("\"")
                if (escaped != value.content) addLiteralRedactions(message, escaped, ranges)
            }
        else -> Unit
    }
}

private fun addLiteralRedactions(
    message: String,
    value: String,
    ranges: MutableList<IntRange>,
) {
    var start = message.indexOf(value)
    while (start >= 0) {
        ranges.add(start until start + value.length)
        start = message.indexOf(value, start + 1)
    }
}

/**
 * JSON-RPC gateway client.
 *
 * The dashboard's first frame is `gateway.ready`; it is the handshake. On that frame this client
 * sends `client.capabilities` with its identity and `server_requests: false`, then reports
 * [GatewayState.Connected]. The client never answers a same-id server request; approval and clarify
 * prompts surface as events and are answered with explicit `approval.respond` / `clarify.respond`
 * calls through [request].
 *
 * Reconnects back off exponentially while the app is foregrounded and the scope is alive. A
 * rejected sign-in is recoverable and uses a slower ladder (30/60/120/300s, then 300s), and every
 * dial re-runs [GatewayConnection.credentialProvider] so a refresh can replace a dead credential.
 * Listener callbacks are dispatched on [scope], so a main-dispatcher scope keeps UI state on the
 * main thread.
 *
 * [request] sends one command and waits for its correlated reply id. Commands are never replayed:
 * a replacement connection, backgrounding, disconnect, or transport failure fails outstanding
 * commands with [RpcFailureKind.CONNECTION_LOST] and an honest "outcome unknown" message, and a
 * timeout bounds how long a caller waits.
 */
class Gateway(
    private val scope: CoroutineScope,
    private val listener: Listener,
    private val client: OkHttpClient = defaultHttpClient(),
    private val config: GatewayConfig = GatewayConfig(),
    /** Optional metadata-only ring; records every [request] outcome, never its params/result. */
    private val diagnostics: DiagnosticsBuffer? = null,
) {
    interface Listener {
        fun onState(state: GatewayState)

        fun onEvent(event: GatewayEvent)
    }

    private val lock = Any()

    @Volatile
    private var state: GatewayState = GatewayState.Disconnected

    private var target: GatewayConnection? = null
    private var socket: WebSocket? = null
    private var generation: Int = 0
    private var stateVersion: Int = 0
    private var attempt: Int = 0
    private var authAttempt: Int = 0
    private var authRetryActive: Boolean = false
    private var reconnectToken: Int = 0
    private var reconnectJob: Job? = null
    private var handshakeJob: Job? = null
    private var dialJob: Job? = null
    private var capabilitiesSentGeneration: Int = -1
    private var connected: Boolean = false
    private var foreground: Boolean = true
    private var manualDisconnect: Boolean = false
    private var requestSequence: Long = 0
    private val pendingCalls = mutableMapOf<String, PendingCall>()

    fun connect(connection: GatewayConnection) {
        val previous: WebSocket?
        val outstanding: List<PendingCall>
        synchronized(lock) {
            target = connection
            manualDisconnect = false
            attempt = 0
            authAttempt = 0
            authRetryActive = false
            connected = false
            generation += 1
            reconnectToken += 1
            reconnectJob?.cancel()
            reconnectJob = null
            handshakeJob?.cancel()
            handshakeJob = null
            dialJob?.cancel()
            dialJob = null
            capabilitiesSentGeneration = -1
            outstanding = takePendingCallsLocked()
            previous = socket
            socket = null
        }
        failPendingCalls(outstanding, "the connection being replaced")
        previous?.close(CLOSE_NORMAL, "Reconnecting")
        if (foreground) {
            setState(GatewayState.Connecting)
            openSocket()
        } else {
            setState(GatewayState.Disconnected)
        }
    }

    /**
     * Explicit user reconnect: clears the manual stop and redials at once. Automatic recovery
     * ([onNetworkAvailable], foregrounding, and the retry ladders) never clears a manual stop.
     */
    fun reconnect() {
        val connection: GatewayConnection
        synchronized(lock) {
            if (!foreground) return
            connection = target ?: return
            manualDisconnect = false
        }
        connect(connection)
    }

    /**
     * The default network came back. If a target is stored, the app is foregrounded, the user did
     * not disconnect manually, and no socket is up yet, redial immediately with both retry counters
     * reset. Otherwise this is a no-op: a connected gateway is not disturbed and a backgrounded or
     * manually disconnected app stays down.
     */
    fun onNetworkAvailable() {
        val outstanding: List<PendingCall>
        val previous: WebSocket?
        synchronized(lock) {
            if (!foreground || manualDisconnect || target == null || connected) return
            attempt = 0
            authAttempt = 0
            authRetryActive = false
            generation += 1
            reconnectToken += 1
            reconnectJob?.cancel()
            reconnectJob = null
            handshakeJob?.cancel()
            handshakeJob = null
            dialJob?.cancel()
            dialJob = null
            outstanding = takePendingCallsLocked()
            previous = socket
            socket = null
        }
        failPendingCalls(outstanding, "a network change")
        previous?.cancel()
        setState(GatewayState.Connecting)
        openSocket()
    }

    /**
     * Send one JSON-RPC command and wait for its correlated reply.
     *
     * Returns the reply's `result` (null when the gateway sent none). A same-id reply that arrives
     * after its call was failed or that belongs to another socket generation is ignored. The
     * command is never replayed: callers must decide whether to resend after a failure. Failures
     * throw [GatewayRpcException]; [timeoutMillis] bounds the wait.
     */
    suspend fun request(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMillis: Long = DEFAULT_REQUEST_TIMEOUT_MILLIS,
    ): JsonElement? {
        require(method.isNotBlank()) { "method must not be blank" }
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        val id: String
        val socketGeneration: Int
        val webSocket: WebSocket
        synchronized(lock) {
            val active = socket
            if (!connected || !foreground || manualDisconnect || active == null) {
                throw rpcFailure(
                    method = method,
                    message = "Not connected to the dashboard — $method was not sent",
                    kind = RpcFailureKind.NOT_CONNECTED,
                )
            }
            id = "hl-${++requestSequence}"
            socketGeneration = generation
            webSocket = active
        }
        val frame =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                put("params", params)
            }.toString()
        return try {
            withTimeout(timeoutMillis) {
                suspendCancellableCoroutine<JsonElement?> { continuation ->
                    val call = PendingCall(method, socketGeneration, params, continuation)
                    val registered =
                        synchronized(lock) {
                            if (connected &&
                                foreground &&
                                !manualDisconnect &&
                                socketGeneration == generation &&
                                socket === webSocket
                            ) {
                                pendingCalls[id] = call
                                true
                            } else {
                                false
                            }
                        }
                    if (!registered) {
                        continuation.resumeWithException(
                            rpcFailure(
                                method = method,
                                message = "Connection changed before $method was sent",
                                kind = RpcFailureKind.NOT_CONNECTED,
                            ),
                        )
                        return@suspendCancellableCoroutine
                    }
                    continuation.invokeOnCancellation {
                        synchronized(lock) { pendingCalls.remove(id) }
                    }
                    if (!webSocket.send(frame)) {
                        val removed = synchronized(lock) { pendingCalls.remove(id) }
                        if (removed != null) {
                            removed.fail(
                                rpcFailure(
                                    method = method,
                                    message = "$method could not be sent — outcome unknown",
                                    kind = RpcFailureKind.CONNECTION_LOST,
                                ),
                            )
                        }
                    }
                }
            }.also {
                // Diagnostics must never change the command's outcome.
                runCatching { diagnostics?.rpc(method) }
            }
        } catch (timeout: TimeoutCancellationException) {
            // Only this call's own deadline becomes a typed outcome; an outer cancellation stays
            // cancellation so structured concurrency still works.
            if (!currentCoroutineContext().isActive) throw timeout
            synchronized(lock) { pendingCalls.remove(id) }
            throw rpcFailure(
                method = method,
                message = "$method timed out after ${timeoutMillis}ms — outcome unknown",
                kind = RpcFailureKind.TIMEOUT,
            )
        }
    }

    /**
     * Resume the stored session [storedTipId] as the Desktop surface and return the runtime
     * session id the dashboard is now serving.
     *
     * [storedTipId] is the stored latest descendant, not a runtime id. REST hydration supplies
     * the transcript, so the resume reply omits messages. The dashboard may mint a runtime id
     * that differs from [storedTipId]; callers must use the returned value and never fall back to
     * the stored id. A reply without a nonblank string `session_id` is a failure.
     */
    suspend fun resumeSession(
        storedTipId: String,
        profile: String? = null,
        onSnapshot: (JsonObject) -> Unit = {},
        onRecoveredDecision: (GatewayEvent) -> Unit = listener::onEvent,
    ): String {
        require(storedTipId.isNotBlank()) { "storedTipId must not be blank" }
        val params =
            buildJsonObject {
                put("session_id", storedTipId)
                put("source", SESSION_SOURCE)
                put("omit_messages", true)
                profile?.takeIf { it.isNotBlank() }?.let { put("profile", it) }
            }
        val result = request("session.resume", params)
        val runtimeId = (result as? JsonObject)?.get("session_id").asStringOrNull()
        if (runtimeId.isNullOrBlank()) {
            throw rpcFailure(
                method = "session.resume",
                message = "Dashboard did not return a runtime session_id from session.resume",
                kind = RpcFailureKind.REJECTED,
            )
        }
        (result as? JsonObject)?.let(onSnapshot)
        for (event in GatewayEventParser.recoveredClarifications(result as JsonObject, runtimeId)) onRecoveredDecision(event)
        // An approval learned only from `approval.pending` carries no answer fences; the resume
        // snapshot is where they live, so a cold open recovers them the same way a clarify is.
        for (event in GatewayEventParser.recoveredApprovals(result as JsonObject, runtimeId)) onRecoveredDecision(event)
        return runtimeId
    }

    /**
     * Create once and return the provisional runtime identity. The caller must verify the stored
     * transcript identity before opening; [onIdentity] also receives an optional stored-id hint.
     * [hidden] marks a bot chat as hidden; generic creation omits the flag entirely.
     */
    suspend fun createSession(
        title: String? = null,
        profile: String? = null,
        hidden: Boolean = false,
        onIdentity: (provisionalId: String, storedId: String?) -> Unit = { _, _ -> },
    ): String {
        val params =
            buildJsonObject {
                put("source", SESSION_SOURCE)
                title?.takeIf { it.isNotBlank() }?.let { put("title", it) }
                profile?.takeIf { it.isNotBlank() }?.let { put("profile", it) }
                if (hidden) put("hidden", true)
            }
        val result = request("session.create", params)
        val sessionId = (result as? JsonObject)?.get("session_id").asStringOrNull()
        if (sessionId.isNullOrBlank()) {
            throw rpcFailure(
                method = "session.create",
                message = "Dashboard did not return a session_id from session.create",
                kind = RpcFailureKind.REJECTED,
            )
        }
        onIdentity(sessionId, (result as? JsonObject)?.get("stored_session_id").asStringOrNull()?.takeIf { it.isNotBlank() })
        return sessionId
    }

    /**
     * Build one command failure and log it. Every [request] failure path goes through here, so a
     * debug log names the method and outcome without ever carrying params or prompt text.
     */
    private fun rpcFailure(
        method: String,
        message: String,
        kind: RpcFailureKind,
        code: Int? = null,
        cause: Throwable? = null,
        params: JsonObject? = null,
    ): GatewayRpcException {
        val failure = GatewayRpcException(message, kind, code, cause)
        // android.util.Log is a throwing stub in plain JVM unit tests; diagnostics must never
        // change the command's outcome.
        val credential = synchronized(lock) { target?.credential }
        runCatching { Log.d(LOG_TAG, rpcFailureLogLine(method, failure, params, credential)) }
        // The ring receives only method/kind/code metadata; rpc() never copies message prose.
        runCatching { diagnostics?.rpc(method, failure, params, credential) }
        return failure
    }

    /**
     * Stops the socket without emitting a state callback. A caller that just failed setup already
     * shows its own specific error; a queued "disconnected" callback must not overwrite it.
     * Background/foreground disconnects use [onForeground] and do update the status line.
     */
    fun disconnect() {
        val previous: WebSocket?
        val outstanding: List<PendingCall>
        synchronized(lock) {
            manualDisconnect = true
            generation += 1
            stateVersion += 1
            state = GatewayState.Disconnected
            reconnectToken += 1
            reconnectJob?.cancel()
            reconnectJob = null
            handshakeJob?.cancel()
            handshakeJob = null
            dialJob?.cancel()
            dialJob = null
            connected = false
            outstanding = takePendingCallsLocked()
            previous = socket
            socket = null
        }
        failPendingCalls(outstanding, "a disconnect")
        previous?.close(CLOSE_NORMAL, "Client closed")
    }

    /** Closing in the background is deliberate: no socket, no retries, an honest disconnected line. */
    fun onForeground(value: Boolean) {
        val closeSocket: WebSocket?
        val outstanding: List<PendingCall>
        val resume: Boolean
        synchronized(lock) {
            if (foreground == value) return
            foreground = value
            if (value) {
                closeSocket = null
                outstanding = emptyList()
                // Foregrounding resumes any stored target that was not manually stopped, even
                // after a sign-in rejection: both ladders restart from their first attempt.
                resume = target != null && !manualDisconnect && !connected
                if (resume) {
                    attempt = 0
                    authAttempt = 0
                    authRetryActive = false
                    generation += 1
                    reconnectToken += 1
                    reconnectJob?.cancel()
                    reconnectJob = null
                    handshakeJob?.cancel()
                    handshakeJob = null
                    dialJob?.cancel()
                    dialJob = null
                }
            } else {
                generation += 1
                reconnectToken += 1
                reconnectJob?.cancel()
                reconnectJob = null
                handshakeJob?.cancel()
                handshakeJob = null
                dialJob?.cancel()
                dialJob = null
                connected = false
                outstanding = takePendingCallsLocked()
                closeSocket = socket
                socket = null
                resume = false
            }
        }
        failPendingCalls(outstanding, "the app going to the background")
        closeSocket?.close(CLOSE_NORMAL, "Background")
        if (!value) {
            setState(GatewayState.Disconnected)
        } else if (resume) {
            setState(GatewayState.Connecting)
            openSocket()
        }
    }

    private fun openSocket() {
        val connection: GatewayConnection
        val socketGeneration: Int
        synchronized(lock) {
            if (manualDisconnect || !foreground) return
            connection = target ?: return
            socketGeneration = ++generation
            connected = false
        }
        setState(GatewayState.Connecting)
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                // Every dial invokes the provider. A provider that returns null/blank is a failed
                // dial, never a reason to replay the connection's original (possibly stale)
                // credential.
                val provider = connection.credentialProvider
                val credential =
                    if (provider != null) {
                        try {
                            provider.invoke()
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        connection.credential
                    }
                if (!isCurrent(socketGeneration)) return@launch
                if (credential.isNullOrBlank()) {
                    // A provider that cannot produce a credential is a dial failure, not proof the
                    // dashboard rejected it: an unreachable dashboard must keep the transport
                    // backoff. Only a dial already on the sign-in ladder keeps the slow cadence.
                    handleTransportFailure(
                        generation = socketGeneration,
                        message = "Could not obtain a live session credential",
                    )
                    return@launch
                }
                val url = connection.endpoint.webSocketUrl(connection.authParam, credential)
                val newSocket =
                    client.newWebSocket(Request.Builder().url(url).build(), SocketListener(socketGeneration))
                val keep: Boolean
                synchronized(lock) {
                    keep = socketGeneration == generation && !manualDisconnect
                    if (keep) socket = newSocket
                }
                if (!keep) {
                    newSocket.cancel()
                    return@launch
                }
                startHandshakeWatchdog(socketGeneration)
            }
        val started =
            synchronized(lock) {
                if (socketGeneration != generation || manualDisconnect || !foreground) {
                    false
                } else {
                    dialJob?.cancel()
                    dialJob = job
                    true
                }
            }
        if (!started) {
            job.cancel()
            return
        }
        job.invokeOnCompletion {
            synchronized(lock) {
                if (dialJob === job) dialJob = null
            }
        }
        job.start()
    }

    private fun startHandshakeWatchdog(socketGeneration: Int) {
        synchronized(lock) {
            handshakeJob?.cancel()
            handshakeJob =
                scope.launch {
                    delay(config.handshakeTimeoutMillis)
                    if (isCurrent(socketGeneration) && !isConnected(socketGeneration)) {
                        handleTransportFailure(
                            generation = socketGeneration,
                            message = "Live connection timed out",
                        )
                    }
                }
        }
    }

    private fun markConnected(socketGeneration: Int) {
        synchronized(lock) {
            if (socketGeneration != generation) return
            connected = true
            // A completed handshake is the success signal for both ladders.
            attempt = 0
            authAttempt = 0
            authRetryActive = false
            handshakeJob?.cancel()
            handshakeJob = null
        }
        setState(GatewayState.Connected)
    }

    private fun sendCapabilities(
        webSocket: WebSocket,
        socketGeneration: Int,
    ) {
        synchronized(lock) {
            if (socketGeneration != generation || capabilitiesSentGeneration == socketGeneration) return
            capabilitiesSentGeneration = socketGeneration
        }
        val frame =
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", "capabilities-$socketGeneration")
                put("method", "client.capabilities")
                put(
                    "params",
                    buildJsonObject {
                        put("server_requests", false)
                        put(
                            "client",
                            buildJsonObject {
                                put("name", CLIENT_NAME)
                                put("kind", "mobile")
                            },
                        )
                    },
                )
            }.toString()
        webSocket.send(frame)
    }

    /**
     * One failed dial. Every pending call is failed and the socket dropped. A sign-in rejection, or
     * any failure while the sign-in ladder is already active, stays on that slow ladder so a
     * dashboard that keeps rejecting sign-in keeps the slow cadence. Everything else, including a
     * credential that could not be obtained, uses the transport backoff: an unreachable dashboard
     * is not a rejected sign-in. Both paths re-run the credential provider, so recovery never
     * replays a stale credential.
     */
    private fun handleTransportFailure(
        generation: Int,
        message: String,
        authFailure: Boolean = false,
    ) {
        val socketToCancel: WebSocket?
        val outstanding: List<PendingCall>
        val keepAuthRetry: Boolean
        synchronized(lock) {
            if (generation != this.generation) return
            this.generation += 1
            socketToCancel = socket
            socket = null
            connected = false
            outstanding = takePendingCallsLocked()
            handshakeJob?.cancel()
            handshakeJob = null
            reconnectJob?.cancel()
            reconnectJob = null
            dialJob?.cancel()
            dialJob = null
            keepAuthRetry = authRetryActive
        }
        failPendingCalls(outstanding, "the connection closing")
        socketToCancel?.cancel()
        if (authFailure || keepAuthRetry) {
            scheduleAuthRetry(message)
        } else {
            scheduleReconnect(message)
        }
    }

    /**
     * Transport recovery: exponential backoff bounded by [GatewayConfig.maxBackoffMillis], reset
     * only by a completed handshake, an explicit reconnect/network recovery, or foreground resume.
     */
    private fun scheduleReconnect(lastError: String) {
        val attemptNumber: Int
        val delayMillis: Long
        synchronized(lock) {
            if (manualDisconnect || !foreground || target == null) return
            attempt = (attempt + 1).coerceAtMost(MAX_RETRY_STEPS)
            attemptNumber = attempt
            authRetryActive = false
            delayMillis = backoffDelayMillis(config, attempt)
        }
        scheduleRetry(delayMillis, GatewayState.Reconnecting(attemptNumber, delayMillis, lastError))
    }

    /** Sign-in recovery: 30/60/120/300s, then 300s repeatedly, until a handshake succeeds. */
    private fun scheduleAuthRetry(message: String) {
        val attemptNumber: Int
        val delayMillis: Long
        synchronized(lock) {
            if (manualDisconnect || !foreground || target == null) return
            authAttempt = (authAttempt + 1).coerceAtMost(MAX_RETRY_STEPS)
            attemptNumber = authAttempt
            authRetryActive = true
            delayMillis = authRetryDelayMillis(config, attemptNumber)
        }
        scheduleRetry(delayMillis, GatewayState.AuthFailed(message, attemptNumber, delayMillis))
    }

    private fun scheduleRetry(
        delayMillis: Long,
        state: GatewayState,
    ) {
        val token: Int
        synchronized(lock) {
            token = ++reconnectToken
            reconnectJob?.cancel()
            reconnectJob =
                scope.launch {
                    delay(delayMillis)
                    val shouldOpen =
                        synchronized(lock) {
                            if (token != reconnectToken) {
                                false
                            } else {
                                reconnectJob = null
                                !manualDisconnect && foreground && target != null
                            }
                        }
                    if (shouldOpen) openSocket()
                }
        }
        setState(state)
    }

    private fun isCurrent(socketGeneration: Int): Boolean =
        synchronized(lock) {
            socketGeneration == generation && !manualDisconnect && foreground
        }

    private fun isConnected(socketGeneration: Int): Boolean = synchronized(lock) { socketGeneration == generation && connected }

    /** Must be called with [lock] held: snapshot and forget every in-flight command. */
    private fun takePendingCallsLocked(): List<PendingCall> {
        if (pendingCalls.isEmpty()) return emptyList()
        val calls = pendingCalls.values.toList()
        pendingCalls.clear()
        return calls
    }

    private fun failPendingCalls(
        calls: List<PendingCall>,
        reason: String,
    ) {
        calls.forEach { call ->
            call.fail(
                rpcFailure(
                    method = call.method,
                    message = "${call.method} interrupted by $reason — outcome unknown",
                    kind = RpcFailureKind.CONNECTION_LOST,
                ),
            )
        }
    }

    /**
     * Remove the call a reply belongs to. An id from another socket generation, an already-failed
     * call, or an unsolicited reply (such as the capabilities ack) matches nothing.
     */
    private fun takePendingReply(
        id: String,
        socketGeneration: Int,
    ): PendingCall? =
        synchronized(lock) {
            val pending = pendingCalls[id] ?: return@synchronized null
            if (pending.generation != socketGeneration) return@synchronized null
            pendingCalls.remove(id)
        }

    private fun completeResult(
        id: String,
        result: JsonElement?,
        socketGeneration: Int,
    ) {
        takePendingReply(id, socketGeneration)?.succeed(result)
    }

    private fun completeError(
        id: String,
        error: GatewayRpcError,
        socketGeneration: Int,
    ) {
        val call = takePendingReply(id, socketGeneration) ?: return
        val codeText = error.code?.let { " (code $it)" }.orEmpty()
        val detail =
            error.message
                ?.takeIf { it.isNotBlank() }
                ?.let { ": $it" }
                .orEmpty()
        call.fail(
            rpcFailure(
                method = call.method,
                message = "Dashboard rejected ${call.method}$codeText$detail",
                kind = RpcFailureKind.REJECTED,
                code = error.code,
                params = call.params,
            ),
        )
    }

    private fun setState(next: GatewayState) {
        val version: Int
        synchronized(lock) {
            if (state == next) return
            state = next
            version = ++stateVersion
        }
        scope.launch {
            // A newer state already superseded this callback: dropping it keeps a queued
            // Disconnected/Connecting from overwriting the final error line.
            val current = synchronized(lock) { version == stateVersion }
            if (current) runCatching { listener.onState(next) }
        }
    }

    private class PendingCall(
        val method: String,
        val generation: Int,
        val params: JsonObject,
        private val continuation: CancellableContinuation<JsonElement?>,
    ) {
        fun succeed(result: JsonElement?) {
            continuation.resumeWith(Result.success(result))
        }

        fun fail(exception: GatewayRpcException) {
            continuation.resumeWith(Result.failure(exception))
        }
    }

    private fun emit(
        event: GatewayEvent,
        socketGeneration: Int,
    ) {
        scope.launch {
            // Events from a socket that has since been replaced or closed must not mutate the new
            // endpoint's thread. isCurrent also checks foreground and manual disconnect.
            if (!isCurrent(socketGeneration)) return@launch
            runCatching { listener.onEvent(event) }
        }
    }

    private inner class SocketListener(
        private val socketGeneration: Int,
    ) : WebSocketListener() {
        override fun onOpen(
            webSocket: WebSocket,
            response: Response,
        ) {
            if (!isCurrent(socketGeneration)) {
                webSocket.close(CLOSE_NORMAL, "Superseded")
            }
        }

        override fun onMessage(
            webSocket: WebSocket,
            text: String,
        ) {
            if (!isCurrent(socketGeneration)) return
            when (val frame = GatewayEventParser.parse(text)) {
                is ParsedFrame.Event -> {
                    if (frame.event is GatewayEvent.Ready) {
                        sendCapabilities(webSocket, socketGeneration)
                        markConnected(socketGeneration)
                    }
                    emit(frame.event, socketGeneration)
                    if (frame.event is GatewayEvent.SessionInfo) {
                        for (event in frame.event.clarifications) emit(event, socketGeneration)
                    }
                }

                is ParsedFrame.Response -> completeResult(frame.id, frame.result, socketGeneration)

                is ParsedFrame.ResponseError -> completeError(frame.id, frame.error, socketGeneration)

                is ParsedFrame.ServerRequest -> {
                    // The client keeps server_requests:false and never answers a same-id request.
                    // Approval/clarify prompts surface as events; the app answers them with an
                    // explicit approval.respond / clarify.respond call through request().
                    val event = frame.event ?: GatewayEvent.Unknown(frame.method, text)
                    emit(event, socketGeneration)
                }

                is ParsedFrame.Invalid -> Unit
            }
        }

        override fun onClosing(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) {
            webSocket.close(CLOSE_NORMAL, null)
        }

        override fun onClosed(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) {
            if (!isCurrent(socketGeneration)) return
            if (isAuthClose(code, reason)) {
                handleTransportFailure(
                    generation = socketGeneration,
                    message = "Dashboard rejected the live connection — sign in again",
                    authFailure = true,
                )
            } else {
                handleTransportFailure(
                    generation = socketGeneration,
                    message = "Live connection closed (code $code)",
                )
            }
        }

        override fun onFailure(
            webSocket: WebSocket,
            t: Throwable,
            response: Response?,
        ) {
            if (!isCurrent(socketGeneration)) return
            val code = response?.code
            if (code == 401 || code == 403) {
                handleTransportFailure(
                    generation = socketGeneration,
                    message = "Dashboard rejected the live connection — sign in again",
                    authFailure = true,
                )
                return
            }
            val message =
                when {
                    code != null -> "Live connection refused (HTTP $code)"
                    t.message.isNullOrBlank() -> "Live connection failed"
                    else -> "Live connection failed — ${redactGatewayText(t.message.orEmpty())}"
                }
            handleTransportFailure(generation = socketGeneration, message = message)
        }
    }

    private fun isAuthClose(
        code: Int,
        reason: String,
    ): Boolean =
        code == 4401 ||
            code == 4403 ||
            reason.contains("unauthorized", ignoreCase = true) ||
            reason.startsWith("auth:", ignoreCase = true)

    companion object {
        private const val CLIENT_NAME = "hermes-light"
        private const val LOG_TAG = "HermesLightGateway"
        private const val CLOSE_NORMAL = 1000

        /**
         * The canonical wire contract's `source` is a closed set (cli, tui, gui, acp, tool,
         * oneshot). The authority dispatcher refuses any other value with `4001 invalid_params`
         * before `session.create` runs, so a phone session declares the GUI it is.
         */
        private const val SESSION_SOURCE = "gui"

        /** Default bound on one [request]; after it the command's outcome is unknown. */
        const val DEFAULT_REQUEST_TIMEOUT_MILLIS: Long = 20_000L
    }
}
