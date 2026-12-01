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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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
    fun `return to Sessions also refreshes the active search rather than keeping its old order`() =
        runBlocking {
            val rows = AtomicReference(listOf(orderingRow("old", activity = 100), orderingRow("new", activity = 200)))
            Fixture(prefs = Prefs(), sessionRows = { rows.get() }).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                fixture.consumeStartup()
                fixture.call { searchSessions("Chat") }
                withTimeout(3_000) {
                    fixture.controller.state.first { it.sessionsSearch != null && !it.sessionsSearchLoading }
                }
                assertEquals(
                    listOf("new", "old"),
                    fixture.controller.state.value
                        .visibleSessions()
                        .map { it.id },
                )
                val before = fixture.sessionListQueries.size

                rows.set(listOf(orderingRow("old", activity = 300), orderingRow("new", activity = 200)))
                fixture.call { sessionsShown() }
                val refreshed =
                    withTimeout(3_000) {
                        fixture.controller.state.first {
                            !it.sessionsLoading && !it.sessionsSearchLoading && it.sessionsSearch != null &&
                                it.visibleSessions().map { row -> row.id } == listOf("old", "new")
                        }
                    }
                assertEquals("Chat", refreshed.sessionsQuery)
                assertEquals(before + 2, fixture.sessionListQueries.size)
                assertTrue(fixture.sessionListQueries.takeLast(2).all { it["offset"] == "0" })
            }
        }

    @Test
    fun `merged pages sort the whole history with pins first and fresh overlapping activity`() =
        runBlocking {
            Fixture(
                prefs = Prefs(),
                sessionPageSize = 2,
                sessionRows = {
                    listOf(
                        orderingRow("old", activity = 100),
                        orderingRow("tie-a", activity = 300),
                        orderingRow("pin-old", activity = 5, pinned = true),
                        orderingRow("new", activity = 400),
                        orderingRow("tie-z", activity = 300),
                        orderingRow("pin-new", activity = 50, pinned = true),
                        orderingRow("old", activity = 500),
                    )
                },
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                fixture.consumeStartup()
                fixture.awaitSessions("tie-a", "old")
                fixture.call { loadSessions() }
                fixture.awaitSessions("pin-old", "new", "tie-a", "old")
                fixture.call { loadSessions() }
                fixture.awaitSessions("pin-new", "pin-old", "new", "tie-z", "tie-a", "old")
                fixture.call { loadSessions() }
                val state = fixture.awaitSessions("pin-new", "pin-old", "old", "new", "tie-z", "tie-a")
                assertFalse(state.sessionsHaveMore)
                assertEquals(listOf("0", "2", "4", "6"), fixture.sessionListQueries.map { it["offset"] })
            }
        }

    @Test
    fun `absent activity falls back to start while present activity including zero wins`() =
        runBlocking {
            Fixture(
                prefs = Prefs(),
                sessionRows = {
                    listOf(
                        orderingRow("missing-a"),
                        orderingRow("zero", activity = 0, started = 1000),
                        orderingRow("activity", activity = 100, started = 900, legacyActivity = 999),
                        orderingRow("start", started = 200),
                        orderingRow("missing-z"),
                    )
                },
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                fixture.consumeStartup()
                val state = fixture.awaitSessions("start", "activity", "zero", "missing-z", "missing-a")
                assertEquals(200_000L, state.sessions.first().updatedAtEpochMs)
                assertEquals(100_000L, state.sessions[1].updatedAtEpochMs)
                assertEquals(0L, state.sessions[2].updatedAtEpochMs)
            }
        }

    @Test
    fun `refresh uses changed activity and keeps ties deterministic regardless of response order`() =
        runBlocking {
            val rows =
                AtomicReference(
                    listOf(
                        orderingRow("revived", activity = 100),
                        orderingRow("a", activity = 200),
                        orderingRow("z", activity = 200),
                    ),
                )
            Fixture(prefs = Prefs(), sessionRows = { rows.get() }).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                fixture.consumeStartup()
                fixture.awaitSessions("z", "a", "revived")
                val initial = withTimeout(3_000) { fixture.controller.state.first { !it.botsLoading && it.bots.size == 2 } }
                assertEquals(listOf("profile:default", "profile:chef"), initial.bots.map { it.id })

                rows.set(
                    listOf(
                        orderingRow("a", activity = 200),
                        orderingRow("revived", activity = 300),
                        orderingRow("z", activity = 200),
                    ),
                )
                fixture.call { loadSessions(reset = true) }
                val refreshed = fixture.awaitSessions("revived", "z", "a")
                assertEquals(initial.bots, refreshed.bots)
            }
        }

    @Test
    fun `returning from a thread triggers exactly one first page refresh`() =
        runBlocking {
            val rows = AtomicReference(listOf(orderingRow("old", activity = 100), orderingRow("new", activity = 200)))
            Fixture(prefs = Prefs(), sessionRows = { rows.get() }).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                fixture.consumeStartup()
                fixture.call { sessionsShown() }
                fixture.awaitSessions("new", "old")
                val before = fixture.sessionListQueries.size
                fixture.call {
                    openSession("old")
                    threadShown()
                }
                fixture.awaitSelected("old-tip")
                rows.set(listOf(orderingRow("old", activity = 300), orderingRow("new", activity = 200)))
                fixture.call {
                    threadHidden()
                    resume()
                    sessionsShown()
                }
                fixture.awaitSessions("old", "new")
                assertEquals(before + 1, fixture.sessionListQueries.size)
                assertEquals("0", fixture.sessionListQueries.last()["offset"])
            }
        }

    @Test
    fun `foreground on Sessions refreshes once through reconnect and reorders outside activity`() =
        runBlocking {
            val rows = AtomicReference(listOf(orderingRow("old", activity = 100), orderingRow("new", activity = 200)))
            Fixture(prefs = Prefs(), sessionRows = { rows.get() }, webSocketConnections = 2).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                fixture.consumeStartup()
                fixture.call { sessionsShown() }
                fixture.awaitSessions("new", "old")
                val before = fixture.sessionListQueries.size
                fixture.call { pause() }
                rows.set(listOf(orderingRow("old", activity = 300), orderingRow("new", activity = 200)))
                fixture.call {
                    resume()
                    sessionsShown()
                }
                fixture.awaitSessions("old", "new")
                assertEquals(before + 1, fixture.sessionListQueries.size)
                assertEquals("0", fixture.sessionListQueries.last()["offset"])
            }
        }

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
    fun `bot profile startup opens Bot Chat rather than the newest non-empty side chat`() =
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
                val state = fixture.awaitSelected("chef-old-tip")
                assertEquals("chef", state.connectionProfile)
                assertEquals(0, fixture.creates.get())
                val lookup = fixture.rpcParams("session.list").single()
                assertEquals("Bot Chat", lookup.getValue("title").jsonPrimitive.content)
                assertEquals("chef", lookup.getValue("profile").jsonPrimitive.content)
                assertEquals("true", lookup.getValue("include_hidden").jsonPrimitive.content)
                assertEquals("200", lookup.getValue("limit").jsonPrimitive.content)
                assertEquals(0, fixture.rpcCount("session.title", "session.set_hidden"))
                assertTrue(fixture.sessionListQueries.none { it["profile"] == "chef" || it["title"] == "Bot Chat" })
                assertTrue(fixture.sessionProfiles.any { it == "chef-old" to "chef" })
                assertTrue(fixture.sessionProfiles.none { it.first == "chef-new" || it.first == "chef-empty" })
                fixture.consumeStartup()
            }
        }

    @Test
    fun `bot profile startup creates a Bot Chat when only side chats exist`() =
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
                val created = fixture.createParams.single()
                assertEquals("Bot Chat", created.getValue("title").jsonPrimitive.content)
                assertEquals("chef", created.getValue("profile").jsonPrimitive.content)
                assertFalse(created.containsKey("hidden"))
                val titled = fixture.rpcParams("session.title").single()
                assertEquals("created-startup", titled.getValue("session_id").jsonPrimitive.content)
                assertEquals("Bot Chat", titled.getValue("title").jsonPrimitive.content)
                assertEquals("chef", titled.getValue("profile").jsonPrimitive.content)
                val hidden = fixture.rpcParams("session.set_hidden").single()
                assertEquals("created-startup", hidden.getValue("session_id").jsonPrimitive.content)
                assertEquals("true", hidden.getValue("hidden").jsonPrimitive.content)
                assertEquals("chef", hidden.getValue("profile").jsonPrimitive.content)
                assertEquals(
                    listOf("session.list", "session.create", "session.title", "session.set_hidden"),
                    fixture.rpcMethods.filter { it in BOT_SESSION_METHODS },
                )
                assertTrue(
                    fixture.events.indexOfFirst { it.startsWith("open:") } >
                        fixture.events.indexOf("rpc:session.set_hidden"),
                )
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
    fun `last used preference survives opening the global Sessions list`() =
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

                fixture.call { showSessions() }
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

    @Test
    fun `bot selection resolves fresh Bot Chat rows every time without pinning or recency lookup`() =
        runBlocking {
            Fixture(prefs = Prefs(), canonicalSession = AtomicReference("canonical-one")).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }
                for (id in listOf("canonical-one", "canonical-two")) {
                    fixture.canonicalSession.set(id)
                    val opened = CompletableDeferred<Unit>()
                    fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                    withTimeout(3_000) { opened.await() }
                    fixture.awaitSelected("$id-tip")
                }
                val lookups = fixture.rpcParams("session.list")
                assertEquals(2, lookups.size)
                lookups.forEach { lookup ->
                    assertEquals("Bot Chat", lookup.getValue("title").jsonPrimitive.content)
                    assertEquals("chef", lookup.getValue("profile").jsonPrimitive.content)
                    assertEquals("true", lookup.getValue("include_hidden").jsonPrimitive.content)
                    assertEquals("200", lookup.getValue("limit").jsonPrimitive.content)
                }
                assertEquals(0, fixture.creates.get())
                assertEquals(0, fixture.rpcCount("session.title", "session.set_hidden"))
                assertTrue(fixture.sessionListQueries.none { it["profile"] == "chef" || it["title"] == "Bot Chat" })
                assertTrue(fixture.sessionProfiles.none { it.first == "chef-new" })
            }
        }

    @Test
    fun `pending bot resolution leaves the previous real thread untouched and never navigates`() =
        runBlocking {
            val listGate = CountDownLatch(1)
            Fixture(
                prefs = Prefs(),
                canonicalSession = AtomicReference("stored-chef"),
                listGate = listGate,
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call {
                    startupShown()
                    openSession("previous")
                }
                val previous = fixture.awaitSelected("previous-tip")
                val opened = CompletableDeferred<Unit>()
                fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                fixture.awaitRpc("session.list")
                try {
                    val pending = fixture.controller.state.value
                    assertEquals("profile:chef", pending.openingBot)
                    assertEquals(previous.selectedSession, pending.selectedSession)
                    assertEquals(previous.selectedBot, pending.selectedBot)
                    assertEquals(previous.connectionProfile, pending.connectionProfile)
                    assertEquals(previous.prefs.lastSessionId, pending.prefs.lastSessionId)
                    assertFalse(opened.isCompleted)
                    assertTrue(fixture.sessionProfiles.none { it.second == "chef" })
                } finally {
                    listGate.countDown()
                }
                withTimeout(3_000) { opened.await() }
                val state = fixture.awaitSelected("stored-chef-tip")
                assertEquals("chef", state.connectionProfile)
                assertEquals(0, fixture.creates.get())
                assertTrue(fixture.rpcParams("session.resume").any { it["session_id"]?.jsonPrimitive?.content == "stored-chef-tip" })
            }
        }

    @Test
    fun `bot selection prefers the stored session id on a Bot Chat row`() =
        runBlocking {
            Fixture(
                prefs = Prefs(),
                sessionRows = {
                    listOf(
                        sessionRow(
                            id = "runtime-chat",
                            profile = "chef",
                            messageCount = 2,
                            updatedAt = 999,
                            title = "Bot Chat",
                            storedSessionId = "stored-chat",
                        ),
                    )
                },
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }
                val opened = CompletableDeferred<Unit>()
                fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                withTimeout(3_000) { opened.await() }
                val state = fixture.awaitSelected("stored-chat-tip")
                assertEquals("chef", state.connectionProfile)
                assertEquals(0, fixture.creates.get())
                assertTrue(fixture.sessionProfiles.none { it.first == "runtime-chat" })
                assertTrue(fixture.sessionProfiles.any { it == "stored-chat" to "chef" })
            }
        }

    @Test
    fun `bot creation prefers the created stored id and follows a newer title hint`() =
        runBlocking {
            Fixture(
                prefs = Prefs(),
                createdSessionId = "provisional-chat",
                createdStoredSessionId = "stored-chat",
                titleSessionKey = "stored-title-chat",
                sessionRows = { profile ->
                    if (profile == "chef") {
                        listOf(sessionRow("chef-side", "chef", 4, 999))
                    } else {
                        defaultSessionRows(profile)
                    }
                },
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }
                val opened = CompletableDeferred<Unit>()
                fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                withTimeout(3_000) { opened.await() }
                val state = fixture.awaitSelected("stored-title-chat-tip")
                assertEquals("chef", state.connectionProfile)
                val created = fixture.createParams.single()
                assertEquals("Bot Chat", created.getValue("title").jsonPrimitive.content)
                assertEquals("chef", created.getValue("profile").jsonPrimitive.content)
                val titled = fixture.rpcParams("session.title").single()
                assertEquals("stored-chat", titled.getValue("session_id").jsonPrimitive.content)
                val hidden = fixture.rpcParams("session.set_hidden").single()
                assertEquals("stored-title-chat", hidden.getValue("session_id").jsonPrimitive.content)
                assertEquals("true", hidden.getValue("hidden").jsonPrimitive.content)
                assertTrue(fixture.sessionProfiles.none { it.first == "chef-side" })
            }
        }

    @Test
    fun `selecting a bot without Bot Chat creates it on that profile then opens it`() =
        runBlocking {
            val hideGate = CountDownLatch(1)
            Fixture(
                prefs = Prefs(),
                sessionRows = { listOf(sessionRow("newest-side-chat", "chef", 20, 999)) },
                hideGate = hideGate,
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }
                val opened = CompletableDeferred<Unit>()
                fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                fixture.awaitRpc("session.set_hidden")
                try {
                    val pending = fixture.controller.state.value
                    assertEquals("profile:chef", pending.openingBot)
                    assertNull(pending.selectedSession)
                    assertNull(pending.selectedBot)
                    assertFalse(opened.isCompleted)
                    assertTrue(fixture.events.none { it.startsWith("open:") })
                } finally {
                    hideGate.countDown()
                }
                withTimeout(3_000) { opened.await() }
                val state = fixture.awaitSelected("created-startup-tip")
                assertEquals("chef", state.connectionProfile)
                val created = fixture.createParams.single()
                assertEquals("Bot Chat", created.getValue("title").jsonPrimitive.content)
                assertEquals("chef", created.getValue("profile").jsonPrimitive.content)
                assertFalse(created.containsKey("hidden"))
                val hidden = fixture.rpcParams("session.set_hidden").single()
                assertEquals("created-startup", hidden.getValue("session_id").jsonPrimitive.content)
                assertEquals("true", hidden.getValue("hidden").jsonPrimitive.content)
                assertTrue(fixture.sessionProfiles.none { it.first == "newest-side-chat" })
                assertEquals(
                    listOf("session.list", "session.create", "session.title", "session.set_hidden"),
                    fixture.rpcMethods.filter { it in BOT_SESSION_METHODS },
                )
                assertTrue(fixture.events.indexOf("rpc:session.set_hidden") < fixture.events.indexOfFirst { it.startsWith("open:") })
            }
        }

    @Test
    fun `bot creation confirms hiding even when the dashboard already hid it`() =
        runBlocking {
            Fixture(
                prefs = Prefs(),
                createdHidden = true,
                sessionRows = { profile ->
                    if (profile == "chef") {
                        listOf(sessionRow("chef-side", "chef", 4, 999))
                    } else {
                        defaultSessionRows(profile)
                    }
                },
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }
                val opened = CompletableDeferred<Unit>()
                fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                withTimeout(3_000) { opened.await() }
                fixture.awaitSelected("created-startup-tip")
                assertEquals(1, fixture.rpcCount("session.create"))
                assertEquals(1, fixture.rpcCount("session.title"))
                assertEquals(1, fixture.rpcCount("session.set_hidden"))
            }
        }

    @Test
    fun `double tapping a bot while Bot Chat creation is pending mints one session`() =
        runBlocking {
            val createGate = CountDownLatch(1)
            Fixture(
                prefs = Prefs(),
                sessionRows = { profile ->
                    if (profile == "chef") emptyList() else defaultSessionRows(profile)
                },
                createGate = createGate,
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }

                fixture.call { openBot("profile:chef") {} }
                fixture.awaitRpc("session.create")
                fixture.call { openBot("profile:chef") {} }
                val pending = fixture.controller.state.value
                assertEquals("profile:chef", pending.openingBot)
                assertNull(pending.selectedSession)
                assertNull(pending.selectedBot)
                assertTrue(fixture.events.none { it.startsWith("open:") })
                createGate.countDown()

                val state = fixture.awaitSelected("created-startup-tip")
                assertEquals("chef", state.connectionProfile)
                assertEquals(1, fixture.creates.get())
                assertEquals(1, fixture.rpcCount("session.list"))
                assertEquals(1, fixture.rpcCount("session.create"))
                assertEquals(1, fixture.rpcCount("session.title"))
                assertEquals(1, fixture.rpcCount("session.set_hidden"))
            }
        }

    @Test
    fun `failing bot creation names the error without a draft and a retry opens the chat`() =
        runBlocking {
            Fixture(
                prefs = Prefs(),
                failCreate = AtomicBoolean(true),
                sessionRows = { profile ->
                    if (profile == "chef") {
                        listOf(sessionRow("chef-side", "chef", 4, 999))
                    } else {
                        defaultSessionRows(profile)
                    }
                },
            ).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }

                fixture.call { openBot("profile:chef") {} }
                val failed =
                    withTimeout(3_000) {
                        fixture.controller.state.first {
                            it.openingBot == null && it.botErrors.containsKey("profile:chef")
                        }
                    }
                assertTrue(failed.botErrors.getValue("profile:chef").contains("session.create"))
                assertTrue(failed.botErrors.getValue("profile:chef").startsWith("could not create this bot's chat"))
                assertTrue(failed.operationError.orEmpty().contains("session.create"))
                assertNull(failed.selectedSession)
                assertNull(failed.selectedBot)
                assertNull(failed.connectionProfile)
                assertTrue(fixture.events.none { it.startsWith("open:") })
                assertEquals(1, fixture.creates.get())

                fixture.failCreate.set(false)
                val opened = CompletableDeferred<Unit>()
                fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                withTimeout(3_000) { opened.await() }
                val state = fixture.awaitSelected("created-startup-tip")
                assertEquals("chef", state.connectionProfile)
                assertEquals(2, fixture.creates.get())
            }
        }

    @Test
    fun `failing bot resolution names the row error and never creates or navigates`() =
        runBlocking {
            Fixture(prefs = Prefs(), failList = true).use { fixture ->
                fixture.start()
                fixture.awaitSettledStartup(Route.Sessions)
                withTimeout(3_000) { fixture.controller.state.first { it.bots.size == 2 && !it.botsLoading } }
                fixture.call { startupShown() }
                val opened = CompletableDeferred<Unit>()
                fixture.call { openBot("profile:chef") { opened.complete(Unit) } }
                val failed =
                    withTimeout(3_000) {
                        fixture.controller.state.first { it.openingBot == null && it.botErrors.containsKey("profile:chef") }
                    }
                assertTrue(failed.botErrors.getValue("profile:chef").startsWith("could not resolve this bot's chat"))
                assertNull(failed.selectedSession)
                assertNull(failed.selectedBot)
                assertNull(failed.connectionProfile)
                assertFalse(opened.isCompleted)
                assertEquals(0, fixture.creates.get())
                assertTrue(fixture.events.none { it.startsWith("open:") })
            }
        }

    private class Fixture(
        prefs: Prefs,
        legacySelectedSessionId: String? = null,
        legacyBotProfile: String? = null,
        private val createdSessionId: String = "created-startup",
        private val createdStoredSessionId: String? = createdSessionId,
        private val createdHidden: Boolean = false,
        private val titleSessionKey: String? = null,
        private val sessionRows: (String?) -> List<String> = ::defaultSessionRows,
        private val sessionPageSize: Int = 25,
        private val sessionStatus: (String) -> Int = { 200 },
        webSocketConnections: Int = 1,
        val canonicalSession: AtomicReference<String?> = AtomicReference(null),
        val failCreate: AtomicBoolean = AtomicBoolean(false),
        private val createGate: CountDownLatch? = null,
        private val listGate: CountDownLatch? = null,
        private val hideGate: CountDownLatch? = null,
        private val failList: Boolean = false,
    ) : AutoCloseable {
        private data class RpcCall(
            val method: String,
            val params: JsonObject?,
        )

        val creates = AtomicInteger()
        val sessionDetailProfiles = CopyOnWriteArrayList<Pair<String, String?>>()
        val sessionProfiles = CopyOnWriteArrayList<Pair<String, String?>>()
        val sessionListQueries = CopyOnWriteArrayList<Map<String, String>>()
        val createParams = CopyOnWriteArrayList<JsonObject>()
        private val rpcCalls = CopyOnWriteArrayList<RpcCall>()
        val events = CopyOnWriteArrayList<String>()
        private val secondConnection = CompletableDeferred<Unit>()

        val rpcMethods: List<String>
            get() = rpcCalls.map { it.method }

        fun rpcParams(method: String): List<JsonObject> = rpcCalls.filter { it.method == method }.mapNotNull { it.params }

        fun rpcCount(vararg methods: String): Int = rpcCalls.count { it.method in methods }

        suspend fun awaitRpc(method: String) =
            withTimeout(3_000) {
                while (rpcCalls.none { it.method == method }) delay(1)
            }

        private val socket =
            TestWebSocketServer(connections = webSocketConnections) { ws, index ->
                if (index >= 2) secondConnection.complete(Unit)
                ws.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
                while (true) {
                    val frame = ws.awaitText() ?: break
                    val root = hermesJson.parseToJsonElement(frame).jsonObject
                    val id = root.getValue("id")
                    val params = root["params"]?.jsonObject
                    val method = root.getValue("method").jsonPrimitive.content
                    rpcCalls += RpcCall(method, params)
                    events += "rpc:$method"
                    val profile = params?.get("profile")?.jsonPrimitive?.content
                    val result =
                        when (method) {
                            "session.list" -> {
                                listGate?.await(5, TimeUnit.SECONDS)
                                if (failList) {
                                    null
                                } else {
                                    val rows =
                                        canonicalSession.get()?.let { sessionId ->
                                            listOf(sessionRow(sessionId, profile ?: "chef", 0, 0, title = "Bot Chat"))
                                        } ?: sessionRows(profile)
                                    """{"sessions":[${rows.joinToString(",")}]}"""
                                }
                            }
                            "session.create" -> {
                                creates.incrementAndGet()
                                createParams += requireNotNull(params)
                                createGate?.await(5, TimeUnit.SECONDS)
                                if (failCreate.get()) {
                                    null
                                } else {
                                    val stored =
                                        createdStoredSessionId?.let { ",\"stored_session_id\":\"$it\"" } ?: ""
                                    """{"session_id":"$createdSessionId","hidden":$createdHidden$stored}"""
                                }
                            }
                            "session.title" -> {
                                val key =
                                    titleSessionKey
                                        ?: params?.get("session_id")?.jsonPrimitive?.content
                                val keyFields =
                                    key?.let { "\"session_key\":\"$it\",\"stored_session_id\":\"$it\"," } ?: ""
                                """{$keyFields"title":"Bot Chat"}"""
                            }
                            "session.set_hidden" -> {
                                hideGate?.await(5, TimeUnit.SECONDS)
                                val session =
                                    params
                                        ?.get("session_id")
                                        ?.jsonPrimitive
                                        ?.content
                                        .orEmpty()
                                val hidden = params?.get("hidden")?.jsonPrimitive?.content == "true"
                                """{"hidden":$hidden,"session_key":"$session"}"""
                            }
                            "session.resume" -> {
                                val session = params!!.getValue("session_id").jsonPrimitive.content
                                """{"session_id":"$session-runtime"}"""
                            }
                            "session.active_list" -> """{"sessions":[]}"""
                            "approval.pending" -> """{"approvals":[]}"""
                            else -> "{}"
                        }
                    if (result == null) {
                        ws.sendText(
                            """{"jsonrpc":"2.0","id":$id,"error":{"code":-32603,"message":"$method rejected"}}""",
                        )
                    } else {
                        ws.sendText("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
                    }
                }
            }

        private val server =
            TestHttpServer { request ->
                val path = request.requestURI.path
                val query = queryParameters(request.requestURI)
                val profile = query["profile"]
                when {
                    path == "/api/status" -> request.respondJson(200, """{"auth_required":false}""")
                    path == "/" -> request.respondHtml(200, "<html></html>")
                    path == "/api/profiles" ->
                        request.respondJson(
                            200,
                            """{"profiles":[{"name":"default","is_default":true},{"name":"chef"}]}""",
                        )
                    path == "/api/sessions" || path == "/api/sessions/search" -> {
                        sessionListQueries += query
                        val all = sessionRows(profile)
                        val offset = query["offset"]?.toInt() ?: 0
                        val limit = minOf(query["limit"]?.toInt() ?: 25, sessionPageSize)
                        val rows = all.drop(offset).take(limit)
                        val hasMore = offset + rows.size < all.size
                        request.respondJson(
                            200,
                            """{"sessions":[${rows.joinToString(",")}],"total":${all.size},"has_more":$hasMore}""",
                        )
                    }
                    path.startsWith("/api/sessions/") -> {
                        val id = path.removePrefix("/api/sessions/").substringBefore('/')
                        if (!path.endsWith("/messages")) events += "open:$id"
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

        suspend fun awaitSessions(vararg ids: String): AppState =
            withTimeout(3_000) {
                controller.state.first { !it.connecting && !it.sessionsLoading && it.sessions.map { row -> row.id } == ids.toList() }
            }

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

private val BOT_SESSION_METHODS = setOf("session.list", "session.create", "session.title", "session.set_hidden")

private fun defaultSessionRows(profile: String?): List<String> =
    when (profile) {
        "chef" ->
            listOf(
                sessionRow("chef-old", "chef", 0, 200, title = "Bot Chat"),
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
    title: String = profile,
    storedSessionId: String? = null,
): String {
    val stored = storedSessionId?.let { ",\"stored_session_id\":\"$it\"" } ?: ""
    return """{"id":"$id","title":"$title","profile":"$profile","message_count":$messageCount,"last_active":$updatedAt$stored}"""
}

private fun orderingRow(
    id: String,
    activity: Long? = null,
    started: Long? = null,
    pinned: Boolean = false,
    legacyActivity: Long? = null,
): String {
    val fields =
        listOfNotNull(
            activity?.let { "\"last_activity_at\":$it" },
            started?.let { "\"started_at\":$it" },
            legacyActivity?.let { "\"last_active\":$it" },
        )
    val timestamps = if (fields.isEmpty()) "" else "," + fields.joinToString(",")
    return """{"id":"$id","title":"Chat $id","pinned":$pinned$timestamps}"""
}
