/*
 * Copyright 2026 LooseWireDev
 *
 * Dismissing a failed prompt row: the controller action re-validates the gate and drops the row
 * from the conversation state every surface renders from. No prompt rows cross the store.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Prefs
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DismissFailedPromptTest {
    @Test
    fun `a failed proven-never-started row exposes delete and removing it clears the group`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.failQueuedSend()
                val failed =
                    fixture.await { state ->
                        state.conversations["stored"]?.prompts?.any {
                            it.status == PromptStatus.FAILED && it.error == QUEUED_START_FAILURE
                        } == true
                    }
                val prompt =
                    failed.conversations
                        .getValue("stored")
                        .prompts
                        .single()
                assertTrue(prompt.deletable)
                assertNull(prompt.dismissalWithheldReason())

                val rows = failed.threadUi().messages
                assertEquals("Retry", rows.single { it.action == "retry:phone-1" }.body)
                // The error text IS the state line here; ConversationRows suppresses a duplicate
                // `:error` row when prompt.error equals the rendered state.
                assertEquals(
                    "$QUEUED_START_FAILURE: queued hello",
                    rows.single { it.id == "prompt:phone-1" }.body,
                )

                fixture.call { activate("stored", "dismissFailed:phone-1") }
                val cleared = fixture.await { it.conversations["stored"]?.prompts.isNullOrEmpty() == true }
                assertTrue(cleared.threadUi().messages.none { it.id.startsWith("prompt:phone-1") })
                assertTrue(cleared.threadUi().messages.none { it.action == "retry:phone-1" })

                // The app's persisted shape stays prompt-free: the row was process-local only.
                fixture.drain()
                assertFalse(fixture.persisted().contains("prompt") && fixture.persisted().contains("phone-1"))
            }
        }

    @Test
    fun `an unknown row opens a sheet without delete and the action cannot remove it`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.unknownSend()
                val unknown =
                    fixture.await { state ->
                        state.conversations["stored"]?.prompts?.singleOrNull { it.outcomeUnknown } != null
                    }
                val prompt =
                    unknown.conversations
                        .getValue("stored")
                        .prompts
                        .single()
                assertFalse(prompt.deletable)
                assertEquals("outcome unknown — reconcile before deleting", prompt.dismissalWithheldReason())

                // Opening the sheet surfaces the withheld reason, never a delete action.
                fixture.call { showPromptActions("stored", prompt.id) }
                val sheet = fixture.await { it.promptActions != null }
                val actions = assertNotNull(sheet.promptActions)
                assertFalse(actions.deletable)
                assertEquals("outcome unknown — reconcile before deleting", actions.withheldReason)
                assertFalse(actions.retryable)
                fixture.call { closePromptActions() }

                // The delete action refuses the row even if something stale still fires it.
                fixture.call { activate("stored", "dismissFailed:${prompt.id}") }
                val kept =
                    fixture.await { state ->
                        state.conversations["stored"]?.prompts?.singleOrNull { it.outcomeUnknown } != null
                    }
                assertEquals(
                    prompt.id,
                    kept.conversations
                        .getValue("stored")
                        .prompts
                        .single()
                        .id,
                )
            }
        }

    @Test
    fun `deleting one failed row keeps a second failed row and its retry`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.failQueuedSend()
                fixture.failSecondSend()
                fixture.await { state -> state.conversations["stored"]?.prompts?.size == 2 }
                fixture.call { activate("stored", "dismissFailed:phone-1") }
                val kept =
                    fixture.await { state ->
                        state.conversations["stored"]?.prompts?.map { it.id } == listOf("phone-2")
                    }
                val row =
                    kept.conversations
                        .getValue("stored")
                        .prompts
                        .single()
                assertTrue(row.deletable)
                assertEquals(PromptStatus.FAILED, row.status)
                assertTrue(kept.threadUi().messages.any { it.action == "retry:phone-2" })
                assertTrue(kept.threadUi().messages.none { it.action == "retry:phone-1" })
            }
        }

    @Test
    fun `conflict rows keep new-chat recovery and refuse delete`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.conflictSend()
                val conflict =
                    fixture.await { state ->
                        state.conversations["stored"]?.prompts?.singleOrNull {
                            it.rejectionCode == SESSION_CONFLICT_CODE
                        } != null
                    }
                val prompt =
                    conflict.conversations
                        .getValue("stored")
                        .prompts
                        .single()
                assertFalse(prompt.deletable)
                fixture.call { activate("stored", "dismissFailed:${prompt.id}") }
                val kept =
                    fixture.await { state ->
                        state.conversations["stored"]?.prompts?.singleOrNull {
                            it.rejectionCode == SESSION_CONFLICT_CODE
                        } != null
                    }
                assertEquals(
                    prompt.id,
                    kept.conversations
                        .getValue("stored")
                        .prompts
                        .single()
                        .id,
                )
            }
        }

    // ── Fixture ──────────────────────────────────────────────────────────

    private class Fixture : AutoCloseable {
        private val blob = AtomicReference<ByteArray?>()
        private val socket =
            TestWebSocketServer { ws, _ ->
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                while (true) {
                    val root = hermesJson.parseToJsonElement(ws.awaitText() ?: break).jsonObject
                    val id = root.getValue("id")
                    val method = root.getValue("method").jsonPrimitive.content
                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"result":"{}"}""")
                }
            }
        private val server =
            TestHttpServer { request ->
                when (request.requestURI.path) {
                    "/api/status" -> request.respondJson(200, """{"auth_required":false}""")
                    "/" -> request.respondHtml(200, "<html></html>")
                    "/api/profiles" -> request.respondJson(200, """{"profiles":[]}""")
                    "/api/sessions" -> request.respondJson(200, """{"sessions":[],"total":0,"has_more":false}""")
                    "/api/sessions/stored" -> request.respondJson(200, """{"id":"stored"}""")
                    "/api/sessions/stored/latest-descendant" -> request.respondJson(200, """{"session_id":"stored"}""")
                    "/api/sessions/stored/messages" -> request.respondJson(200, """{"messages":[],"has_older":false,"has_newer":false}""")
                    else -> request.respondJson(200, "{}")
                }
            }
        private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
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
            ).also {
                it.save(
                    Profile(
                        endpoint = server.baseUrl,
                        token = "fixture",
                        selectedSessionId = "stored",
                        prefs = Prefs(),
                    ),
                )
            }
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

        /** Waits until [predicate] holds on the app state; fails with the current snapshot. */
        suspend fun await(predicate: (AppState) -> Boolean): AppState =
            try {
                withTimeout(3_000) { controller.state.first(predicate) }
            } catch (error: TimeoutCancellationException) {
                throw AssertionError(
                    "prompts=${state.conversations.mapValues { it.value.prompts }}, promptActions=${state.promptActions}",
                    error,
                )
            }

        /** Test-only conversation mutation; same stored-id path the controller helpers use. */
        suspend fun updateConversationForTest(
            session: String,
            transform: (Conversation) -> Conversation,
        ) = call { testTransformConversation(session, transform) }

        suspend fun start() {
            call { resume() }
            withTimeout(3_000) {
                controller.state.first { !it.connecting && !it.startupLoading && it.startupRoute != null }
            }
            drain()
            call { openSession("stored") }
            withTimeout(3_000) { controller.state.first { it.selectedSession == "stored" && !it.threadLoading } }
            drain()
        }

        /** Editor route: PREPARING → submitUnknown. Leaves one UNKNOWN row on the thread. */
        suspend fun unknownSend() {
            call { submit("stored", "maybe sent") }
            drain()
            val id =
                state.conversations
                    .getValue("stored")
                    .prompts
                    .single()
                    .id
            updateConversationForTest("stored") {
                it.copy(
                    prompts =
                        it.prompts.map { row ->
                            row.copy(status = PromptStatus.UNKNOWN, error = "outcome unknown", outcomeUnknown = true)
                        },
                )
            }
        }

        /** A queued send whose admission never starts: the exact QUEUED_START_FAILURE row. */
        suspend fun failQueuedSend() {
            call { submit("stored", "queued hello") }
            drain()
            val id =
                state.conversations
                    .getValue("stored")
                    .prompts
                    .single()
                    .id
            updateConversationForTest("stored") { it.submitResult(id, null, QUEUED_START_FAILURE) }
        }

        suspend fun failSecondSend() {
            call { submit("stored", "second hello") }
            drain()
            val id =
                state.conversations
                    .getValue("stored")
                    .prompts
                    .last()
                    .id
            updateConversationForTest("stored") { it.submitResult(id, null, QUEUED_START_FAILURE) }
        }

        suspend fun conflictSend() {
            call { submit("stored", "conflicted") }
            drain()
            val id =
                state.conversations
                    .getValue("stored")
                    .prompts
                    .single()
                    .id
            updateConversationForTest("stored") {
                it.submitResult(id, null, "rejected (4090)", rejectionCode = SESSION_CONFLICT_CODE)
            }
        }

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

        override fun close() {
            runBlocking { call { close() } }
            socket.close()
            server.close()
            dispatcher.close()
        }
    }
}
