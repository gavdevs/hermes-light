package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Profile
import dev.loosewire.hermeslight.data.ProfileStorage
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.data.SecretCipher
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.TestWebSocket
import dev.loosewire.hermeslight.net.TestWebSocketServer
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.newHttpClient
import dev.loosewire.hermeslight.net.queryParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A dashboard may mint a provisional session id at `session.create` and settle the stored
 * transcript under a different (descendant) id. These tests drive the real controller against a
 * dashboard that behaves that way, including the bounded list fallback and a 404 on an already
 * remembered slug.
 */
class SessionIdentityTest {
    @Test
    fun `create resolves the stored descendant before the first transcript read and refreshes the list`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.descendants.set(mapOf("prov-create" to "stored-create"))
                fixture.messageBodies.set(mapOf("stored-create" to messages("verified after create")))
                fixture.start()
                // The create response alone does not provide this row: opening must refresh the roster.
                fixture.sessionsBody.set(sessionList(sessionRow("stored-create", "fresh chat", NOW_SECONDS)))

                fixture.create("fresh chat")
                val state =
                    fixture.await {
                        it.selectedSession == "stored-create" &&
                            it.createdSession == "stored-create" &&
                            it.messages.any { row -> row.text == "verified after create" } &&
                            !it.creatingSession &&
                            it.sessions.any { row -> row.id == "stored-create" }
                    }

                assertEquals(listOf("stored-create"), fixture.opened.toList())
                assertEquals("stored-create", state.threadUi().sessionId)
                assertEquals("fresh chat", state.sessions.first { it.id == "stored-create" }.title)
                assertNull(state.operationError)
                assertTrue(state.sessionErrors.isEmpty())

                val descendantAt = fixture.requests.indexOf("/api/sessions/prov-create/latest-descendant")
                val messagesAt = fixture.requests.indexOf("/api/sessions/stored-create/messages")
                assertTrue(descendantAt >= 0, "provisional id was never resolved: ${fixture.requests}")
                assertTrue(messagesAt > descendantAt, "transcript was read before the descendant resolved: ${fixture.requests}")
                assertFalse("/api/sessions/prov-create/messages" in fixture.requests)
                assertEquals(1, fixture.requests.count { it == "/api/sessions/prov-create/latest-descendant" })
            }
        }

    @Test
    fun `create adopts the dashboard stored_session_id hint before probing the provisional id`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.createBody.set("""{"session_id":"prov-hint","stored_session_id":"stored-hint"}""")
                fixture.descendants.set(mapOf("stored-hint" to "stored-hint"))
                fixture.messageBodies.set(mapOf("stored-hint" to messages("verified from hint")))
                fixture.sessionsBody.set(sessionList(sessionRow("stored-hint", "fresh chat", NOW_SECONDS)))
                fixture.start()

                fixture.create("fresh chat")
                val state =
                    fixture.await {
                        it.selectedSession == "stored-hint" &&
                            it.createdSession == "stored-hint" &&
                            it.messages.any { row -> row.text == "verified from hint" } &&
                            !it.creatingSession
                    }

                assertEquals(listOf("stored-hint"), fixture.opened.toList())
                assertEquals("stored-hint", state.threadUi().sessionId)
                assertEquals(1, fixture.requests.count { it == "/api/sessions/stored-hint/latest-descendant" })
                assertFalse(fixture.requests.any { it == "/api/sessions/prov-hint/latest-descendant" })
                assertFalse(fixture.requests.any { it == "/api/sessions/prov-hint/messages" })
            }
        }

    @Test
    fun `descendant 404 adopts the newest session created in the fifteen second window`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.createBody.set("""{"session_id":"prov-fallback"}""")
                fixture.sessionsBody.set(
                    sessionList(
                        // Recently active, but not created by this call: an updated timestamp must not win.
                        sessionRow("old-active", "fresh chat", NOW_SECONDS - 200, lastActive = NOW_SECONDS + 100),
                        // Created in the future beyond the bounded window.
                        sessionRow("too-new", "fresh chat", NOW_SECONDS + 40),
                        // The session this create actually produced.
                        sessionRow("stored-window", "fresh chat", NOW_SECONDS + 2),
                    ),
                )
                fixture.messageBodies.set(mapOf("stored-window" to messages("verified after fallback")))
                fixture.start()

                fixture.create("fresh chat")
                val state =
                    fixture.await {
                        it.selectedSession == "stored-window" &&
                            it.createdSession == "stored-window" &&
                            it.messages.any { row -> row.text == "verified after fallback" } &&
                            !it.creatingSession
                    }

                assertEquals(listOf("stored-window"), fixture.opened.toList())
                assertEquals("stored-window", state.threadUi().sessionId)
                assertNull(state.operationError)
                assertTrue(state.sessionErrors.isEmpty())
                assertEquals(1, fixture.requests.count { it == "/api/sessions/prov-fallback/latest-descendant" })
                assertFalse(fixture.requests.any { it == "/api/sessions/old-active/messages" })
                assertFalse(fixture.requests.any { it == "/api/sessions/too-new/messages" })
                assertFalse(fixture.requests.any { it == "/api/sessions/prov-fallback/messages" })
            }
        }

    @Test
    fun `unverifiable create surfaces the provisional id and never opens a thread`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.createBody.set("""{"session_id":"prov-fallback"}""")
                fixture.sessionsBody.set(
                    sessionList(
                        sessionRow("old-active", "fresh chat", NOW_SECONDS - 200, lastActive = NOW_SECONDS + 100),
                    ),
                )
                fixture.start()

                fixture.create("fresh chat")
                val state =
                    fixture.await {
                        !it.creatingSession &&
                            it.operationError?.contains("prov-fallback") == true
                    }

                assertTrue(fixture.opened.isEmpty())
                assertTrue(state.selectedSession != "prov-fallback")
                assertTrue(state.createdSession != "prov-fallback")
                assertTrue(state.threadUi().sessionId != "prov-fallback")
                assertEquals(1, fixture.requests.count { it == "/api/sessions/prov-fallback/latest-descendant" })
                assertEquals(1, fixture.requests.count { it == "/api/sessions/prov-fallback/messages" })
                assertEquals(1, fixture.calls.value.count { it.method == "session.create" })
            }
        }

    @Test
    fun `existing session 404 retries the descendant exactly once without a banner`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.descendants.set(mapOf("held-slug" to "stored-open"))
                fixture.messageBodies.set(mapOf("stored-open" to messages("migrated newest")))
                fixture.start()

                fixture.open("held-slug")
                val state =
                    fixture.await {
                        it.selectedSession == "stored-open" &&
                            it.messages.any { row -> row.text == "migrated newest" } &&
                            !it.threadLoading
                    }

                assertNull(state.operationError)
                assertTrue(state.sessionErrors.isEmpty())
                assertNull(state.threadUi().error)
                assertEquals(1, fixture.requests.count { it == "/api/sessions/held-slug/latest-descendant" })
                assertEquals(1, fixture.requests.count { it == "/api/sessions/held-slug/messages" })
                assertEquals(2, fixture.requests.count { it == "/api/sessions/stored-open/messages" })
            }
        }

    @Test
    fun `existing session 404 with no descendant names the held id and does not loop`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()

                fixture.open("dead-slug")
                val state =
                    fixture.await {
                        !it.threadLoading &&
                            (
                                it.sessionErrors["dead-slug"]?.contains("dead-slug") == true ||
                                    it.threadUi().error?.contains("dead-slug") == true ||
                                    it.operationError?.contains("dead-slug") == true
                            )
                    }

                assertTrue(
                    state.threadUi().error?.contains("dead-slug") == true ||
                        state.operationError?.contains("dead-slug") == true,
                    "error did not name the held id: ${state.threadUi().error} / ${state.operationError}",
                )
                assertTrue(state.threadUi().messages.any { it.action == "new-chat" })
                assertEquals(2, fixture.requests.count { it == "/api/sessions/dead-slug/messages" })
                assertEquals(1, fixture.requests.count { it == "/api/sessions/dead-slug/latest-descendant" })
            }
        }

    @Test
    fun `both failed identities keep the old thread and leave a New chat affordance`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.createBody.set("""{"session_id":"prov-fallback"}""")
                fixture.sessionsBody.set(
                    sessionList(sessionRow("dead-existing", "old chat", NOW_SECONDS - 200)),
                )
                fixture.start()

                fixture.open("dead-existing")
                val broken =
                    fixture.await {
                        !it.threadLoading &&
                            it.threadUi().error?.contains("dead-existing") == true
                    }
                assertTrue(broken.threadUi().messages.any { it.action == "new-chat" })

                fixture.create("fresh chat")
                val failed =
                    fixture.await {
                        !it.creatingSession && it.operationError?.contains("prov-fallback") == true
                    }

                assertEquals("dead-existing", failed.selectedSession)
                assertTrue(fixture.opened.isEmpty())
                assertTrue(failed.threadUi().messages.any { it.action == "new-chat" && it.body == "New chat" })

                fixture.call { activate("dead-existing", "new-chat", onSessionCreated = { fixture.opened += it }) }
                fixture.awaitCalls("session.create", 2)
                val again =
                    fixture.await {
                        !it.creatingSession && it.operationError?.contains("prov-fallback") == true
                    }
                assertEquals("dead-existing", again.selectedSession)
                assertTrue(fixture.opened.isEmpty())
                assertTrue(again.threadUi().messages.any { it.action == "new-chat" })
            }
        }

    @Test
    fun `prompt submit and stop use the adopted stored id never the provisional`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.createBody.set("""{"session_id":"prov-live"}""")
                fixture.descendants.set(mapOf("prov-live" to "stored-live"))
                fixture.messageBodies.set(mapOf("stored-live" to messages("live thread")))
                fixture.sessionsBody.set(sessionList(sessionRow("stored-live", "fresh chat", NOW_SECONDS)))
                fixture.start()

                fixture.create("fresh chat")
                fixture.await {
                    it.selectedSession == "stored-live" &&
                        it.messages.any { row -> row.text == "live thread" } &&
                        !it.creatingSession
                }

                fixture.sendEvent("message.start", "stored-live")
                fixture.await { it.threadUi().running }

                fixture.call { submit("stored-live", "hello from the phone") }
                val submit = fixture.awaitCall("prompt.submit")
                assertEquals("stored-live", submit.sessionId)
                assertEquals("hello from the phone", submit.params["text"]?.jsonPrimitive?.content)

                fixture.call { activate("stored-live", "stop") }
                val interrupt = fixture.awaitCall("session.interrupt")
                assertEquals("stored-live", interrupt.sessionId)

                assertTrue(
                    fixture.calls.value
                        .filter { it.method == "prompt.submit" || it.method == "session.interrupt" }
                        .all { it.sessionId != "prov-live" },
                )
            }
        }

    private class Fixture : AutoCloseable {
        val descendants = AtomicReference<Map<String, String>>(emptyMap())
        val messageBodies = AtomicReference<Map<String, String>>(emptyMap())
        val sessionsBody = AtomicReference<String>(sessionList())
        val createBody = AtomicReference("""{"session_id":"prov-create"}""")
        val requests = CopyOnWriteArrayList<String>()
        val opened = CopyOnWriteArrayList<String>()
        val calls = MutableStateFlow<List<GatewayCall>>(emptyList())
        private val socket = AtomicReference<TestWebSocket?>(null)

        private val server =
            TestHttpServer { request ->
                val path = request.requestURI.path
                requests += path
                when {
                    path == "/api/status" -> request.respondJson(200, """{"auth_required":false}""")
                    path == "/" -> request.respondHtml(200, "<html></html>")
                    path == "/api/profiles" -> request.respondJson(200, """{"profiles":[]}""")
                    path == "/api/sessions" -> {
                        // The live dashboard bounds this route at le=100; a larger page is a 422.
                        val limit = queryParameters(request.requestURI)["limit"]?.toIntOrNull() ?: 0
                        if (limit > 100) {
                            request.respondJson(
                                422,
                                """{"detail":[{"loc":["query","limit"],"msg":"Input should be less than or equal to 100"}]}""",
                            )
                        } else {
                            request.respondJson(200, sessionsBody.get())
                        }
                    }
                    path.startsWith("/api/sessions/") && path.endsWith("/latest-descendant") -> {
                        val id = path.removePrefix("/api/sessions/").removeSuffix("/latest-descendant")
                        val tip = descendants.get()[id]
                        if (tip == null) {
                            request.respondJson(404, """{"error":"Not found on the dashboard (HTTP 404)"}""")
                        } else {
                            request.respondJson(200, """{"session_id":"$tip"}""")
                        }
                    }
                    path.startsWith("/api/sessions/") && path.endsWith("/messages") -> {
                        val id = path.removePrefix("/api/sessions/").removeSuffix("/messages")
                        val body = messageBodies.get()[id]
                        if (body == null) {
                            request.respondJson(404, """{"error":"Not found on the dashboard (HTTP 404)"}""")
                        } else {
                            request.respondJson(200, body)
                        }
                    }
                    path.startsWith("/api/sessions/") && path.endsWith("/messages/around") ->
                        request.respondJson(404, """{"error":"Not found on the dashboard (HTTP 404)"}""")
                    path.startsWith("/api/sessions/") -> request.respondJson(200, """{"session_id":"$path"}""")
                    else -> request.respondJson(404, """{"error":"Not found"}""")
                }
            }

        private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        private val blob = AtomicReference<ByteArray?>()
        private val store =
            ProfileStore(
                object : ProfileStorage {
                    override fun read(): ByteArray? = blob.get()?.copyOf()

                    override fun write(bytes: ByteArray) {
                        blob.set(bytes.copyOf())
                    }

                    override fun clear() {
                        blob.set(null)
                    }
                },
                object : SecretCipher {
                    override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()

                    override fun decrypt(encrypted: ByteArray): ByteArray = encrypted.copyOf()
                },
            ).also { it.save(Profile(endpoint = server.baseUrl, token = "fixture")) }

        private val ws =
            TestWebSocketServer(connections = 2) { webSocket, _ ->
                socket.set(webSocket)
                webSocket.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                while (true) {
                    val root = hermesJson.parseToJsonElement(webSocket.awaitText() ?: break).jsonObject
                    val id = root.getValue("id").toString()
                    val method = root.getValue("method").jsonPrimitive.content
                    val params = root["params"]?.jsonObject ?: JsonObject(emptyMap())
                    val sessionId = (params["session_id"] as? JsonPrimitive)?.content
                    calls.update { it + GatewayCall(method, params) }
                    val result =
                        when (method) {
                            "session.create" -> createBody.get()
                            "session.resume" -> """{"session_id":"${sessionId ?: "runtime"}"}"""
                            "session.active_list" -> """{"sessions":[]}"""
                            "approval.pending" -> """{"approvals":[]}"""
                            "prompt.submit" -> """{"status":"accepted"}"""
                            "session.interrupt" -> """{"status":"not_running"}"""
                            else -> "{}"
                        }
                    webSocket.sendText("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
                }
            }

        private val client =
            newHttpClient()
                .newBuilder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    val routed =
                        if (request.header("Upgrade") == "websocket") {
                            val target =
                                request.url
                                    .newBuilder()
                                    .port(ws.baseUrl.toHttpUrl().port)
                                    .build()
                            request
                                .newBuilder()
                                .url(target)
                                .build()
                        } else {
                            request
                        }
                    chain.proceed(routed)
                }.build()
        private val controllerJob = SupervisorJob()
        private val controller =
            AppController(
                store,
                CoroutineScope(controllerJob + dispatcher),
                client,
                clock = { NOW },
            )

        suspend fun start() {
            val connections = controller.diagnostics.snapshot().count { it.detail == "state=connected" }
            call { resume() }
            withTimeout(5_000) {
                controller.diagnostics.revision.first {
                    controller.diagnostics.snapshot().count { it.detail == "state=connected" } > connections
                }
                controller.state.first {
                    !it.connecting && !it.startupLoading && !it.threadLoading && it.startupRoute != null
                }
            }
            drain()
        }

        suspend fun create(title: String?) {
            call { createSession(title = title, onOpened = { opened += it }) }
            drain()
        }

        suspend fun open(session: String) {
            call { openSession(session) }
        }

        fun sendEvent(
            type: String,
            sessionId: String,
        ) {
            checkNotNull(socket.get()) { "gateway socket is not connected" }.sendText(
                """{"jsonrpc":"2.0","method":"event","params":{"type":"$type","session_id":"$sessionId","payload":{}}}""",
            )
        }

        suspend fun await(predicate: (AppState) -> Boolean): AppState =
            try {
                withTimeout(5_000) { controller.state.first(predicate) }
            } catch (error: TimeoutCancellationException) {
                val state = controller.state.value
                throw AssertionError(
                    "selected=${state.selectedSession}, created=${state.createdSession}, " +
                        "creating=${state.creatingSession}, errors=${state.sessionErrors}, " +
                        "operation=${state.operationError}, messages=${state.messages.map { it.text }}, " +
                        "requests=$requests, calls=${calls.value.map { it.method }}",
                    error,
                )
            }

        suspend fun awaitCall(method: String): GatewayCall =
            try {
                withTimeout(5_000) {
                    calls.first { list -> list.any { it.method == method } }.last { it.method == method }
                }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError("$method was not sent; calls=${calls.value.map { it.method }}", error)
            }

        suspend fun awaitCalls(
            method: String,
            count: Int,
        ): List<GatewayCall> =
            try {
                withTimeout(5_000) {
                    calls.first { list -> list.count { it.method == method } >= count }
                }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError("$method was not sent $count times; calls=${calls.value.map { it.method }}", error)
            }

        suspend fun call(action: AppController.() -> Unit) = withContext(dispatcher) { controller.action() }

        private suspend fun drain() {
            withTimeout(5_000) {
                withContext(dispatcher) {
                    while (true) {
                        val pending = controllerJob.children.toList()
                        if (pending.isEmpty()) break
                        pending.forEach { it.join() }
                    }
                }
            }
        }

        override fun close() {
            runBlocking { call { close() } }
            ws.close()
            server.close()
            dispatcher.close()
        }
    }
}

private data class GatewayCall(
    val method: String,
    val params: JsonObject,
) {
    val sessionId: String? get() = (params["session_id"] as? JsonPrimitive)?.content
}

private fun messages(text: String): String =
    """{"messages":[{"id":1,"role":"assistant","content":"$text"}],"has_older":false,"has_newer":false}"""

private fun sessionRow(
    id: String,
    title: String,
    createdSeconds: Long,
    lastActive: Long = createdSeconds,
): String =
    """{"id":"$id","title":"$title","source":"desktop","session_started":$createdSeconds,""" +
        """"created_at":$createdSeconds,"last_active":$lastActive,"message_count":1}"""

private fun sessionList(vararg rows: String): String = """{"sessions":[${rows.joinToString(",")}],"total":${rows.size},"has_more":false}"""

private const val NOW_SECONDS = 1_806_494_400L
private const val NOW = NOW_SECONDS * 1_000L
