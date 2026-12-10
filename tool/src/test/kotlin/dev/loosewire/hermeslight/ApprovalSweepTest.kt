package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Profile
import dev.loosewire.hermeslight.data.ProfileStorage
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.data.SecretCipher
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.TestWebSocketServer
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.newHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApprovalSweepTest {
    @Test
    fun `canonical not found clears attention without a banner and is skipped until reconnect`() = assertQuietAbsence("not_found")

    @Test
    fun `legacy session not found still clears attention quietly`() = assertQuietAbsence("session not found")

    private fun assertQuietAbsence(message: String) =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.active.set(listOf("missing-runtime" to "idle", "waiting" to "idle"))
                fixture.open("missing")
                assertEquals(
                    DecisionStatus.PENDING,
                    fixture.state.conversations
                        .getValue("missing")
                        .approvals
                        .single()
                        .status,
                )

                fixture.rejection.set(4001 to message)
                fixture.open("missing")
                val state = fixture.state
                assertNull(state.operationError)
                assertTrue(state.sessionErrors.isEmpty())
                assertEquals(
                    DecisionStatus.SETTLED,
                    state.conversations
                        .getValue("missing")
                        .approvals
                        .single()
                        .status,
                )
                assertTrue(state.desktopNotices["missing"].isNullOrEmpty())
                // The sweep continues past absence and still surfaces a real idle-session decision.
                val approval =
                    state.conversations
                        .getValue("waiting")
                        .approvals
                        .single()
                assertEquals(DecisionStatus.PENDING, approval.status)
                assertNull(approval.choice)
                assertEquals("waiting", state.statusStripUi()?.sessionId)
                val before = fixture.asked.count { it == "missing-runtime" }
                fixture.open("missing")
                assertEquals(before, fixture.asked.count { it == "missing-runtime" })

                fixture.call { pause() }
                fixture.start()
                assertTrue(fixture.asked.count { it == "missing-runtime" } > before)
                assertNull(fixture.state.operationError)
                assertTrue(fixture.state.sessionErrors.isEmpty())
                assertTrue(fixture.methods.none { it == "approval.respond" })
            }
        }

    @Test
    fun `only active idle and selected runtime ids are swept not cached history or notices`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.open("cached")
                assertTrue(
                    fixture.state.desktopNotices
                        .getValue("cached")
                        .isNotEmpty(),
                )
                fixture.asked.clear()
                fixture.active.set(listOf("live" to "working", "idle" to "idle", "selected-runtime" to "idle"))
                fixture.open("selected")
                assertTrue("cached" in fixture.state.conversations)
                assertEquals(listOf("selected-runtime", "live", "idle"), fixture.asked.toList())
            }
        }

    @Test
    fun `a pass asks at most ten sessions including the open thread`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.active.set((0 until 20).map { "live-$it" to "idle" })
                fixture.open("selected")
                assertEquals(listOf("selected-runtime") + (0 until 9).map { "live-$it" }, fixture.asked.toList())
                assertEquals(
                    DecisionStatus.PENDING,
                    fixture.state.conversations
                        .getValue("selected")
                        .approvals
                        .single()
                        .status,
                )
            }
        }

    @Test
    fun `other rejections remain visible and are not suppressed`() =
        runBlocking {
            val visible =
                listOf(
                    4001 to "invalid fields",
                    4001 to "permission_denied",
                    4001 to "permission_denied: session not found",
                    4001 to "not_found: other failure",
                    4007 to "not_found",
                    4007 to "session not found",
                )
            for (rejection in visible) {
                Fixture().use { fixture ->
                    fixture.start()
                    fixture.rejection.set(rejection)
                    fixture.open("missing")
                    assertTrue(
                        fixture.state.sessionErrors
                            .getValue("missing")
                            .contains(rejection.second),
                    )
                    fixture.open("missing")
                    assertEquals(2, fixture.asked.count { it == "missing-runtime" })
                }
            }
        }

    @Test
    fun `a restored approval answers with the four canonical keys`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.fenced.set(true)
                fixture.start()
                fixture.open("s")
                val decision =
                    fixture.state.conversations
                        .getValue("s")
                        .approvals
                        .single()
                assertEquals(DecisionStatus.PENDING, decision.status)
                // The sweep that runs after the resume lists the same request without fences; the
                // recovered pair must survive it.
                assertEquals("req-s-runtime", decision.request.promptId)
                assertEquals(4, decision.request.executionGeneration)

                fixture.call { activate("s", "approval:req-s-runtime:once") {} }
                fixture.drain()

                val params = fixture.respondParams.single()
                assertEquals(setOf("session_id", "execution_generation", "prompt_id", "choice"), params.keys)
                assertEquals("req-s-runtime", params.getValue("prompt_id").jsonPrimitive.content)
                assertEquals("4", params.getValue("execution_generation").jsonPrimitive.content)
                assertEquals("once", params.getValue("choice").jsonPrimitive.content)
                assertEquals(
                    DecisionStatus.SETTLED,
                    fixture.state.conversations
                        .getValue("s")
                        .approvals
                        .single()
                        .status,
                )
            }
        }

    private class Fixture : AutoCloseable {
        val active = AtomicReference<List<Pair<String, String>>>(emptyList())
        val rejection = AtomicReference<Pair<Int, String>?>(null)
        val asked = CopyOnWriteArrayList<String>()
        val methods = CopyOnWriteArrayList<String>()

        /** Resume returns the canonical fences for the waiting approval, as a real gateway does. */
        val fenced = AtomicReference(false)
        val respondParams = CopyOnWriteArrayList<JsonObject>()

        suspend fun drain() = awaitSweep()

        private val socket =
            TestWebSocketServer(connections = 2) { ws, _ ->
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                while (true) {
                    val root = hermesJson.parseToJsonElement(ws.awaitText() ?: break).jsonObject
                    val id = root.getValue("id")
                    val method = root.getValue("method").jsonPrimitive.content
                    val session =
                        root["params"]
                            ?.jsonObject
                            ?.get("session_id")
                            ?.jsonPrimitive
                            ?.content
                    methods += method
                    val result =
                        when (method) {
                            "session.resume" ->
                                if (fenced.get()) {
                                    """{"session_id":"$session-runtime","prompts":[{"kind":"approval",
                                        "prompt_id":"req-$session-runtime","execution_generation":4,
                                        "command":"rm -rf build","description":"recursive delete",
                                        "choices":["once","deny"]}]}"""
                                } else {
                                    """{"session_id":"$session-runtime"}"""
                                }
                            "session.active_list" -> {
                                val rows =
                                    active.get().joinToString(",") { (key, status) ->
                                        """{"session_key":"$key","status":"$status"}"""
                                    }
                                """{"sessions":[$rows]}"""
                            }
                            "approval.pending" -> {
                                asked += requireNotNull(session)
                                val failure = rejection.get()?.takeIf { session == "missing-runtime" }
                                if (failure != null) {
                                    ws.sendText(
                                        """{"jsonrpc":"2.0","id":$id,"error":{"code":${failure.first},"message":"${failure.second}"}}""",
                                    )
                                    continue
                                }
                                """{"approvals":[{"request_id":"req-$session","description":"Proceed?","choices":["once","deny"]}]}"""
                            }
                            "approval.respond" -> {
                                respondParams += root.getValue("params").jsonObject
                                """{"status":"resolved"}"""
                            }
                            else -> "{}"
                        }
                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
                }
            }
        private val server =
            TestHttpServer { request ->
                val path = request.requestURI.path
                when {
                    path == "/api/status" -> request.respondJson(200, """{"auth_required":false}""")
                    path == "/" -> request.respondHtml(200, "<html></html>")
                    path == "/api/profiles" -> request.respondJson(200, """{"profiles":[]}""")
                    path == "/api/sessions" -> request.respondJson(200, """{"sessions":[],"total":0,"has_more":false}""")
                    path.endsWith("/latest-descendant") -> {
                        val session = path.removePrefix("/api/sessions/").substringBefore('/')
                        request.respondJson(200, """{"session_id":"$session"}""")
                    }
                    path.startsWith("/api/sessions/") ->
                        request.respondJson(200, """{"messages":[],"total":0,"has_older":false,"has_newer":false}""")
                    else -> request.respondJson(200, "{}")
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
                                    .port(socket.baseUrl.toHttpUrl().port)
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
        private val controller = AppController(store, CoroutineScope(controllerJob + dispatcher), client)
        val state: AppState get() = controller.state.value

        suspend fun start() {
            val connections = controller.diagnostics.snapshot().count { it.detail == "state=connected" }
            call { resume() }
            withTimeout(3_000) {
                controller.diagnostics.revision.first {
                    controller.diagnostics.snapshot().count { it.detail == "state=connected" } > connections
                }
                controller.state.first { !it.connecting && !it.startupLoading && !it.threadLoading && it.startupRoute != null }
            }
            awaitSweep()
        }

        suspend fun open(session: String) {
            call { openSession(session) }
            withTimeout(3_000) { controller.state.first { it.selectedSession == session && !it.threadLoading } }
            awaitSweep()
        }

        suspend fun call(action: AppController.() -> Unit) = withContext(dispatcher) { controller.action() }

        private suspend fun awaitSweep() {
            // Drain controller work, including passes started by an open, without timing sleeps.
            withTimeout(3_000) {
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
            socket.close()
            server.close()
            dispatcher.close()
        }
    }
}
