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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QuestionDeliveryTest {
    @Test
    fun `multiple entries and reverse-order toggles send exactly one ordered card answer`() =
        runBlocking {
            Fixture(
                """{"prompt_id":"p","execution_generation":9,"questions":[
                    {"qid":"q1","question":"License?","choices_offered":["AGPL-3.0 (Recommended)","MIT"]},
                    {"qid":"q2","question":"Features?","choices":["First","Second"],"multi_select":true}]}""",
            ).use { fixture ->
                fixture.open()
                assertTrue(
                    fixture.state
                        .threadUi()
                        .messages
                        .single()
                        .body
                        .contains("License?"),
                )
                fixture.call { activate("stored", "clarify:p:q1:0") }
                fixture.call { activate("stored", "clarify:p:send") }
                fixture.drain()
                assertTrue(fixture.sent.isEmpty())
                fixture.call { activate("stored", "clarify:p:q2:1") }
                val options =
                    fixture.state
                        .threadUi()
                        .messages
                        .single()
                        .actions
                assertTrue(options.any { it.label == "First" && it.action != null })
                assertTrue(options.any { it.label == "selected — Second" && it.action != null })
                fixture.call { activate("stored", "clarify:p:q2:0") }
                assertTrue(fixture.sent.isEmpty())
                fixture.call {
                    activate("stored", "clarify:p:send")
                    activate("stored", "clarify:p:send")
                }
                fixture.drain()
                assertEquals(1, fixture.sent.size)
                val call = fixture.sent.single()
                assertEquals("clarify.respond", call["method"]?.jsonPrimitive?.content)
                val params = call.getValue("params").jsonObject
                assertEquals(setOf("session_id", "prompt_id", "execution_generation", "answer"), params.keys)
                assertEquals("AGPL-3.0 (Recommended); First, Second", params.getValue("answer").jsonPrimitive.content)
                assertEquals("stored", params.getValue("session_id").jsonPrimitive.content)
                assertEquals("9", params.getValue("execution_generation").jsonPrimitive.content)
                val row =
                    fixture.state
                        .threadUi()
                        .messages
                        .single()
                assertTrue(row.body.contains("AGPL-3.0 (Recommended)"))
                assertTrue(row.actions.isEmpty())
            }
        }

    @Test
    fun `typed answer uses editor route not prompt submit or draft`() =
        runBlocking {
            Fixture("""{"prompt_id":"p","execution_generation":9,"question":"Project name?"}""").use { fixture ->
                fixture.open()
                val entries = fixture.entries("clarify:p:q0:type")
                assertEquals(listOf(QuestionEntry("clarify:p:q0:type", "Project name?", false)), entries)
                fixture.call { answerQuestionEntries("stored", mapOf(entries.single().action to "Mealforge")) }
                fixture.drain()
                assertEquals(
                    "Mealforge",
                    fixture.sent
                        .single()
                        .getValue("params")
                        .jsonObject
                        .getValue("answer")
                        .jsonPrimitive.content,
                )
                assertTrue(
                    fixture.state.conversations
                        .getValue("stored")
                        .prompts
                        .isEmpty(),
                )
                assertEquals(
                    "",
                    fixture.state.conversations
                        .getValue("stored")
                        .composer,
                )
                assertFalse(fixture.persisted().contains("Mealforge"))
            }
        }

    @Test
    fun `secure cancellation sends nothing and a rejected answer stays usable without leaking`() =
        runBlocking {
            Fixture("""{"prompt_id":"p","execution_generation":9,"question":"Enter API token"}""").use { fixture ->
                fixture.open()
                val entries = fixture.entries("clarify:p:q0:enter")
                assertTrue(entries.single().secure)
                val cancelled = QuestionEntryFlow(entries)
                cancelled.record(entries.single(), "cancelled-private")
                cancelled.clear()
                cancelled.submit { error("Cancelled flow sent an answer") }
                fixture.call { activate("stored", "clarify:p:q0:cancel") }
                fixture.drain()
                assertTrue(fixture.sent.isEmpty())
                assertEquals(entries, fixture.entries("clarify:p:q0:enter"))

                val secret = "private-short-fragment"
                fixture.reject.set(true)
                val flow = QuestionEntryFlow(entries)
                flow.record(entries.single(), secret)
                fixture.call { flow.submit { answerQuestionEntries("stored", it) } }
                fixture.drain()
                assertEquals(
                    secret,
                    fixture.sent
                        .single()
                        .getValue("params")
                        .jsonObject
                        .getValue("answer")
                        .jsonPrimitive.content,
                )
                assertEquals(
                    DecisionStatus.PENDING,
                    fixture.state.conversations
                        .getValue("stored")
                        .clarifications
                        .single()
                        .status,
                )
                assertEquals(entries, fixture.entries("clarify:p:q0:enter"))
                assertFalse(fixture.state.toString().contains(secret))
                assertFalse(
                    fixture.state
                        .threadUi()
                        .toString()
                        .contains(secret),
                )
                assertFalse(fixture.persisted().contains(secret))
                assertFalse(fixture.diagnostics().contains(secret))

                fixture.reject.set(false)
                fixture.call { answerQuestionEntries("stored", mapOf(entries.single().action to "replacement-private")) }
                fixture.drain()
                assertEquals(2, fixture.sent.size)
                val row =
                    fixture.state
                        .threadUi()
                        .messages
                        .single()
                assertTrue(row.body.contains("•••• sent"))
                assertTrue(row.origin.orEmpty().contains("secure entry"))
                assertTrue(row.actions.isEmpty())
                assertFalse(fixture.state.toString().contains("replacement-private"))
                assertFalse(fixture.diagnostics().contains("replacement-private"))
            }
        }

    @Test
    fun `secure batch collects editor-only values then sends once and masks all state`() =
        runBlocking {
            Fixture(
                """{"prompt_id":"p","execution_generation":9,"questions":[
                    {"qid":"a","question":"Password?","secret":true},
                    {"qid":"b","question":"Token?","secure":true}]}""",
            ).use { fixture ->
                fixture.open()
                val entries = fixture.entries("clarify:p:a:enter")
                assertEquals(2, entries.size)
                val flow = QuestionEntryFlow(entries)
                flow.record(entries[0], "first-private-value")
                assertFalse(fixture.state.toString().contains("first-private-value"))
                assertTrue(fixture.sent.isEmpty())
                flow.record(entries[1], "second-private-value")
                fixture.call { flow.submit { answerQuestionEntries("stored", it) } }
                fixture.drain()
                assertEquals(1, fixture.sent.size)
                assertEquals(
                    "first-private-value; second-private-value",
                    fixture.sent
                        .single()
                        .getValue("params")
                        .jsonObject
                        .getValue("answer")
                        .jsonPrimitive.content,
                )
                assertFalse(fixture.state.toString().contains("private-value"))
                assertFalse(fixture.diagnostics().contains("private-value"))
                assertFalse(fixture.persisted().contains("private-value"))
            }
        }

    private class Fixture(
        private val prompt: String,
    ) : AutoCloseable {
        val sent = CopyOnWriteArrayList<JsonObject>()
        val reject = AtomicReference(false)
        private val socket =
            TestWebSocketServer { ws, _ ->
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                while (true) {
                    val root = hermesJson.parseToJsonElement(ws.awaitText() ?: break).jsonObject
                    val id = root.getValue("id")
                    val method = root.getValue("method").jsonPrimitive.content
                    val result =
                        when (method) {
                            "session.resume" -> """{"session_id":"stored","pending_clarify":$prompt}"""
                            "session.active_list" -> """{"sessions":[]}"""
                            "approval.pending" -> """{"approvals":[]}"""
                            "clarify.respond" -> {
                                sent += root
                                if (reject.get()) {
                                    // Deliberately reflect part of a secret, not the whole joined answer.
                                    ws.sendText(
                                        """{"jsonrpc":"2.0","id":$id,"error":{"code":4007,"message":"private-short-fragment rejected"}}""",
                                    )
                                    continue
                                }
                                """{"status":"submitted"}"""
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
                    path.endsWith("/latest-descendant") -> request.respondJson(200, """{"session_id":"stored"}""")
                    path.startsWith("/api/sessions/") -> request.respondJson(200, """{"messages":[],"has_older":false,"has_newer":false}""")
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
                            request
                                .newBuilder()
                                .url(
                                    request.url
                                        .newBuilder()
                                        .port(socket.baseUrl.toHttpUrl().port)
                                        .build(),
                                ).build()
                        } else {
                            request
                        }
                    chain.proceed(routed)
                }.build()
        private val job = SupervisorJob()
        private val controller = AppController(store, CoroutineScope(job + dispatcher), client)
        val state: AppState get() = controller.state.value

        suspend fun open() {
            call { resume() }
            withTimeout(3_000) {
                controller.state.first { !it.connecting && !it.startupLoading && it.startupRoute != null }
            }
            drain()
            call { openSession("stored") }
            withTimeout(3_000) {
                controller.state.first { it.selectedSession == "stored" && !it.threadLoading }
            }
            drain()
        }

        suspend fun entries(action: String): List<QuestionEntry> = withContext(dispatcher) { controller.questionEntries("stored", action) }

        suspend fun call(action: AppController.() -> Unit) = withContext(dispatcher) { controller.action() }

        suspend fun drain() {
            withTimeout(3_000) {
                withContext(dispatcher) {
                    while (true) {
                        val pending = job.children.toList()
                        if (pending.isEmpty()) break
                        pending.forEach { it.join() }
                    }
                }
            }
        }

        fun persisted(): String = blob.get()?.decodeToString().orEmpty()

        fun diagnostics(): String = controller.diagnostics.report("test", server.baseUrl)

        override fun close() {
            runBlocking { call { close() } }
            socket.close()
            server.close()
            dispatcher.close()
        }
    }
}
