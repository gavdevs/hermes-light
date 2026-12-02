package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayRpcException
import dev.loosewire.hermeslight.net.RpcFailureKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TITLE = "Bot Chat"
private const val LIST_LIMIT = 200

class BotSessionsTest {
    @Test
    fun `list resolves the stored id with the exact bounded canonical query`() =
        botTest {
            Fixture { method, _ ->
                when (method) {
                    "session.list" ->
                        sessionList(
                            row(id = "wrong-profile", profile = "other"),
                            row(id = "wrong-title", title = "Bot Chat 2"),
                            row(id = "later", title = "Later"),
                            row(id = "runtime-bot", stored = "stored-bot"),
                        )
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                assertEquals("stored-bot", fixture.resolve())
                assertEquals(
                    buildJsonObject {
                        put("title", TITLE)
                        put("include_hidden", true)
                        put("profile", "chef")
                        put("limit", LIST_LIMIT)
                    },
                    fixture.callsOf("session.list").single().params,
                )
                assertEquals(listOf("session.list", "open:stored-bot"), fixture.events)
                assertTrue(fixture.callsOf("session.create").isEmpty())
                assertTrue(fixture.callsOf("session.title").isEmpty())
                assertTrue(fixture.callsOf("session.set_hidden").isEmpty())
            }
        }

    @Test
    fun `list accepts only trimmed exact titles matching or absent profiles and nonblank ids`() =
        botTest {
            Fixture { method, _ ->
                when (method) {
                    "session.list" ->
                        sessionList(
                            row(id = "wrong-profile", profile = "other"),
                            row(id = "wrong-title", title = "Bot Chats"),
                            row(id = "display-only", title = null, displayName = TITLE),
                            row(id = "", profile = "chef"),
                            row(id = "  "),
                            row(id = "bot", title = "  $TITLE  ", profile = " chef "),
                        )
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                assertEquals("bot", fixture.resolve())
                assertEquals(1, fixture.callsOf("session.list").size)
                assertTrue(fixture.callsOf("session.create").isEmpty())
            }
        }

    @Test
    fun `list prefers stored id then session id then legacy id`() =
        botTest {
            val cases =
                listOf(
                    row(id = "runtime", stored = "stored") to "stored",
                    row(id = "runtime") to "runtime",
                    row(id = "legacy", legacy = true) to "legacy",
                    row(id = "", stored = "stored-only") to "stored-only",
                )
            for ((listed, expected) in cases) {
                Fixture { method, _ ->
                    when (method) {
                        "session.list" -> sessionList(listed)
                        else -> error("unexpected $method")
                    }
                }.use { fixture ->
                    assertEquals(expected, fixture.resolve())
                    assertTrue(fixture.callsOf("session.create").isEmpty())
                }
            }
        }

    @Test
    fun `list accepts a row with no profile and never falls back to recency or another page`() =
        botTest {
            Fixture { method, _ ->
                when (method) {
                    "session.list" ->
                        sessionList(
                            row(id = "newest-side-chat", title = "Planning"),
                            row(id = "profileless-bot", profile = null),
                            row(id = "older-side-chat", title = "Notes"),
                        )
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                assertEquals("profileless-bot", fixture.resolve())
                assertEquals(1, fixture.callsOf("session.list").size)
                val lookup = fixture.callsOf("session.list").single().params
                assertEquals(TITLE, lookup["title"]?.jsonPrimitive?.content)
                assertTrue(fixture.callsOf("session.create").isEmpty())
            }
        }

    @Test
    fun `list stops at the two hundred row bound instead of finding a later bot`() =
        botTest {
            val rows = List(LIST_LIMIT) { index -> row(id = "side-$index", title = "Other") } + row(id = "too-late")
            Fixture { method, _ ->
                when (method) {
                    "session.list" -> sessionList(*rows.toTypedArray())
                    "session.create" -> created("runtime-bound")
                    "session.title" -> titled("runtime-bound")
                    "session.set_hidden" -> buildJsonObject { put("hidden", true) }
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                assertEquals("runtime-bound", fixture.resolve())
                assertEquals(1, fixture.callsOf("session.create").size)
            }
        }

    @Test
    fun `no match creates titles hides then opens and never scans again`() =
        botTest {
            Fixture { method, _ ->
                when (method) {
                    "session.list" -> sessionList(row(id = "side-chat", title = "Planning"))
                    "session.create" -> created("runtime-1")
                    "session.title" -> titled("runtime-1")
                    "session.set_hidden" -> buildJsonObject { put("hidden", true) }
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                assertEquals("runtime-1", fixture.resolve())
                assertEquals(
                    listOf("session.list", "session.create", "session.title", "session.set_hidden", "open:runtime-1"),
                    fixture.events,
                )
                assertEquals(
                    buildJsonObject {
                        put("title", TITLE)
                        put("profile", "chef")
                    },
                    fixture.callsOf("session.create").single().params,
                )
                assertEquals(
                    buildJsonObject {
                        put("session_id", "runtime-1")
                        put("title", TITLE)
                        put("profile", "chef")
                    },
                    fixture.callsOf("session.title").single().params,
                )
                assertEquals(
                    buildJsonObject {
                        put("session_id", "runtime-1")
                        put("hidden", true)
                        put("profile", "chef")
                    },
                    fixture.callsOf("session.set_hidden").single().params,
                )
                assertEquals(1, fixture.callsOf("session.list").size)
            }
        }

    @Test
    fun `a backend that does not serve title or set_hidden still opens the chat it just created`() =
        botTest {
            Fixture { method, _ ->
                when (method) {
                    "session.list" -> sessionList()
                    "session.create" -> created("runtime-1")
                    else ->
                        throw GatewayRpcException(
                            "unknown method: $method — not available on this Hermes backend",
                            RpcFailureKind.REJECTED,
                        )
                }
            }.use { fixture ->
                // The canonical authority backend answers `-32601` for the two legacy verbs; the
                // create already carries the title, so the chat must still open.
                assertEquals("runtime-1", fixture.resolve())
                assertEquals(
                    listOf("session.list", "session.create", "session.title", "session.set_hidden", "open:runtime-1"),
                    fixture.events,
                )
            }
        }

    @Test
    fun `create stored id wins and the title reply can supply a newer stored hint`() =
        botTest {
            Fixture { method, _ ->
                when (method) {
                    "session.list" -> sessionList()
                    "session.create" -> created("runtime-1", stored = "stored-1")
                    "session.title" -> buildJsonObject { put("session_key", "stored-2") }
                    "session.set_hidden" ->
                        buildJsonObject {
                            put("hidden", true)
                            put("session_key", "stored-3")
                        }
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                assertEquals("stored-3", fixture.resolve())
                val titleParams = fixture.callsOf("session.title").single().params
                val hiddenParams = fixture.callsOf("session.set_hidden").single().params
                assertEquals("stored-1", titleParams["session_id"]?.jsonPrimitive?.content)
                assertEquals("stored-2", hiddenParams["session_id"]?.jsonPrimitive?.content)
                assertEquals(
                    listOf("session.list", "session.create", "session.title", "session.set_hidden", "open:stored-3"),
                    fixture.events,
                )
            }
        }

    @Test
    fun `an already hidden create still titles and confirms hidden before opening`() =
        botTest {
            Fixture { method, _ ->
                when (method) {
                    "session.list" -> sessionList()
                    "session.create" -> created("runtime-1", stored = "stored-1", hidden = true)
                    "session.title" -> titled("runtime-1")
                    "session.set_hidden" -> buildJsonObject { put("hidden", true) }
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                assertEquals("stored-1", fixture.resolve())
                assertEquals(
                    listOf("session.list", "session.create", "session.title", "session.set_hidden", "open:stored-1"),
                    fixture.events,
                )
                assertEquals(1, fixture.callsOf("session.set_hidden").size)
                assertEquals(1, fixture.callsOf("session.title").size)
            }
        }

    @Test
    fun `malformed or rejected list throws the named method and never creates`() =
        botTest {
            for (
            listReply in listOf<suspend (String, JsonObject) -> JsonElement?>(
                { _, _ -> null },
                { _, _ -> buildJsonObject { put("sessions", "not-a-list") } },
                { _, _ -> throw GatewayRpcException("Dashboard rejected session.list (code 4001)", RpcFailureKind.REJECTED) },
            )
            ) {
                Fixture { method, params ->
                    if (method == "session.list") listReply(method, params) else error("unexpected $method")
                }.use { fixture ->
                    val failure = fixture.failureOf()
                    assertTrue(
                        failure.message.orEmpty().contains("session.list"),
                        "expected named session.list failure, got ${failure.message}",
                    )
                    assertEquals(listOf("session.list"), fixture.events)
                    assertTrue(fixture.callsOf("session.create").isEmpty())
                    assertTrue(fixture.callsOf("session.title").isEmpty())
                    assertTrue(fixture.callsOf("session.set_hidden").isEmpty())
                }
            }
        }

    @Test
    fun `create failures are named and never title hide or open`() =
        botTest {
            for (
            createReply in listOf<suspend (String, JsonObject) -> JsonElement?>(
                { _, _ -> null },
                { _, _ -> buildJsonObject {} },
                { _, _ -> throw GatewayRpcException("Dashboard rejected session.create", RpcFailureKind.REJECTED) },
            )
            ) {
                Fixture { method, params ->
                    when (method) {
                        "session.list" -> sessionList()
                        "session.create" -> createReply(method, params)
                        else -> error("unexpected $method")
                    }
                }.use { fixture ->
                    val failure = fixture.failureOf()
                    assertTrue(
                        failure.message.orEmpty().contains("session.create"),
                        "expected named session.create failure, got ${failure.message}",
                    )
                    assertEquals(listOf("session.list", "session.create"), fixture.events)
                    assertTrue(fixture.callsOf("session.title").isEmpty())
                    assertTrue(fixture.callsOf("session.set_hidden").isEmpty())
                }
            }
        }

    @Test
    fun `a refused title or hide still opens the chat the create already settled`() =
        botTest {
            for (refused in listOf("session.title", "session.set_hidden")) {
                Fixture { method, _ ->
                    when (method) {
                        "session.list" -> sessionList()
                        "session.create" -> created("runtime-1", stored = "stored-1")
                        "session.title" ->
                            if (refused == "session.title") {
                                throw GatewayRpcException("unknown method: session.title", RpcFailureKind.REJECTED)
                            } else {
                                titled("runtime-1")
                            }
                        "session.set_hidden" ->
                            if (refused == "session.set_hidden") {
                                throw GatewayRpcException("unknown method: session.set_hidden", RpcFailureKind.REJECTED)
                            } else {
                                buildJsonObject { put("hidden", true) }
                            }
                        else -> error("unexpected $method")
                    }
                }.use { fixture ->
                    // The create carries the title; these legacy verbs are cosmetic and a backend
                    // that does not serve them must not cost the user the chat.
                    assertEquals("stored-1", fixture.resolve())
                    assertEquals(
                        listOf("session.list", "session.create", "session.title", "session.set_hidden", "open:stored-1"),
                        fixture.events,
                    )
                }
            }
        }

    @Test
    fun `request cancellation propagates without creating another chat`() =
        botTest {
            Fixture { _, _ -> throw CancellationException("left Bots") }.use { fixture ->
                val failure = fixture.failureOf()
                assertTrue(failure is CancellationException)
                assertEquals(listOf("session.list"), fixture.events)
                assertTrue(fixture.callsOf("session.create").isEmpty())
            }
        }

    @Test
    fun `double tap shares one resolution and mints one chat`() =
        botTest {
            val createGate = CompletableDeferred<Unit>()
            val createReply = CompletableDeferred<JsonElement?>()
            Fixture { method, _ ->
                when (method) {
                    "session.list" -> sessionList()
                    "session.create" -> {
                        createGate.complete(Unit)
                        createReply.await()
                    }
                    "session.title" -> titled("runtime-1")
                    "session.set_hidden" -> buildJsonObject { put("hidden", true) }
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                val first = async(start = CoroutineStart.UNDISPATCHED) { fixture.resolve() }
                createGate.await()
                val second = async(start = CoroutineStart.UNDISPATCHED) { fixture.resolve() }

                assertEquals(1, fixture.callsOf("session.list").size)
                assertEquals(1, fixture.callsOf("session.create").size)
                assertTrue(second.isActive)

                createReply.complete(created("runtime-1", stored = "stored-1"))
                assertEquals("stored-1", first.await())
                assertEquals("stored-1", second.await())

                assertEquals(1, fixture.callsOf("session.list").size)
                assertEquals(1, fixture.callsOf("session.create").size)
                assertEquals(1, fixture.callsOf("session.title").size)
                assertEquals(1, fixture.callsOf("session.set_hidden").size)
                assertEquals(2, fixture.events.count { it == "open:stored-1" })
            }
        }

    @Test
    fun `cancelling one caller does not cancel the shared resolution`() =
        botTest {
            val listed = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            Fixture { method, _ ->
                when (method) {
                    "session.list" -> {
                        listed.complete(Unit)
                        release.await()
                        sessionList(row(id = "bot", stored = "stored-bot"))
                    }
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                val cancelled = async(start = CoroutineStart.UNDISPATCHED) { fixture.rawResolve() }
                listed.await()
                val survivor = async(start = CoroutineStart.UNDISPATCHED) { fixture.rawResolve() }

                cancelled.cancelAndJoin()
                assertTrue(cancelled.isCancelled)

                release.complete(Unit)
                assertEquals("stored-bot", survivor.await())
                assertEquals(1, fixture.callsOf("session.list").size)
                assertTrue(fixture.callsOf("session.create").isEmpty())
            }
        }

    @Test
    fun `different profiles resolve independently`() =
        botTest {
            Fixture { method, params ->
                when (method) {
                    "session.list" -> {
                        val profile = params.getValue("profile").jsonPrimitive.content
                        sessionList(row(id = "bot-$profile", stored = "stored-$profile", profile = profile))
                    }
                    else -> error("unexpected $method")
                }
            }.use { fixture ->
                val chef = async(start = CoroutineStart.UNDISPATCHED) { fixture.rawResolve("chef") }
                val other = async(start = CoroutineStart.UNDISPATCHED) { fixture.rawResolve("other") }
                assertEquals("stored-chef", chef.await())
                assertEquals("stored-other", other.await())
                assertEquals(
                    listOf("chef", "other"),
                    fixture.callsOf("session.list").map { call ->
                        call.params
                            .getValue("profile")
                            .jsonPrimitive
                            .content
                    },
                )
            }
        }
}

private fun botTest(block: suspend CoroutineScope.() -> Unit) =
    runBlocking {
        withTimeout(10_000) { block() }
    }

private class Fixture(
    handler: suspend (String, JsonObject) -> JsonElement?,
) : AutoCloseable {
    private val rpc = FakeRpc(handler)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val sessions = BotSessions(scope, rpc::request)

    val events: List<String> get() = rpc.events

    suspend fun resolve(profile: String = "chef"): String = rawResolve(profile).also { rpc.events.add("open:$it") }

    suspend fun rawResolve(profile: String = "chef"): String = sessions.resolve(profile)

    fun callsOf(method: String): List<Call> = rpc.calls.filter { it.method == method }

    suspend fun failureOf(profile: String = "chef"): Throwable {
        try {
            sessions.resolve(profile)
        } catch (failure: Throwable) {
            return failure
        }
        throw AssertionError("expected resolve to fail")
    }

    override fun close() {
        scope.cancel()
    }
}

private data class Call(
    val method: String,
    val params: JsonObject,
)

private class FakeRpc(
    private val handler: suspend (String, JsonObject) -> JsonElement?,
) {
    val calls = CopyOnWriteArrayList<Call>()
    val events = CopyOnWriteArrayList<String>()

    suspend fun request(
        method: String,
        params: JsonObject,
    ): JsonElement? {
        calls += Call(method, params)
        events += method
        return handler(method, params)
    }
}

private fun sessionList(vararg rows: JsonObject): JsonObject = buildJsonObject { put("sessions", JsonArray(rows.toList())) }

private fun row(
    id: String?,
    stored: String? = null,
    title: String? = TITLE,
    profile: String? = "chef",
    displayName: String? = null,
    legacy: Boolean = false,
): JsonObject =
    buildJsonObject {
        id?.let { put(if (legacy) "id" else "session_id", it) }
        stored?.let { put("stored_session_id", it) }
        title?.let { put("title", it) }
        profile?.let { put("profile", it) }
        displayName?.let { put("display_name", it) }
    }

private fun created(
    id: String,
    stored: String? = null,
    hidden: Boolean? = null,
): JsonObject =
    buildJsonObject {
        put("session_id", id)
        stored?.let { put("stored_session_id", it) }
        hidden?.let { put("hidden", it) }
    }

private fun titled(
    id: String? = null,
    stored: String? = null,
): JsonObject =
    buildJsonObject {
        id?.let { put("session_id", it) }
        stored?.let { put("stored_session_id", it) }
    }
