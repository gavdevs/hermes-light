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
import dev.loosewire.hermeslight.net.queryParameters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StartupRoutingTest {
    @Test
    fun `new session startup creates once and routes to the thread`() =
        runBlocking {
            Fixture(
                prefs = Prefs(startupDestination = StartupMode.NewSession.value),
                legacySelectedSessionId = "legacy-main",
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Thread)
                val state = fixture.awaitSelected("created-startup-tip")
                assertEquals(1, fixture.creates.get())
                assertEquals("created-startup-tip", state.selectedSession)
                assertNull(state.connectionProfile)
                fixture.consumeStartup()
            }
        }

    @Test
    fun `bot profile startup opens the newest non-empty session for the chosen bot`() =
        runBlocking {
            Fixture(
                prefs =
                    Prefs(
                        startupDestination = StartupMode.BotProfileSession.value,
                        startupBotProfile = "chef",
                    ),
                legacySelectedSessionId = "legacy-main",
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Thread)
                val state = fixture.awaitSelected("chef-new-tip")
                assertEquals("chef", state.connectionProfile)
                assertEquals(0, fixture.creates.get())
                assertTrue("chef" in fixture.sessionListProfiles)
                assertTrue(fixture.sessionProfiles.any { it == "chef-new" to "chef" })
                assertTrue(fixture.sessionProfiles.none { it.first == "chef-empty" })
                fixture.consumeStartup()
            }
        }

    @Test
    fun `bot profile startup creates a session when the bot has no non-empty sessions`() =
        runBlocking {
            Fixture(
                prefs =
                    Prefs(
                        startupDestination = StartupMode.BotProfileSession.value,
                        startupBotProfile = "chef",
                    ),
                sessionRows = { profile ->
                    if (profile == "chef") {
                        listOf(sessionRow("chef-empty", "chef", 0, 900))
                    } else {
                        defaultSessionRows(profile)
                    }
                },
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Thread)
                val state = fixture.awaitSelected("created-startup-tip")
                assertEquals(1, fixture.creates.get())
                assertEquals("chef", state.connectionProfile)
                fixture.consumeStartup()
            }
        }

    @Test
    fun `last used startup opens the remembered session and profile`() =
        runBlocking {
            Fixture(
                prefs =
                    Prefs(
                        startupDestination = StartupMode.LastUsedSession.value,
                        lastSessionId = "saved-session",
                        lastSessionProfile = "chef",
                    ),
                legacySelectedSessionId = "legacy-main",
                legacyBotProfile = "profile:default",
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Thread)
                val state = fixture.awaitSelected("saved-session-tip")
                assertEquals("chef", state.connectionProfile)
                assertTrue(fixture.sessionDetailProfiles.any { it == "saved-session" to "chef" })
                assertTrue(fixture.sessionProfiles.any { it == "saved-session" to "chef" })
                assertEquals(0, fixture.creates.get())
                fixture.consumeStartup()
            }
        }

    @Test
    fun `last used startup falls back to the legacy profile selection`() =
        runBlocking {
            Fixture(
                prefs = Prefs(startupDestination = StartupMode.LastUsedSession.value),
                legacySelectedSessionId = "legacy-main",
                legacyBotProfile = "profile:chef",
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Thread)
                val state = fixture.awaitSelected("legacy-main-tip")
                assertEquals("chef", state.connectionProfile)
                assertTrue(
                    fixture.sessionDetailProfiles.any {
                        (it.first == "legacy-main" || it.first == "legacy-main-tip") && it.second == "chef"
                    },
                )
                assertEquals(0, fixture.creates.get())
                fixture.consumeStartup()
            }
        }

    @Test
    fun `last used preference survives bot browsing that clears the selected session`() =
        runBlocking {
            Fixture(
                prefs =
                    Prefs(
                        startupDestination = StartupMode.LastUsedSession.value,
                        lastSessionId = "saved-session",
                        lastSessionProfile = "chef",
                    ),
                webSocketConnections = 2,
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Thread)
                fixture.consumeStartup()
                fixture.awaitSelected("saved-session-tip")

                fixture.call { showBotSessions("profile:default") }
                withTimeout(3_000) {
                    while (true) {
                        val saved = fixture.recreatedProfile()
                        if (saved?.selectedSessionId == null && saved?.prefs?.lastSessionId == "saved-session-tip") break
                        delay(10)
                    }
                }
                val stored = fixture.recreatedPrefs()
                assertEquals("saved-session-tip", stored?.lastSessionId)
                assertEquals("chef", stored?.lastSessionProfile)

                fixture.restart()
                fixture.awaitStartup(Route.Thread)
                val state = fixture.awaitSelected("saved-session-tip")
                assertEquals("chef", state.connectionProfile)
                assertEquals(0, fixture.creates.get())
                fixture.consumeStartup()
            }
        }

    @Test
    fun `last used server failure stays visible on the sessions list`() =
        runBlocking {
            Fixture(
                prefs =
                    Prefs(
                        startupDestination = StartupMode.LastUsedSession.value,
                        lastSessionId = "saved-session",
                        lastSessionProfile = "chef",
                    ),
                sessionStatus = { id -> if (id == "saved-session") 500 else 200 },
            ).use { fixture ->
                fixture.start()
                val state = fixture.awaitSettledStartup(Route.Sessions)
                assertNotNull(state.operationError)
                assertEquals(0, fixture.creates.get())
                fixture.consumeStartup()
            }
        }

    @Test
    fun `sessions list startup routes to sessions without opening or creating`() =
        runBlocking {
            Fixture(prefs = Prefs(), legacySelectedSessionId = "legacy-main").use { fixture ->
                fixture.start()
                val state = fixture.awaitStartup(Route.Sessions)
                assertEquals(Prefs(), state.prefs)
                assertEquals(0, fixture.creates.get())
                assertTrue(fixture.sessionDetailProfiles.none { it.first == "legacy-main" })
                fixture.consumeStartup()
            }
        }

    @Test
    fun `missing last used session falls back to the sessions list`() =
        runBlocking {
            Fixture(
                prefs =
                    Prefs(
                        startupDestination = StartupMode.LastUsedSession.value,
                        lastSessionId = "missing-session",
                    ),
                sessionStatus = { id -> if (id == "missing-session") 404 else 200 },
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Sessions)
                assertNull(fixture.controller.state.value.operationError)
                assertEquals(0, fixture.creates.get())
                assertTrue(fixture.sessionProfiles.none { it.first == "missing-session" })
                fixture.consumeStartup()
            }
        }

    @Test
    fun `unknown startup preference resolves to the sessions list`() =
        runBlocking {
            Fixture(
                prefs = Prefs(startupDestination = "future_startup_destination"),
                legacySelectedSessionId = "legacy-main",
            ).use { fixture ->
                fixture.start()
                val state = fixture.awaitStartup(Route.Sessions)
                assertEquals("future_startup_destination", state.prefs.startupDestination)
                assertEquals(StartupMode.SessionsList, state.prefs.startupMode)
                assertEquals(0, fixture.creates.get())
                fixture.consumeStartup()
            }
        }

    @Test
    fun `pause and resume never recreate a startup session`() =
        runBlocking {
            Fixture(
                prefs = Prefs(startupDestination = StartupMode.NewSession.value),
                webSocketConnections = 2,
            ).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Thread)
                fixture.consumeStartup()
                fixture.awaitSelected("created-startup-tip")
                assertEquals(1, fixture.creates.get())

                fixture.call { pause() }
                fixture.call { resume() }
                fixture.awaitReconnected()
                withTimeout(3_000) {
                    fixture.controller.state.first { !it.connecting && it.status == "connected" }
                }
                fixture.awaitSelected("created-startup-tip")
                assertEquals(1, fixture.creates.get())
                assertNull(fixture.controller.state.value.startupRoute)
            }
        }

    @Test
    fun `set startup persists the preference through store recreation`() =
        runBlocking {
            Fixture(prefs = Prefs()).use { fixture ->
                fixture.start()
                fixture.awaitStartup(Route.Sessions)
                fixture.consumeStartup()

                fixture.call { setStartup(StartupMode.NewSession) }
                assertEquals(StartupMode.NewSession, fixture.controller.state.value.prefs.startupMode)
                withTimeout(3_000) {
                    while (fixture.recreatedPrefs()?.startupDestination != StartupMode.NewSession.value) delay(10)
                }
                val reloaded = requireNotNull(fixture.recreatedPrefs())
                assertEquals(StartupMode.NewSession.value, reloaded.startupDestination)
                assertNull(reloaded.startupBotProfile)
                assertEquals(StartupMode.NewSession, reloaded.startupMode)
            }
        }

    private class Fixture(
        prefs: Prefs,
        legacySelectedSessionId: String? = null,
        legacyBotProfile: String? = null,
        private val createdSessionId: String = "created-startup",
        private val sessionRows: (String?) -> List<String> = ::defaultSessionRows,
        private val sessionStatus: (String) -> Int = { 200 },
        webSocketConnections: Int = 1,
    ) : AutoCloseable {
        val creates = AtomicInteger()
        val sessionListProfiles = CopyOnWriteArrayList<String?>()
        val sessionDetailProfiles = CopyOnWriteArrayList<Pair<String, String?>>()
        val sessionProfiles = CopyOnWriteArrayList<Pair<String, String?>>()
        private val secondConnection = CompletableDeferred<Unit>()

        private val socket =
            TestWebSocketServer(connections = webSocketConnections) { ws, index ->
                if (index >= 2) secondConnection.complete(Unit)
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                while (true) {
                    val frame = ws.awaitText() ?: break
                    val root = hermesJson.parseToJsonElement(frame).jsonObject
                    val id = root.getValue("id")
                    val params = root["params"]?.jsonObject
                    val result =
                        when (root.getValue("method").jsonPrimitive.content) {
                            "session.create" -> {
                                creates.incrementAndGet()
                                """{"session_id":"$createdSessionId"}"""
                            }
                            "session.resume" -> {
                                val session = params!!.getValue("session_id").jsonPrimitive.content
                                """{"session_id":"$session-runtime"}"""
                            }
                            "session.active_list" -> """{"sessions":[]}"""
                            "approval.pending" -> """{"approvals":[]}"""
                            else -> "{}"
                        }
                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
                }
            }

        private val server =
            TestHttpServer { request ->
                val path = request.requestURI.path
                val profile = queryParameters(request.requestURI)["profile"]
                when {
                    path == "/api/status" -> request.respondJson(200, """{"auth_required":false}""")
                    path == "/" -> request.respondHtml(200, "<html></html>")
                    path == "/api/profiles" ->
                        request.respondJson(
                            200,
                            """{"profiles":[{"name":"default","is_default":true},{"name":"chef"}]}""",
                        )
                    path == "/api/sessions" -> {
                        sessionListProfiles += profile
                        val rows = sessionRows(profile)
                        request.respondJson(
                            200,
                            """{"sessions":[${rows.joinToString(",")}],"total":${rows.size},"has_more":false}""",
                        )
                    }
                    path.startsWith("/api/sessions/") -> {
                        val id = path.removePrefix("/api/sessions/").substringBefore('/')
                        val status = sessionStatus(id)
                        if (status != 200) {
                            request.respondJson(status, """{"error":"session request failed"}""")
                        } else if (path.endsWith("/latest-descendant")) {
                            val tip = if (id.endsWith("-tip")) id else "$id-tip"
                            request.respondJson(200, """{"session_id":"$tip"}""")
                        } else if (path.endsWith("/messages")) {
                            sessionProfiles += id to profile
                            request.respondJson(200, EMPTY_MESSAGES)
                        } else {
                            sessionDetailProfiles += id to profile
                            request.respondJson(200, """{"session_id":"$id"}""")
                        }
                    }
                    else -> request.respondJson(200, "{}")
                }
            }

        private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        private val blob = AtomicReference<ByteArray?>()
        private val storage =
            object : ProfileStorage {
                override fun read(): ByteArray? = blob.get()?.copyOf()

                override fun write(bytes: ByteArray) {
                    blob.set(bytes.copyOf())
                }

                override fun clear() {
                    blob.set(null)
                }
            }
        private val cipher =
            object : SecretCipher {
                override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()

                override fun decrypt(encrypted: ByteArray): ByteArray = encrypted.copyOf()
            }
        private val store = ProfileStore(storage, cipher)

        private fun buildClient(): OkHttpClient =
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

        private var client = buildClient()
        var controller = AppController(store, CoroutineScope(SupervisorJob() + dispatcher), client)

        init {
            store.save(
                Profile(
                    endpoint = server.baseUrl,
                    token = "fixture",
                    botProfile = legacyBotProfile,
                    selectedSessionId = legacySelectedSessionId,
                    prefs = prefs,
                ),
            )
        }

        suspend fun start() = call { resume() }

        suspend fun awaitStartup(route: Route): AppState =
            withTimeout(3_000) {
                controller.state.first { it.startupRoute == route }
            }

        suspend fun awaitSettledStartup(route: Route): AppState =
            withTimeout(3_000) {
                controller.state.first { it.startupRoute == route && !it.connecting }
            }

        suspend fun awaitSelected(id: String): AppState =
            withTimeout(3_000) {
                controller.state.first { it.selectedSession == id && !it.threadLoading }
            }

        suspend fun awaitReconnected() = withTimeout(3_000) { secondConnection.await() }

        suspend fun restart() {
            awaitIdle()
            call { controller.close() }
            client = buildClient()
            controller = AppController(store, CoroutineScope(SupervisorJob() + dispatcher), client)
            call { resume() }
        }

        suspend fun consumeStartup() {
            awaitIdle()
            call { startupShown() }
            assertNull(controller.state.value.startupRoute)
            assertFalse(controller.state.value.startupLoading)
        }

        fun recreatedProfile(): Profile? = ProfileStore(storage, cipher).load()

        fun recreatedPrefs(): Prefs? = recreatedProfile()?.prefs

        suspend fun call(action: AppController.() -> Unit) = withContext(dispatcher) { controller.action() }

        /** Finish initial background reads before a test deliberately disconnects its client. */
        private suspend fun awaitIdle() {
            withTimeout(3_000) {
                while (true) {
                    val idle =
                        withContext(dispatcher) {
                            val state = controller.state.value
                            !state.connecting && !state.sessionsLoading && !state.botsLoading &&
                                !state.threadLoading && !state.modelSelector.loading &&
                                client.dispatcher.runningCallsCount() == 0 && client.dispatcher.queuedCallsCount() == 0
                        }
                    if (idle) return@withTimeout
                    delay(1)
                }
            }
        }

        override fun close() {
            runBlocking {
                awaitIdle()
                call { close() }
            }
            socket.close()
            server.close()
            dispatcher.close()
        }
    }
}

private const val EMPTY_MESSAGES = """{"messages":[],"total":0,"has_older":false,"has_newer":false}"""

private fun defaultSessionRows(profile: String?): List<String> =
    when (profile) {
        "chef" ->
            listOf(
                sessionRow("chef-old", "chef", 4, 200),
                sessionRow("chef-empty", "chef", 0, 900),
                sessionRow("chef-new", "chef", 2, 700),
            )
        "default" -> listOf(sessionRow("default-main", "default", 3, 100))
        else ->
            listOf(
                sessionRow("default-main", "default", 3, 100),
                sessionRow("chef-new", "chef", 2, 700),
            )
    }

private fun sessionRow(
    id: String,
    profile: String,
    messageCount: Int,
    updatedAt: Long,
): String = """{"id":"$id","title":"$profile","profile":"$profile","message_count":$messageCount,"last_active":$updatedAt}"""
