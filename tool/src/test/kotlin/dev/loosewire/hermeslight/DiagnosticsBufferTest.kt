/*
 * Copyright 2026 LooseWireDev
 *
 * Tests for the metadata-only diagnostics ring, endpoint host reduction, and Gateway RPC records.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.Endpoint
import dev.loosewire.hermeslight.net.Gateway
import dev.loosewire.hermeslight.net.GatewayConfig
import dev.loosewire.hermeslight.net.GatewayConnection
import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.GatewayRpcException
import dev.loosewire.hermeslight.net.GatewayState
import dev.loosewire.hermeslight.net.RpcFailureKind
import dev.loosewire.hermeslight.net.TestWebSocketServer
import dev.loosewire.hermeslight.net.WsAuthParam
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.newHttpClient
import dev.loosewire.hermeslight.net.rpcFailureLogLine
import dev.loosewire.hermeslight.voice.Listener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticsBufferTest {
    @Test
    fun `ring keeps exactly the newest 200 entries`() {
        val clock = Ticker()
        val buffer = DiagnosticsBuffer(clock = clock::now)

        repeat(205) { buffer.page("p$it") }

        val entries = buffer.snapshot()
        assertEquals(200, entries.size)
        assertTrue(entries.first().line().contains("name=p5"))
        assertTrue(entries.last().line().contains("name=p204"))
        assertEquals(205L, buffer.revision.value)

        val report = buffer.report("1.2.3", "http://127.0.0.1:9119/")
        assertTrue(report.contains("events: 200"))
        assertFalse(report.contains("name=p4\n"))
        assertTrue(report.contains("name=p5\n"))
    }

    @Test
    fun `report carries version host count and every ordered entry`() {
        val clock = Ticker()
        val buffer = DiagnosticsBuffer(clock = clock::now)
        buffer.connection(GatewayState.Connected)
        buffer.voice(Listener.State.Listening)
        buffer.page("Home")
        buffer.rpc("session.create")
        buffer.error("gateway")

        val report =
            buffer.report(
                "1.2.3 (42)",
                "https://user:pass@session.example.test:8443/prefix?token=query-secret&ticket=t#frag",
            )
        val lines = report.lines()

        assertEquals("Hermes Light diagnostics", lines[0])
        assertEquals("version: 1.2.3 (42)", lines[1])
        assertEquals("host: session.example.test", lines[2])
        assertEquals("events: 5", lines[3])
        assertEquals(9, lines.size)
        assertTrue(lines[4].contains("connection state=connected"))
        assertTrue(lines[5].contains("voice state=listening"))
        assertTrue(lines[6].contains("page name=home"))
        assertTrue(lines[7].contains("rpc method=session.create status=ok"))
        assertTrue(lines[8].contains("error source=gateway"))
        for (secret in listOf("user", "pass", "prefix", "query-secret", "ticket", "frag")) {
            assertFalse(report.contains(secret), "endpoint detail leaked: $secret")
        }
    }

    @Test
    fun `report includes all 200 entries and a short ring includes 20`() {
        val all = DiagnosticsBuffer(clock = Ticker()::now)
        repeat(200) { all.page("p$it") }
        val allReport = all.report("9.0", "http://example.test:9119/")
        assertEquals(200, allReport.lines().count { it.contains(" page ") })
        assertEquals(204, allReport.lines().size)

        val short = DiagnosticsBuffer(clock = Ticker()::now)
        repeat(20) { short.page("p$it") }
        val shortReport = short.report("9.0", "http://example.test:9119/")
        assertEquals(20, shortReport.lines().count { it.contains(" page ") })
        assertEquals(24, shortReport.lines().size)
    }

    @Test
    fun `state callbacks coalesce but each page load advances the ring`() {
        val buffer = DiagnosticsBuffer(clock = Ticker()::now)

        buffer.connection(GatewayState.Connected)
        buffer.connection(GatewayState.Connected)
        buffer.voice(Listener.State.Idle)
        buffer.voice(Listener.State.Idle)
        buffer.page("history")
        buffer.page("history")
        assertEquals(4, buffer.snapshot().size)
        assertEquals(4L, buffer.revision.value)

        buffer.voice(Listener.State.Listening)
        buffer.voice(Listener.State.Idle)
        buffer.voice(Listener.State.Idle)
        assertEquals(6, buffer.snapshot().size)
        assertEquals(6L, buffer.revision.value)

        // RPC and error records are occurrences, not state, so repeats remain distinct entries.
        buffer.rpc("prompt.submit")
        buffer.rpc("prompt.submit")
        assertEquals(8, buffer.snapshot().size)
    }

    @Test
    fun `rpc failures keep only method kind code and trusted categories`() {
        val buffer = DiagnosticsBuffer(clock = Ticker()::now)
        val failures =
            listOf(
                GatewayRpcException("not connected", RpcFailureKind.NOT_CONNECTED),
                GatewayRpcException("timed out", RpcFailureKind.TIMEOUT),
                GatewayRpcException("socket lost", RpcFailureKind.CONNECTION_LOST),
                GatewayRpcException("dashboard said no", RpcFailureKind.REJECTED, code = 4001),
                GatewayRpcException("no session id in reply", RpcFailureKind.REJECTED),
            )

        failures.forEach { buffer.rpc("session.resume", it) }

        val lines =
            buffer
                .snapshot()
                .map { it.line() }
                .filterNot { it.contains("method=runtime.describe") || it.contains("method=client.capabilities") }
        assertTrue(lines[0].contains("status=not-connected code=none message=not-sent"))
        assertTrue(lines[1].contains("status=timeout code=none message=outcome-unknown"))
        assertTrue(lines[2].contains("status=connection-lost code=none message=outcome-unknown"))
        assertTrue(lines[3].contains("status=rejected code=4001 message=dashboard-rejected"))
        assertTrue(lines[4].contains("status=rejected code=none message=invalid-reply"))
        assertTrue(lines.all { it.contains("method=session.resume") })
    }

    @Test
    fun `rpc prose params credentials bearer and token-like values never enter the ring`() {
        val lineClock = Ticker()
        val buffer = DiagnosticsBuffer(clock = lineClock::now)
        val rawBody = "private \"prompt\"\nbody with user text"
        val escapedBody = "\\\"private prompt body\\\""
        val answer = "private clarification"
        val knownCredential = "known-credential-value"
        val longToken = "0123456789abcdef0123456789abcdef"
        val bearerSecret = "bearer-secret-value"
        val params =
            buildJsonObject {
                put("text", rawBody)
                put("answered", answer)
                put("nested", buildJsonObject { put("escaped", escapedBody) })
            }
        val failure =
            GatewayRpcException(
                "unknown text $rawBody escaped=$escapedBody answer=$answer " +
                    "Authorization: Bearer $bearerSecret opaque=$longToken " +
                    "credential=$knownCredential token=query-secret",
                RpcFailureKind.REJECTED,
                code = 4001,
            )

        buffer.rpc("prompt.submit", failure, params, credential = knownCredential)
        buffer.rpc("Bearer $longToken", failure, params, credential = knownCredential)
        buffer.error("private prompt text")
        buffer.page("/thread?token=$longToken")

        val report = buffer.report("1.0", "https://user:pass@example.test/?token=$longToken")
        val secrets =
            listOf(
                rawBody,
                "private",
                "user text",
                escapedBody,
                answer,
                bearerSecret,
                longToken,
                knownCredential,
                "query-secret",
                "prompt text",
            )
        for (secret in secrets) {
            assertFalse(report.contains(secret), "sensitive value reached the report: $secret")
        }
        val lines =
            buffer
                .snapshot()
                .map { it.line() }
                .filterNot { it.contains("method=runtime.describe") || it.contains("method=client.capabilities") }
        assertTrue(lines[0].contains("method=prompt.submit"))
        assertTrue(lines[0].contains("code=4001"))
        assertTrue(lines[1].contains("method=invalid-method"))
        assertTrue(lines[2].contains("source=invalid-source"))
        assertTrue(lines[3].contains("name=invalid-page"))
    }

    @Test
    fun `endpoint host drops userinfo path query fragment and malformed input`() {
        assertEquals(
            "session.example.test",
            diagnosticEndpointHost("https://user:pass@session.example.test:8443/prefix?token=secret&ticket=t#frag"),
        )
        assertEquals("example.test", diagnosticEndpointHost("wss://example.test/api/ws?ticket=secret"))
        assertEquals("127.0.0.1", diagnosticEndpointHost("http://127.0.0.1:9119/"))
        assertEquals("localhost", diagnosticEndpointHost("localhost:9119"))
        assertEquals("unknown-host", diagnosticEndpointHost(""))
        assertEquals("unknown-host", diagnosticEndpointHost("Bearer 0123456789abcdef0123456789abcdef"))
        assertEquals("unknown-host", diagnosticEndpointHost("0123456789abcdef0123456789abcdef"))
        assertEquals("unknown-host", diagnosticEndpointHost("https://[::1/"))
        val tokenHost = diagnosticEndpointHost("https://0123456789abcdef0123456789abcdef.example.test:8443/")
        assertFalse(tokenHost.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(tokenHost.contains("example.test"))
    }

    @Test
    fun `gateway records one success and one rejection without results or params`() =
        runBlocking {
            val server =
                TestWebSocketServer { ws, _ ->
                    ws.sendText(READY_FRAME)
                    val capabilities = ws.awaitText() ?: error("missing capabilities")
                    ws.sendText(resultFrame(idOf(capabilities), "{}"))
                    val success = ws.awaitText() ?: error("missing success command")
                    ws.sendText(resultFrame(idOf(success), """{"answer":"private-result-body"}"""))
                    val rejected = ws.awaitText() ?: error("missing rejected command")
                    ws.sendText(
                        errorFrame(
                            idOf(rejected),
                            4001,
                            "untrusted prose private-prompt-body token=super-secret",
                        ),
                    )
                    ws.awaitText(500)
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val buffer = DiagnosticsBuffer(clock = Ticker()::now)
                    val listener = RecordingListener()
                    val gateway =
                        Gateway(
                            scope = scope,
                            listener = listener,
                            client = newHttpClient(),
                            config = FAST_CONFIG,
                            diagnostics = buffer,
                        )
                    gateway.connect(connection(server))
                    listener.awaitConnected()

                    gateway.request("session.create", params("""{"title":"private title"}"""))
                    assertFailsWith<GatewayRpcException> {
                        gateway.request("prompt.submit", params("""{"text":"private prompt body"}"""))
                    }

                    val lines =
                        buffer
                            .snapshot()
                            .map { it.line() }
                            .filterNot { it.contains("method=runtime.describe") || it.contains("method=client.capabilities") }
                    assertEquals(2, lines.size)
                    assertTrue(lines[0].contains("method=session.create status=ok"))
                    assertTrue(lines[1].contains("method=prompt.submit status=rejected code=4001"))
                    val report = buffer.report("1.0", server.baseUrl)
                    val secrets =
                        listOf(
                            "private title",
                            "private-result-body",
                            "private prompt body",
                            "untrusted prose",
                            "super-secret",
                        )
                    for (secret in secrets) {
                        assertFalse(report.contains(secret), "RPC payload reached the report: $secret")
                    }
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `gateway records a request without a live connection`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val buffer = DiagnosticsBuffer(clock = Ticker()::now)
                val gateway =
                    Gateway(
                        scope = scope,
                        listener = NoopListener,
                        client = newHttpClient(),
                        config = FAST_CONFIG,
                        diagnostics = buffer,
                    )

                assertFailsWith<GatewayRpcException> {
                    gateway.request("prompt.submit", params("""{"text":"never sent"}"""))
                }

                val lines =
                    buffer
                        .snapshot()
                        .map { it.line() }
                        .filterNot { it.contains("method=runtime.describe") || it.contains("method=client.capabilities") }
                assertEquals(1, lines.size)
                assertTrue(lines.single().contains("method=prompt.submit status=not-connected"))
                assertFalse(lines.single().contains("never sent"))
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `rpc log redaction removes long token-like strings and bearer values without a known credential`() {
        val longToken = "0123456789abcdef0123456789abcdef"
        val failure =
            GatewayRpcException(
                "opaque=$longToken Authorization: Bearer bearer-secret",
                RpcFailureKind.REJECTED,
                code = 4001,
            )

        val line = rpcFailureLogLine("prompt.submit", failure)

        assertTrue(line.contains("code=4001"))
        assertFalse(line.contains(longToken))
        assertFalse(line.contains("bearer-secret"))
    }

    private class Ticker(
        private val start: Long = 1_700_000_000_000L,
    ) {
        private var ticks = 0L

        @Synchronized
        fun now(): Long = start + ticks++
    }

    private class RecordingListener : Gateway.Listener {
        private val states = LinkedBlockingQueue<GatewayState>()

        fun awaitConnected() {
            while (true) {
                val state = states.poll(2, TimeUnit.SECONDS) ?: error("the gateway never reported Connected")
                if (state == GatewayState.Connected) return
                if (state is GatewayState.AuthFailed) error(state.message)
            }
        }

        override fun onState(state: GatewayState) {
            states.put(state)
        }

        override fun onEvent(event: GatewayEvent) = Unit
    }

    private object NoopListener : Gateway.Listener {
        override fun onState(state: GatewayState) = Unit

        override fun onEvent(event: GatewayEvent) = Unit
    }

    private companion object {
        const val READY_FRAME = """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}"""
        val FAST_CONFIG =
            GatewayConfig(
                initialBackoffMillis = 50L,
                maxBackoffMillis = 200L,
                handshakeTimeoutMillis = 2_000L,
            )

        fun connection(server: TestWebSocketServer) =
            GatewayConnection(
                endpoint = Endpoint.parse(server.baseUrl),
                authParam = WsAuthParam.TOKEN,
                credential = "test-credential",
            )

        fun idOf(frame: String): String =
            hermesJson
                .parseToJsonElement(frame)
                .jsonObject
                .getValue("id")
                .jsonPrimitive
                .content

        fun resultFrame(
            id: String,
            result: String,
        ): String = """{"jsonrpc":"2.0","id":"$id","result":$result}"""

        fun errorFrame(
            id: String,
            code: Int,
            message: String,
        ): String = """{"jsonrpc":"2.0","id":"$id","error":{"code":$code,"message":"$message"}}"""

        fun params(text: String): JsonObject = hermesJson.parseToJsonElement(text).jsonObject
    }
}
