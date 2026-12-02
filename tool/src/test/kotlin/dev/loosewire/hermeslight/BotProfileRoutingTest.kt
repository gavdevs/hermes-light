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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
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
                val submitted = withTimeout(2_000) { fixture.accepted.await() }
                assertEquals("Keep this with Chef", submitted.getValue("text").jsonPrimitive.content)
                assertEquals("chef-main-tip-runtime", submitted.getValue("session_id").jsonPrimitive.content)
                assertEquals(listOf("chef", "chef"), fixture.chefResumes.toList())
                assertEquals(2, fixture.chefSubmits.get())
                assertTrue(fixture.chefReads.isNotEmpty())
                assertTrue(fixture.chefReads.all { it == "chef" })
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

    private class Fixture : AutoCloseable {
        val accepted = CompletableDeferred<JsonObject>()
        val chefResumes = CopyOnWriteArrayList<String?>()
        val chefReads = CopyOnWriteArrayList<String?>()
        val chefSubmits = AtomicInteger()
        private val socket =
            TestWebSocketServer { ws, _ ->
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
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
                            "session.resume" -> {
                                val session = params!!.getValue("session_id").jsonPrimitive.content
                                if (session.startsWith("chef-")) chefResumes += params["profile"]?.jsonPrimitive?.content
                                buildJsonObject { put("session_id", "$session-runtime") }.toString()
                            }
                            "session.active_list" -> """{"sessions":[]}"""
                            "approval.pending" -> """{"approvals":[]}"""
                            "prompt.submit" -> {
                                val submitted = requireNotNull(params)
                                val session = submitted.getValue("session_id").jsonPrimitive.content
                                check(session == "chef-main-tip-runtime")
                                if (chefSubmits.incrementAndGet() == 1) {
                                    ws.sendText("""{"jsonrpc":"2.0","id":$id,"error":{"code":4001,"message":"session not found"}}""")
                                    continue
                                }
                                ws.sendText("""{"jsonrpc":"2.0","id":$id,"result":{"accepted":true}}""")
                                accepted.complete(submitted)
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
                    path == "/api/sessions" -> {
                        val rows =
                            when (profile) {
                                "chef" -> session("chef")
                                "default" -> session("default")
                                else -> "${session("default")},${session("chef")}"
                            }
                        request.respondJson(200, """{"sessions":[$rows],"total":2,"has_more":false}""")
                    }
                    path.startsWith("/api/sessions/") -> {
                        val id = path.removePrefix("/api/sessions/").substringBefore('/')
                        val expected = if (id.startsWith("chef-")) "chef" else "default"
                        if (expected == "chef") chefReads += profile
                        if (profile != expected) {
                            request.respondJson(404, """{"error":"session belongs to another profile"}""")
                        } else if (path.endsWith("/latest-descendant")) {
                            val tip = if (id.endsWith("-tip")) id else "$id-tip"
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
