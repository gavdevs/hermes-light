package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.Profile
import dev.loosewire.hermeslight.data.ProfileStorage
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.data.SecretCipher
import dev.loosewire.hermeslight.data.StartupMode
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.TestWebSocketServer
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.newHttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
 * Attachment binds must reach the authority that owns the session (the ws ticket alone scopes to
 * the launch profile), and one canonical missing-session refusal must recover through a fresh
 * resume before the send gives up. Drives the real controller against a strict fake gateway.
 */
class AttachmentOwnerRoutingTest {
    @Test
    fun `photo bind on a coach-owned session routes image attach with the owner profile`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.startBot("coach")
                fixture.attachPhoto("coach-old-tip", path = "/images/coach-photo.png")
                fixture.call { submit("coach-old-tip", "look at this") }

                val attach = fixture.awaitAttachCall()
                assertEquals(
                    "coach",
                    attach.params
                        .getValue("profile")
                        .jsonPrimitive
                        .content,
                )
                assertEquals(
                    "/images/coach-photo.png",
                    attach.params
                        .getValue("path")
                        .jsonPrimitive
                        .content,
                )
                assertEquals("coach-old-tip-runtime1", attach.sessionId)
                val submitted = fixture.awaitSubmit()
                assertEquals(
                    "coach",
                    submitted
                        .getValue("profile")
                        .jsonPrimitive
                        .content,
                )
                assertEquals(PromptStatus.PENDING, fixture.promptStatus(), "accepted — awaiting transcript")
            }
        }

    @Test
    fun `default-profile attachment keeps its unscoped wire`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.attachPhoto("default-main-tip", path = "/images/default-photo.png")
                fixture.call { submit("default-main-tip", "look at this") }

                val attach = fixture.awaitAttachCall()
                assertNull(attach.params["profile"], "the default authority owns unscoped legacy calls")
                assertEquals(
                    "/images/default-photo.png",
                    attach.params
                        .getValue("path")
                        .jsonPrimitive
                        .content,
                )
                val submitted = fixture.awaitSubmit()
                assertNull(submitted["profile"])
                assertEquals(PromptStatus.PENDING, fixture.promptStatus("default-main-tip"), "accepted — awaiting transcript")
            }
        }

    @Test
    fun `a reaped runtime is recovered once and the prompt is still submitted`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.startBot("coach")
                fixture.reapedRefusals.set(1)
                fixture.attachPhoto("coach-old-tip", path = "/images/coach-photo.png")
                fixture.call { submit("coach-old-tip", "look at this") }

                val attaches = fixture.awaitAttachCalls(2)
                // Both binds go to the owning authority; the second carries the resumed runtime id.
                assertTrue(
                    attaches.all {
                        it.params
                            .getValue("profile")
                            .jsonPrimitive.content == "coach"
                    },
                )
                assertEquals("coach-old-tip-runtime1", attaches[0].sessionId)
                assertEquals("coach-old-tip-runtime2", attaches[1].sessionId)
                assertEquals(
                    "coach-old-tip-runtime2",
                    fixture
                        .awaitSubmit()
                        .getValue("session_id")
                        .jsonPrimitive.content,
                )
                // Recovery binds exactly once more: a third image.attach would mean a double bind.
                assertEquals(2, fixture.calls.count { it.method == "image.attach" })
                assertEquals(PromptStatus.PENDING, fixture.promptStatus(), "accepted — awaiting transcript")
            }
        }

    @Test
    fun `two missing-session refusals stop the send without a text-only prompt`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.startBot("coach")
                fixture.reapedRefusals.set(2)
                fixture.attachPhoto("coach-old-tip", path = "/images/coach-photo.png")
                fixture.call { submit("coach-old-tip", "look at this") }

                fixture.awaitAttachCalls(2)
                withTimeout(3_000) {
                    fixture.controller.state.first { state ->
                        val prompt = state.conversations["coach-old-tip"]?.prompts?.singleOrNull()
                        prompt != null && prompt.status == PromptStatus.FAILED
                    }
                }
                val prompt = fixture.prompt()
                assertEquals(PromptStatus.FAILED, prompt.status)
                val rowError = prompt.error.orEmpty()
                // A live send keeps the bind reason verbatim; a promoted resend wraps it in the
                // "attachment not sent" prefix. Either way the item and reason are visible.
                assertTrue(rowError.contains("photo.png") && rowError.contains("session not found"), rowError)
                assertFalse(prompt.outcomeUnknown)
                assertNull(prompt.admissionId)
                assertEquals(listOf("photo"), prompt.attachments.map { it.id })
                assertTrue(fixture.submits.isEmpty(), "a failed bind must never submit bare text")
                val rows = fixture.liveRows()
                assertTrue(rows.any { it.body.contains("photo.png: Dashboard rejected image.attach") }, rows.map { it.body }.toString())
                assertTrue(rows.any { it.action == "retry:${prompt.id}" })
                assertTrue(rows.any { it.mediaLabel == "photo: photo.png" }, "the chip stays on the row")
            }
        }

    @Test
    fun `a refusal on a later attachment names that item`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.startBot("coach")
                fixture.refusesPath.set("/files/report.pdf")
                // Two items; the second one's bind is refused. The row error must name the
                // refused item, not just the first.
                fixture.attachPhoto("coach-old-tip", path = "/images/coach-photo.png")
                fixture.attachFile("coach-old-tip", path = "/files/report.pdf")
                fixture.call { submit("coach-old-tip", "look at this") }

                withTimeout(5_000) {
                    fixture.controller.state.first { state ->
                        val prompt = state.conversations["coach-old-tip"]?.prompts?.singleOrNull()
                        prompt != null && prompt.status == PromptStatus.FAILED
                    }
                }
                val prompt = fixture.prompt()
                assertEquals(PromptStatus.FAILED, prompt.status)
                assertTrue(prompt.error.orEmpty().contains("report.pdf"), prompt.error.orEmpty())
                assertTrue(fixture.submits.isEmpty())
            }
        }

    @Test
    fun `a submit after the bind recovery carries the resumed runtime and needs no own recovery`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.startBot("coach")
                fixture.attachPhoto("coach-old-tip", path = "/images/coach-photo.png")
                // Force the bind recovery so a stale submit would surface the regression: a
                // submit that did not follow the resumed runtime id would carry runtime1 —
                // which the fake refuses with 4001 permission_denied, surfacing as FAILED
                // instead of ACCEPTED and leaving the row honest.
                fixture.reapedRefusals.set(1)
                fixture.call { submit("coach-old-tip", "look at this") }

                fixture.awaitAttachCalls(2)
                assertEquals(
                    "coach-old-tip-runtime2",
                    fixture
                        .awaitSubmit()
                        .getValue("session_id")
                        .jsonPrimitive.content,
                )
                assertEquals(
                    "coach",
                    fixture
                        .awaitSubmit()
                        .getValue("profile")
                        .jsonPrimitive.content,
                )
                // Two coach resumes: the thread open and the bind recovery. A submit-side 4001
                // recovery would add a third, meaning the first submit targeted a dead runtime.
                assertEquals(2, fixture.resumeRequests.count { it == "coach-old-tip" }, fixture.resumeRequests.toString())
                assertEquals(PromptStatus.PENDING, fixture.promptStatus())
            }
        }

    @Test
    fun `file bind follows the same routing and recovery rule`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.startBot("coach")
                fixture.reapedRefusals.set(1)
                fixture.attachFile("coach-old-tip", path = "/files/report.pdf")
                fixture.call { submit("coach-old-tip", "see attached") }

                val attaches = fixture.awaitAttachCalls(2)
                assertEquals("file.attach", attaches[0].method)
                assertEquals(
                    "coach",
                    attaches[0]
                        .params
                        .getValue("profile")
                        .jsonPrimitive.content,
                )
                assertEquals(
                    "coach",
                    attaches[1]
                        .params
                        .getValue("profile")
                        .jsonPrimitive.content,
                )
                assertEquals(
                    "coach-old-tip-runtime2",
                    fixture
                        .awaitSubmit()
                        .getValue("session_id")
                        .jsonPrimitive.content,
                )
                // Recovery binds exactly once more: a third file.attach would mean a double bind.
                assertEquals(2, fixture.calls.count { it.method == "file.attach" })
                assertEquals(PromptStatus.PENDING, fixture.promptStatus(), "accepted — awaiting transcript")
            }
        }

    private class Fixture : AutoCloseable {
        val reapedRefusals = AtomicReference(0)
        val refusesPath = AtomicReference<String?>(null)
        val submits = CopyOnWriteArrayList<JsonObject>()
        val resumeRequests = CopyOnWriteArrayList<String>()

        data class RpcCall(
            val method: String,
            val params: JsonObject,
        ) {
            val sessionId: String? get() = (params["session_id"] as? JsonPrimitive)?.content
        }

        val calls = CopyOnWriteArrayList<RpcCall>()

        suspend fun awaitAttachCall(): RpcCall = awaitAttachCalls(1).single()

        suspend fun awaitAttachCalls(count: Int): List<RpcCall> =
            withTimeout(5_000) {
                while (calls.count { it.method == "image.attach" || it.method == "file.attach" } < count) {
                    withContext(dispatcher) { }
                    delay(10)
                }
                calls.filter { it.method == "image.attach" || it.method == "file.attach" }
            }

        suspend fun awaitSubmit(): JsonObject =
            withTimeout(5_000) {
                while (submits.isEmpty()) {
                    withContext(dispatcher) { }
                    delay(10)
                }
                submits.first()
            }

        fun promptStatus(session: String = "coach-old-tip"): PromptStatus = prompt(session).status

        fun prompt(session: String = "coach-old-tip"): PendingPrompt =
            controller.state.value.conversations
                .getValue(session)
                .prompts
                .single()

        fun liveRows(session: String = "coach-old-tip") =
            controller.state.value.conversations
                .getValue(session)
                .liveRows()

        suspend fun attachPhoto(
            session: String,
            path: String?,
        ) {
            call {
                attach(
                    session,
                    ComposerAttachment(
                        id = "photo",
                        name = "photo.png",
                        mimeType = "image/png",
                        photo = true,
                        open = { byteArrayOf(1, 2, 3).inputStream() },
                        path = path,
                        uploading = false,
                    ),
                )
            }
        }

        suspend fun attachFile(
            session: String,
            path: String?,
        ) {
            call {
                attach(
                    session,
                    ComposerAttachment(
                        id = "file",
                        name = "report.pdf",
                        mimeType = "application/pdf",
                        photo = false,
                        open = { byteArrayOf(4, 5).inputStream() },
                        path = path,
                        uploading = false,
                    ),
                )
            }
        }

        suspend fun start() {
            call { resume() }
            withTimeout(5_000) { controller.state.first { !it.connecting && it.bots.size == 2 } }
            awaitThread("default-main-tip")
        }

        suspend fun startBot(profile: String) {
            start()
            val opened = CompletableDeferred<Unit>()
            call { openBot("profile:$profile") { opened.complete(Unit) } }
            withTimeout(5_000) { opened.await() }
            awaitThread("$profile-old-tip")
        }

        suspend fun call(action: AppController.() -> Unit) = withContext(dispatcher) { controller.action() }

        private suspend fun awaitThread(id: String) {
            withTimeout(5_000) {
                controller.state.first { it.selectedSession == id && !it.threadLoading && it.sessionErrors[id] == null }
            }
        }

        private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        private val blob = AtomicReference<ByteArray?>()

        private fun profileOf(id: String): String? = if (id.startsWith("coach-")) "coach" else null

        private val socket =
            TestWebSocketServer { ws, _ ->
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                val runtimeScopes = mutableMapOf<String, String?>()
                val resumeCounts = mutableMapOf<String, Int>()
                while (true) {
                    val frame = ws.awaitText() ?: break
                    val root = hermesJson.parseToJsonElement(frame).jsonObject
                    val id = root.getValue("id")
                    val params = root["params"]?.jsonObject ?: JsonObject(emptyMap())
                    val method = root.getValue("method").jsonPrimitive.content
                    calls += RpcCall(method, params)
                    val scope = params["profile"] as? JsonPrimitive
                    val result =
                        when (method) {
                            "session.list" -> {
                                val profile = params.getValue("profile").jsonPrimitive.content
                                """{"sessions":[${session(profile)}]}"""
                            }
                            "session.resume" -> {
                                val session = params.getValue("session_id").jsonPrimitive.content
                                resumeRequests += session
                                // A reaped runtime mints a fresh id on every resume, like the real gateway.
                                val runtime = "$session-runtime${resumeCounts.merge(session, 1, Int::plus)}"
                                runtimeScopes[runtime] = scope?.content
                                """{"session_id":"$runtime"}"""
                            }
                            "session.active_list" -> """{"sessions":[]}"""
                            "approval.pending" -> """{"approvals":[]}"""
                            "image.attach", "file.attach" -> {
                                val runtime = params.getValue("session_id").jsonPrimitive.content
                                val owner = params["profile"] as? JsonPrimitive
                                // The ws ticket scopes to the launch authority: a bind without the
                                // owner envelope can never reach a session that lives on another
                                // profile, and a scripted reaped runtime is refused once even on
                                // the right authority until the client resumes it afresh.
                                val coachOwned = runtimeScopes[runtime] == "coach"
                                val routable = if (coachOwned) owner?.content == "coach" else owner?.content == null
                                val reaped =
                                    routable && reapedRefusals.getAndUpdate { current -> if (current > 0) current - 1 else 0 } > 0 ||
                                        (params["path"] as? JsonPrimitive)?.content == refusesPath.get()
                                if (!routable || reaped) {
                                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"session not found"}}""")
                                    continue
                                }
                                if (method == "image.attach") {
                                    """{"attached":true}"""
                                } else {
                                    """{"ref_text":"@file:report.pdf"}"""
                                }
                            }
                            "prompt.submit" -> {
                                val submitted = requireNotNull(params)
                                // The ws ticket scopes prompt.submit exactly like the legacy attach
                                // verbs: a submit for a runtime that lives on another authority is
                                // refused unless it carries that owner. A submit to a runtime this
                                // connection never resumed belongs to the profile owning its id.
                                val runtime = submitted.getValue("session_id").jsonPrimitive.content
                                val owner = submitted["profile"] as? JsonPrimitive
                                val coachOwned =
                                    runtimeScopes[runtime] == "coach" ||
                                        (!runtimeScopes.containsKey(runtime) && runtime.startsWith("coach-"))
                                val routable = if (coachOwned) owner?.content == "coach" else owner == null
                                if (!routable) {
                                    // Production evidence (fix-coach-profile-routing): a submit the
                                    // ws ticket cannot route is a permission refusal, not a missing
                                    // session — it must not trigger the 4001 resume recovery.
                                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"permission_denied"}}""")
                                    continue
                                }
                                submits += submitted
                                """{"status":"accepted"}"""
                            }
                            else -> "{}"
                        }
                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
                }
            }

        private val server =
            TestHttpServer { request ->
                val path = request.requestURI.path
                val profile =
                    request.requestURI.query
                        ?.split('&')
                        ?.firstOrNull { it.startsWith("profile=") }
                        ?.substringAfter('=')
                when {
                    path == "/api/status" -> request.respondJson(200, """{"auth_required":false}""")
                    path == "/" -> request.respondHtml(200, "<html></html>")
                    path == "/api/profiles" ->
                        request.respondJson(200, """{"profiles":[{"name":"default","is_default":true},{"name":"coach"}]}""")
                    path == "/api/sessions" -> {
                        val rows =
                            when (profile) {
                                "coach" -> session("coach")
                                "default" -> session("default")
                                else -> "${session("default")},${session("coach")}"
                            }
                        request.respondJson(200, """{"sessions":[$rows],"total":2,"has_more":false}""")
                    }
                    path.startsWith("/api/sessions/") -> {
                        val id = path.removePrefix("/api/sessions/").substringBefore('/')
                        val expected = profileOf(id)
                        if (expected != null && profile != expected) {
                            request.respondJson(404, """{"error":"session belongs to another profile"}""")
                        } else if (path.endsWith("/latest-descendant")) {
                            request.respondJson(200, """{"session_id":"$id"}""")
                        } else {
                            request.respondJson(200, """{"messages":[],"total":0,"has_older":false,"has_newer":false}""")
                        }
                    }
                    path.endsWith("/api/chat/image-upload") ->
                        request.respondJson(200, """{"ok":true,"path":"/images/uploaded.png"}""")
                    path.endsWith("/api/files/upload") ->
                        request.respondJson(200, """{"ok":true,"path":"/srv/managed/staging/report.pdf"}""")
                    else -> request.respondJson(200, "{}")
                }
            }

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
                        botProfile = "profile:default",
                        selectedSessionId = "default-main-tip",
                        prefs = Prefs(startupDestination = StartupMode.LastUsedSession.value),
                    ),
                )
            }

        private val client =
            newHttpClient()
                .newBuilder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    // Exercise real HTTP and WebSocket transports on their existing local fixtures.
                    val routed =
                        if (request.header("Upgrade") == "websocket") {
                            val target = request.url.newBuilder()
                            target.port(socket.baseUrl.toHttpUrl().port)
                            request.newBuilder().url(target.build()).build()
                        } else {
                            request
                        }
                    chain.proceed(routed)
                }.build()
        val controller = AppController(store, CoroutineScope(SupervisorJob() + dispatcher), client)

        override fun close() {
            runBlocking { call { close() } }
            socket.close()
            server.close()
            dispatcher.close()
        }
    }
}

private fun session(profile: String): String =
    """{"id":"$profile-old-tip","title":"Bot Chat","profile":"$profile","message_count":1,"updated_at":100}"""
