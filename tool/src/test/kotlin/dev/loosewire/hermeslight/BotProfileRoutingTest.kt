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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BotProfileRoutingTest {
    @Test
    fun `switching bots after connect scopes resume and later background retry to the session profile`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.openBot("chef")
                fixture.openBot("default")
                // An older bot's queued/retried work must not follow the newly visible bot.
                fixture.call { submit("chef-main-tip", "Keep this with Chef") }
                val first = withTimeout(2_000) { fixture.firstChefSubmit.await() }
                assertEquals("chef", first["profile"]?.jsonPrimitive?.content, "first submit must route to the resumed authority")
                val submitted = withTimeout(2_000) { fixture.acceptedChef.await() }
                assertEquals("Keep this with Chef", submitted.getValue("text").jsonPrimitive.content)
                assertEquals("chef-main-tip-runtime", first.getValue("session_id").jsonPrimitive.content)
                assertEquals("chef-next-tip-runtime", submitted.getValue("session_id").jsonPrimitive.content)
                val submissionId = first.getValue("input_id").jsonPrimitive.content
                assertTrue(submissionId.isNotBlank())
                assertEquals(submissionId, submitted.getValue("input_id").jsonPrimitive.content)
                assertEquals(listOf("chef-main-tip" to "chef", "chef-next-tip" to "chef"), fixture.chefResumes.toList())
                assertTrue(fixture.chefReads.isNotEmpty())
                assertTrue(fixture.chefReads.all { it == "chef" })
            }
        }

    @Test
    fun `new Chef session sends to the authority that created it`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.openBot("chef")
                val opened = CompletableDeferred<String>()
                fixture.call { createSession { opened.complete(it) } }
                val session = withTimeout(2_000) { opened.await() }
                fixture.call { submit(session, "First send") }
                val submitted = withTimeout(2_000) { fixture.acceptedChef.await() }
                assertEquals("chef", submitted.getValue("profile").jsonPrimitive.content)
                assertEquals("chef-new", submitted.getValue("session_id").jsonPrimitive.content)
            }
        }

    @Test
    fun `default send keeps its unscoped wire format`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.call { submit("default-main-tip", "Keep this with Default") }
                val submitted = withTimeout(2_000) { fixture.acceptedDefault.await() }
                assertEquals(setOf("session_id", "text", "input_id"), submitted.keys)
                assertEquals("default-main-tip-runtime", submitted.getValue("session_id").jsonPrimitive.content)
                assertEquals("Keep this with Default", submitted.getValue("text").jsonPrimitive.content)
            }
        }

    @Test
    fun `opening a bot shows that profile's session list without opening a thread`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.openBotSessions("chef")
                fixture.awaitBotSessions("chef")
            }
        }

    @Test
    fun `aggregate first page files every row under its own bot`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.aggregate = Fixture.Aggregate.Ok
                fixture.start()
                val state = fixture.awaitChats { !it.sessionsFallback && it.sessions.size == 2 }

                assertEquals(setOf("forge", "chef"), state.sessions.mapNotNull { it.profile }.toSet())
                assertEquals(mapOf("forge" to 2, "chef" to 1), state.sessionsBotTotals)
                assertTrue(fixture.aggregateRequests.any { it.contains("profile=all") })
            }
        }

    @Test
    fun `unsupported aggregate falls back to one selected bot without an error`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.openBotSessions("chef")
                val state =
                    fixture.awaitChats { it.sessionsFallback && it.selectedBot == "profile:chef" && !it.sessionsLoading }

                assertEquals(null, state.operationError)
                assertEquals(listOf("chef"), state.chatBotGroups().map { it.profile })
            }
        }

    @Test
    fun `both aggregate and single-profile failures stay a load error`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.aggregate = Fixture.Aggregate.Fail
                fixture.sessionsFail = true
                fixture.start()
                val state = fixture.awaitChats { it.operationError != null && !it.sessionsLoading }

                assertTrue(state.operationError.orEmpty().isNotEmpty())
            }
        }

    @Test
    fun `loading more for one bot leaves every other bot's rows untouched`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.aggregate = Fixture.Aggregate.Ok
                fixture.start()
                fixture.awaitChats { state -> state.sessions.any { it.id == "c1" } }

                fixture.call { loadMoreBot("forge") }
                val state = fixture.awaitChats { it.sessions.any { row -> row.id == "f2" } }

                assertEquals(listOf("c1"), state.sessions.filter { it.profile == "chef" }.map { it.id })
                assertTrue(fixture.aggregateRequests.any { it.contains("profile=forge") })
            }
        }

    @Test
    fun `a dropped order is saved and orders every later load`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.aggregate = Fixture.Aggregate.Ok
                fixture.start()
                val state = fixture.awaitChats { it.sessions.size == 2 }
                var draft = ChatOrderDraft(state.chatBotGroups().map { it.profile })
                draft = (draft.click() as ChatOrderClick.Lifted).draft
                draft = draft.down()
                val dropped = draft.click() as ChatOrderClick.Dropped

                fixture.call { saveChatBotOrder(dropped.order) }
                val saved = fixture.awaitChats { it.prefs.chatBotOrder == dropped.order }

                assertEquals(listOf("chef", "default", "forge"), dropped.order)
                assertEquals(dropped.order, fixture.persistedPrefs().chatBotOrder)
                assertEquals(dropped.order, saved.chatBotGroups().map { it.profile })
            }
        }

    @Test
    fun `back from order mode keeps the saved order`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.aggregate = Fixture.Aggregate.Ok
                fixture.start()
                fixture.awaitChats { it.sessions.size == 2 }
                fixture.call { saveChatBotOrder(listOf("chef", "default")) }
                val saved =
                    fixture.awaitChats {
                        it.chatBotGroups().map { group -> group.profile } == listOf("chef", "default", "forge")
                    }

                var draft = ChatOrderDraft(saved.chatBotGroups().map { it.profile })
                draft = (draft.click() as ChatOrderClick.Lifted).draft
                draft = draft.down()
                assertEquals(listOf("default", "chef", "forge"), draft.order)

                // Back discards the draft and never calls save, so the persisted order is unchanged.
                assertEquals(listOf("chef", "default"), fixture.persistedPrefs().chatBotOrder)
                assertEquals(listOf("chef", "default", "forge"), saved.chatBotGroups().map { it.profile })
            }
        }

    @Test
    fun `expanding a bot persists through the controller`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.aggregate = Fixture.Aggregate.Ok
                fixture.start()
                fixture.awaitChats { it.sessions.size == 2 }

                // Unseen means collapsed, which is the default the list now starts from.
                assertTrue(
                    fixture
                        .awaitChats { true }
                        .chatBotGroups()
                        .first { it.profile == "forge" }
                        .collapsed,
                )

                fixture.call { toggleChatBot("forge") }
                val expanded = fixture.awaitChats { "forge" in it.prefs.chatExpandedBots }
                assertFalse(expanded.chatBotGroups().first { it.profile == "forge" }.collapsed)
                assertEquals(listOf("forge"), fixture.persistedPrefs().chatExpandedBots)

                fixture.call { toggleChatBot("forge") }
                val collapsed = fixture.awaitChats { "forge" !in it.prefs.chatExpandedBots }
                assertTrue(collapsed.chatBotGroups().first { it.profile == "forge" }.collapsed)
                assertEquals(emptyList(), fixture.persistedPrefs().chatExpandedBots)
            }
        }

    private class Fixture : AutoCloseable {
        enum class Aggregate { Unsupported, Ok, Fail }

        var aggregate = Aggregate.Unsupported
        var sessionsFail = false
        val aggregateRequests = CopyOnWriteArrayList<String>()
        val firstChefSubmit = CompletableDeferred<JsonObject>()
        val acceptedChef = CompletableDeferred<JsonObject>()
        val acceptedDefault = CompletableDeferred<JsonObject>()
        val chefResumes = CopyOnWriteArrayList<Pair<String, String?>>()
        val chefReads = CopyOnWriteArrayList<String?>()
        private val chefTip = AtomicReference("chef-main-tip")
        private val socket =
            TestWebSocketServer { ws, _ ->
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                val subscriptions = mutableMapOf<String, String?>()
                while (true) {
                    val frame = ws.awaitText() ?: break
                    val root = hermesJson.parseToJsonElement(frame).jsonObject
                    val id = root.getValue("id")
                    val params = root["params"]?.jsonObject
                    val method = root.getValue("method").jsonPrimitive.content
                    val result =
                        when (method) {
                            "session.list" -> {
                                val profile = params!!.getValue("profile").jsonPrimitive.content
                                """{"sessions":[${session(profile)}]}"""
                            }
                            "session.create" -> {
                                val owner = params?.get("profile")?.jsonPrimitive?.content ?: "default"
                                val session = "$owner-new"
                                subscriptions[session] = owner
                                """{"session_id":"$session"}"""
                            }

                            "session.resume" -> {
                                val session = params!!.getValue("session_id").jsonPrimitive.content
                                val scope = params["profile"]?.jsonPrimitive?.content
                                val runtime = "$session-runtime"
                                subscriptions[runtime] = scope ?: "default"
                                if (session.startsWith("chef-")) chefResumes += session to scope
                                buildJsonObject { put("session_id", runtime) }.toString()
                            }
                            "session.active_list" -> """{"sessions":[]}"""
                            "approval.pending" -> """{"approvals":[]}"""
                            "prompt.submit" -> {
                                val submitted = requireNotNull(params)
                                val session = submitted.getValue("session_id").jsonPrimitive.content
                                val chef = session.startsWith("chef-")
                                val scope = submitted["profile"]?.jsonPrimitive?.content
                                if (chef) firstChefSubmit.complete(submitted)
                                val expectedScope = if (chef) "chef" else null
                                val error =
                                    when {
                                        scope != expectedScope || subscriptions[session] != (scope ?: "default") -> "permission_denied"
                                        chef && session == "chef-main-tip-runtime" -> {
                                            chefTip.set("chef-next-tip")
                                            "session not found"
                                        }

                                        else -> null
                                    }
                                if (error == null) {
                                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"result":{"status":"accepted"}}""")
                                    (if (chef) acceptedChef else acceptedDefault).complete(submitted)
                                } else {
                                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"$error"}}""")
                                }
                                continue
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
                        request.respondJson(200, """{"profiles":[{"name":"default","is_default":true},{"name":"chef"}]}""")
                    path == "/api/profiles/sessions" -> {
                        val query = request.requestURI.query.orEmpty()
                        aggregateRequests += query
                        when (aggregate) {
                            Aggregate.Ok -> {
                                val parameters =
                                    query
                                        .split('&')
                                        .filter { it.contains('=') }
                                        .associate { it.substringBefore('=') to it.substringAfter('=') }
                                val perBot = parameters["profile"]?.takeIf { it != "all" }
                                val offset = parameters["offset"]?.toIntOrNull() ?: 0
                                val body =
                                    if (perBot == "forge" && offset > 0) {
                                        """{"sessions":[${chat("f2", "forge", "Second fence", 50)}],""" +
                                            """"total":2,"limit":100,"offset":$offset,"has_more":false,""" +
                                            """"profile_totals":{"forge":2,"chef":1}}"""
                                    } else {
                                        """{"sessions":[${chat("f1", "forge", "Fence", 40)},${chat("c1", "chef", "Dinner", 30)}],""" +
                                            """"total":2,"limit":100,"offset":0,"has_more":false,""" +
                                            """"profile_totals":{"forge":2,"chef":1}}"""
                                    }
                                request.respondJson(200, body)
                            }

                            Aggregate.Fail -> request.respondJson(503, "{}")
                            Aggregate.Unsupported -> request.respondJson(200, "{}")
                        }
                    }
                    path == "/api/sessions" -> {
                        if (sessionsFail) {
                            request.respondJson(503, "{}")
                        } else {
                            val rows =
                                when (profile) {
                                    "chef" -> session("chef")
                                    "default" -> session("default")
                                    else -> "${session("default")},${session("chef")}"
                                }
                            request.respondJson(200, """{"sessions":[$rows],"total":2,"has_more":false}""")
                        }
                    }
                    path.startsWith("/api/sessions/") -> {
                        val id = path.removePrefix("/api/sessions/").substringBefore('/')
                        val expected = if (id.startsWith("chef-")) "chef" else "default"
                        if (expected == "chef") chefReads += profile
                        if (profile != expected) {
                            request.respondJson(404, """{"error":"session belongs to another profile"}""")
                        } else if (path.endsWith("/latest-descendant")) {
                            val tip =
                                when {
                                    id.endsWith("-new") -> id
                                    expected == "chef" -> chefTip.get()
                                    else -> "default-main-tip"
                                }
                            request.respondJson(200, """{"session_id":"$tip"}""")
                        } else {
                            request.respondJson(200, """{"messages":[],"total":0,"has_older":false,"has_newer":false}""")
                        }
                    }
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
            ).also {
                it.save(
                    Profile(
                        endpoint = server.baseUrl,
                        token = "fixture",
                        botProfile = "profile:default",
                        selectedSessionId = "default-main",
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
        private val controller = AppController(store, CoroutineScope(SupervisorJob() + dispatcher), client)

        suspend fun start() {
            call { resume() }
            withTimeout(2_000) { controller.state.first { !it.connecting && it.bots.size == 2 } }
            awaitThread("default-main-tip")
        }

        suspend fun openBot(profile: String) {
            val opened = CompletableDeferred<Unit>()
            call { openBot("profile:$profile") { opened.complete(Unit) } }
            withTimeout(2_000) { opened.await() }
            awaitThread("$profile-main-tip")
        }

        suspend fun openBotSessions(profile: String) {
            call { openBotSessions("profile:$profile") }
            withTimeout(2_000) { controller.state.first { !it.sessionsLoading } }
        }

        suspend fun awaitBotSessions(profile: String) {
            withTimeout(2_000) {
                controller.state.first { state ->
                    state.selectedBot == "profile:$profile" &&
                        state.selectedSession == null &&
                        !state.sessionsLoading &&
                        state.sessions.size == 1 &&
                        state.sessions.first().profile == profile
                }
            }
        }

        suspend fun awaitChats(predicate: (AppState) -> Boolean): AppState = withTimeout(2_000) { controller.state.first(predicate) }

        fun persistedPrefs(): Prefs = requireNotNull(store.load()).prefs

        suspend fun call(action: AppController.() -> Unit) = withContext(dispatcher) { controller.action() }

        private suspend fun awaitThread(id: String) {
            withTimeout(2_000) {
                controller.state.first { it.selectedSession == id && !it.threadLoading && it.sessionErrors[id] == null }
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

private fun session(profile: String): String =
    """{"id":"$profile-main","title":"Bot Chat","profile":"$profile","message_count":1,"updated_at":100}"""

private fun chat(
    id: String,
    profile: String,
    title: String,
    at: Long,
): String = """{"id":"$id","title":"$title","profile":"$profile","message_count":2,"last_active":$at}"""
