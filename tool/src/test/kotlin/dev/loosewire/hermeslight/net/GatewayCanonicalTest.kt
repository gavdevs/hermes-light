/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Transport tests for the canonical `hermes-gateway-v1` handshake.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GatewayCanonicalTest {
    @Test
    fun `negotiation reads runtime describe before declaring server requests`() =
        runBlocking {
            val frames = LinkedBlockingQueue<String>()
            val server =
                TestWebSocketServer { ws, _ ->
                    ws.disableAutoNegotiate()
                    ws.sendText(READY)
                    val describe = ws.awaitText() ?: error("missing describe")
                    frames.put(describe)
                    ws.sendText(
                        """{"jsonrpc":"2.0","id":"${idOf(describe)}","result":{
                            "instance_id":"i","profile_id":"p","authority_epoch":3,
                            "capabilities":["server-requests"],
                            "session_create":{"sources":["gui"],"parameters":["title"]}}}""",
                    )
                    val capabilities = ws.awaitText() ?: error("missing capabilities")
                    frames.put(capabilities)
                    ws.sendText("""{"jsonrpc":"2.0","id":"${idOf(capabilities)}","result":{}}""")
                    ws.stayOpen()
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = TestListener()
                    val gateway = Gateway(scope, listener, newHttpClient(), FAST)
                    gateway.connect(connection(server))
                    listener.awaitConnected()
                    assertEquals("hermes-gateway-v1", gateway.negotiatedProtocol())
                    assertNotNull(gateway.runtimeInfo())
                    assertEquals(listOf("gui"), sources(gateway))
                    val describe = frames.poll(2, TimeUnit.SECONDS) ?: error("no describe")
                    assertEquals("runtime.describe", methodOf(describe))
                    val capabilities = frames.poll(2, TimeUnit.SECONDS) ?: error("no capabilities")
                    assertEquals("client.capabilities", methodOf(capabilities))
                    val params = parse(capabilities).getValue("params").jsonObject
                    assertEquals("true", params.getValue("server_requests").jsonPrimitive.content)
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a create routes to the agent profile even when the dashboard omits profile from its declared fields`() =
        runBlocking {
            // The dashboard's `session_create.parameters` is its legacy create-field allowlist and
            // leaves out `profile`, which is the authority route every verb carries. Trusting that
            // list mints the chat on the connection's own profile, and the phone then cannot read
            // the chat back under the profile it recorded — the failure the owner hit on the add icon.
            val created = LinkedBlockingQueue<JsonObject>()
            val server =
                TestWebSocketServer { ws, _ ->
                    ws.disableAutoNegotiate()
                    ws.sendText(READY)
                    val describe = ws.awaitText() ?: error("missing describe")
                    ws.sendText(
                        """{"jsonrpc":"2.0","id":"${idOf(describe)}","result":{
                            "instance_id":"i","profile_id":"forge","authority_epoch":3,
                            "capabilities":[],
                            "session_create":{"sources":["gui"],"parameters":["title"]}}}""",
                    )
                    val capabilities = ws.awaitText() ?: error("missing capabilities")
                    ws.sendText("""{"jsonrpc":"2.0","id":"${idOf(capabilities)}","result":{}}""")
                    val create = ws.awaitText() ?: error("missing create")
                    created.put(parse(create).getValue("params").jsonObject)
                    ws.sendText(
                        """{"jsonrpc":"2.0","id":"${idOf(create)}","result":{
                            "session_id":"local-1","stored_session_id":"local-1","message_count":0,
                            "messages":[],"info":{}}}""",
                    )
                    ws.stayOpen()
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = TestListener()
                    val gateway = Gateway(scope, listener, newHttpClient(), FAST)
                    gateway.connect(connection(server))
                    listener.awaitConnected()
                    assertEquals("local-1", gateway.createSession(title = "Ask Coach", profile = "coach"))
                    val params = created.poll(2, TimeUnit.SECONDS) ?: error("no create")
                    assertEquals("coach", params.getValue("profile").jsonPrimitive.content)
                    assertEquals("Ask Coach", params.getValue("title").jsonPrimitive.content)
                    assertFalse("hidden" in params, "hidden is not a create field and must stay filtered")
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a dashboard without the subprotocol is refused in one line and never dialed again`() =
        runBlocking {
            val server =
                TestWebSocketServer(negotiateProtocol = false) { ws, _ ->
                    ws.sendText(READY)
                    ws.stayOpen()
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = TestListener()
                    val gateway = Gateway(scope, listener, newHttpClient(), FAST)
                    gateway.connect(connection(server))
                    val state = listener.awaitState { it is GatewayState.Unsupported }
                    assertTrue((state as GatewayState.Unsupported).message.contains("older"))
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `an approval request is answered with the same frame id`() =
        runBlocking {
            val reply = LinkedBlockingQueue<JsonObject>()
            val server =
                TestWebSocketServer { ws, _ ->
                    ws.sendText(READY)
                    ws.awaitText() // capabilities
                    ws.sendText(
                        """{"jsonrpc":"2.0","id":"req-1","method":"approval","params":{
                            "session_id":"s","command":"rm -rf build","description":"delete",
                            "choices":["once","deny"]}}""",
                    )
                    val answer = ws.awaitText() ?: error("missing answer")
                    reply.put(parse(answer))
                    ws.stayOpen()
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = TestListener()
                    val gateway = Gateway(scope, listener, newHttpClient(), FAST)
                    gateway.connect(connection(server))
                    listener.awaitConnected()
                    val request = listener.awaitEvent { it is GatewayEvent.ApprovalRequested } as GatewayEvent.ApprovalRequested
                    assertEquals("req-1", request.requestId)
                    assertTrue(gateway.hasServerRequest("req-1"))
                    val delivered =
                        gateway.respondToRequest("req-1", buildJsonObject { put("choice", "once") })
                    assertTrue(delivered)
                    val frame = reply.poll(2, TimeUnit.SECONDS) ?: error("no reply")
                    assertEquals("req-1", frame.getValue("id").jsonPrimitive.content)
                    assertEquals(
                        "once",
                        frame
                            .getValue("result")
                            .jsonObject
                            .getValue("choice")
                            .jsonPrimitive.content,
                    )
                    assertFalse(gateway.hasServerRequest("req-1"))
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `an unimplemented owner request is answered minus 32601`() =
        runBlocking {
            val reply = LinkedBlockingQueue<JsonObject>()
            val server =
                TestWebSocketServer { ws, _ ->
                    ws.sendText(READY)
                    ws.sendText(
                        """{"jsonrpc":"2.0","id":"42","method":"device.exec","params":{}}""",
                    )
                    while (true) {
                        val frame = parse(ws.awaitText() ?: error("missing refusal"))
                        if (frame["error"] != null) {
                            reply.put(frame)
                            break
                        }
                    }
                    ws.stayOpen()
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = TestListener()
                    val gateway = Gateway(scope, listener, newHttpClient(), FAST)
                    gateway.connect(connection(server))
                    listener.awaitConnected()
                    val frame = reply.poll(2, TimeUnit.SECONDS) ?: error("no refusal")
                    assertEquals("42", frame.getValue("id").jsonPrimitive.content)
                    assertEquals(
                        "-32601",
                        frame
                            .getValue("error")
                            .jsonObject
                            .getValue("code")
                            .jsonPrimitive.content,
                    )
                }
            } finally {
                scope.cancel()
            }
        }

    private fun parse(text: String): JsonObject = hermesJson.parseToJsonElement(text).jsonObject

    private fun sources(gateway: Gateway): List<String> =
        ((gateway.runtimeInfo()?.sessionCreate as? JsonObject)?.get("sources") as? kotlinx.serialization.json.JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.content }

    private fun methodOf(frame: String): String = parse(frame).getValue("method").jsonPrimitive.content

    private fun idOf(frame: String): String = parse(frame).getValue("id").jsonPrimitive.content

    private class TestListener : Gateway.Listener {
        private val states = LinkedBlockingQueue<GatewayState>()
        private val events = LinkedBlockingQueue<GatewayEvent>()

        override fun onState(state: GatewayState) {
            states.put(state)
        }

        override fun onEvent(event: GatewayEvent) {
            events.put(event)
        }

        suspend fun awaitConnected() {
            awaitState { it is GatewayState.Connected }
        }

        suspend fun awaitState(predicate: (GatewayState) -> Boolean): GatewayState =
            withTimeout(10_000) {
                while (true) {
                    val state = states.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    if (predicate(state)) return@withTimeout state
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }

        suspend fun awaitEvent(predicate: (GatewayEvent) -> Boolean): GatewayEvent =
            withTimeout(10_000) {
                while (true) {
                    val event = events.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    if (predicate(event)) return@withTimeout event
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }
    }

    private companion object {
        const val READY = """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}"""

        /** `TestWebSocketServer` auto-answers describe; this test answers it itself. */
        val FAST = GatewayConfig(initialBackoffMillis = 20, maxBackoffMillis = 50, handshakeTimeoutMillis = 5_000)

        fun connection(server: TestWebSocketServer): GatewayConnection =
            GatewayConnection(
                Endpoint.parse(server.baseUrl),
                WsAuthParam.TOKEN,
                "test-token",
            )
    }
}
