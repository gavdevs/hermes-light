/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for provisional-id resolution and bounded session recovery.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionResolverTest {
    private val createAt = 1_700_000_000_000L

    @Test
    fun `resolve prefers the latest descendant and caches its verified transcript`() =
        runBlocking {
            val paths = Collections.synchronizedList(mutableListOf<String>())
            val adopted = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            lateinit var resolver: SessionResolver
            TestHttpServer { exchange ->
                paths.add(exchange.requestURI.rawPath)
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondJson(200, """{"session_id":"tip"}""")

                    exchange.requestURI.path.endsWith("/tip/messages") ->
                        exchange.respondJson(200, """{"messages":[{"id":4,"role":"user","content":"hello"}]}""")

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                resolver =
                    SessionResolver(
                        api = Api(newHttpClient()),
                        onAdopt = { source, tip -> adopted.add(source to tip) },
                    )
                val endpoint = Endpoint.parse(server.baseUrl)
                assertEquals("tip", resolver.resolve(endpoint, "provisional", "work"))
                assertEquals("tip", resolver.canonical("provisional"))
                val page = assertNotNull(resolver.verifiedMessages("provisional"))
                assertEquals(1, page.messages.size)
                assertEquals(listOf("provisional" to "tip"), adopted.toList())
                assertEquals(
                    listOf(
                        "/api/sessions/provisional/latest-descendant",
                        "/api/sessions/tip/messages",
                    ),
                    paths.toList(),
                )
            }
        }

    @Test
    fun `canonical Bot Chat never consults recency when descendant lookup is unavailable`() =
        runBlocking {
            val paths = Collections.synchronizedList(mutableListOf<String>())
            TestHttpServer { exchange ->
                paths += exchange.requestURI.path
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") -> exchange.respondEmpty(404)
                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(
                            200,
                            """{"sessions":[{"id":"newer-side-chat","profile":"chef","created_at":1700000001000}]}""",
                        )
                    exchange.requestURI.path.endsWith("/messages") -> exchange.respondJson(200, """{"messages":[]}""")
                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                resolver.register("bot", createAt, "chef")
                resolver.registerBotChat("bot")
                assertEquals("bot", resolver.create(Endpoint.parse(server.baseUrl), "bot", "chef"))
                assertNotNull(resolver.verifiedMessages("bot"))
                assertEquals(
                    listOf("/api/sessions/bot/latest-descendant", "/api/sessions/bot/messages"),
                    paths.toList(),
                )
                assertEquals("newer-side-chat", resolver.canonical("newer-side-chat"))
            }
        }

    @Test
    fun `404 descendant falls back to the newest same-profile session inside the create window`() =
        runBlocking {
            var observedQuery: Map<String, String> = emptyMap()
            val messagePaths = Collections.synchronizedList(mutableListOf<String>())
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" -> {
                        observedQuery = queryParameters(exchange.requestURI)
                        exchange.respondJson(
                            200,
                            """
                            {
                              "sessions": [
                                {"id":"old-active","profile":"work","created_at":1699999000000,"last_active":1700000100000},
                                {"id":"wrong-profile","profile":"other","created_at":1700000005000,"last_active":1700000005000},
                                {"id":"candidate-old","profile":"work","created_at":1700000001000,"last_active":1700000002000},
                                {"id":"candidate-new","profile":"work","created_at":1700000014000,"last_active":1700000014000},
                                {"id":"too-late","profile":"work","created_at":1700000015001,"last_active":1700000015001}
                              ],
                              "total": 5
                            }
                            """.trimIndent(),
                        )
                    }

                    exchange.requestURI.path.endsWith("/messages") -> {
                        messagePaths.add(exchange.requestURI.path)
                        if (exchange.requestURI.path == "/api/sessions/candidate-new/messages") {
                            exchange.respondJson(200, """{"messages":[]}""")
                        } else {
                            exchange.respondEmpty(404)
                        }
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                lateinit var resolver: SessionResolver
                resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work")
                assertEquals("candidate-new", resolver.resolve(endpoint, "provisional"))
                assertEquals("candidate-new", resolver.canonical("provisional"))
                assertNotNull(resolver.verifiedMessages("candidate-new"))
                assertEquals(listOf("/api/sessions/candidate-new/messages"), messagePaths.toList())
                // Dashboard GET /api/sessions rejects limit > 100 with HTTP 422.
                assertEquals("100", observedQuery["limit"])
                assertEquals("work", observedQuery["profile"])
                assertEquals("recent", observedQuery["order"])
                assertNull(observedQuery["source"])
                assertNull(observedQuery["exclude_sources"])
                assertEquals("0", observedQuery["min_messages"])
            }
        }

    @Test
    fun `an empty descendant response falls back to the registered create window`() =
        runBlocking {
            val listed = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondJson(200, """{"session_id":" " }""")

                    exchange.requestURI.path == "/api/sessions" -> {
                        listed.incrementAndGet()
                        exchange.respondJson(
                            200,
                            """{"sessions":[{"id":"settled","profile":"work","created_at":1700000000000}]}""",
                        )
                    }

                    exchange.requestURI.path.endsWith("/settled/messages") ->
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work")
                assertEquals("settled", resolver.resolve(endpoint, "provisional"))
                assertEquals(1, listed.get())
            }
        }

    @Test
    fun `creation window boundaries are inclusive and older or later rows are rejected`() =
        runBlocking {
            var listIndex = 0
            val rows =
                listOf(
                    """{"id":"before","profile":"work","created_at":1699999999999,"last_active":1700000100000}""",
                    """{"id":"after","profile":"work","created_at":1700000015001,"last_active":1700000100000}""",
                    """{"id":"at-start","profile":"work","created_at":1700000000000}""",
                    """{"id":"at-end","profile":"work","created_at":1700000015000}""",
                )
            val messages = Collections.synchronizedList(mutableListOf<String>())
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" -> {
                        val index = listIndex++
                        val body = if (index == 0) rows[0] + "," + rows[1] else rows[2] + "," + rows[3]
                        exchange.respondJson(200, """{"sessions":[$body],"total":2}""")
                    }

                    exchange.requestURI.path.endsWith("/messages") -> {
                        messages.add(exchange.requestURI.path)
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val endpoint = Endpoint.parse(server.baseUrl)
                val rejected = SessionResolver(api = Api(newHttpClient()))
                rejected.register("rejected", createAt, "work")
                assertEquals("rejected", rejected.resolve(endpoint, "rejected"))
                assertNull(rejected.verifiedMessages("rejected"))
                assertTrue(messages.isEmpty())

                val accepted = SessionResolver(api = Api(newHttpClient()))
                accepted.register("accepted", createAt, "work")
                assertEquals("at-end", accepted.resolve(endpoint, "accepted"))
                assertEquals(listOf("/api/sessions/at-end/messages"), messages.toList())
            }
        }

    @Test
    fun `old recently-active sessions and other profiles are never adopted`() =
        runBlocking {
            val messages = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(
                            200,
                            """
                            {"sessions":[
                              {"id":"old-active","profile":"work","created_at":1600000000000,"last_active":1700000000000},
                              {"id":"other-profile","profile":"other","created_at":1700000000000,"last_active":1700000000000}
                            ],"total":2}
                            """.trimIndent(),
                        )

                    exchange.requestURI.path.endsWith("/messages") -> {
                        messages.incrementAndGet()
                        exchange.respondJson(200, """{"messages":[]}""")
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work")
                assertEquals("provisional", resolver.resolve(endpoint, "provisional"))
                assertEquals("provisional", resolver.canonical("provisional"))
                assertNull(resolver.verifiedMessages("provisional"))
                assertEquals(0, messages.get())
            }
        }

    @Test
    fun `unknown old ids without a known creation row return themselves without a list guess`() =
        runBlocking {
            val messages = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(
                            200,
                            """{"sessions":[{"id":"unrelated","profile":null,"created_at":1700000000000}],"total":1}""",
                        )

                    exchange.requestURI.path.endsWith("/messages") -> {
                        messages.incrementAndGet()
                        exchange.respondJson(200, """{"messages":[]}""")
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                assertEquals("forgotten", resolver.resolve(endpoint, "forgotten", "work"))
                assertEquals("forgotten", resolver.canonical("forgotten"))
                assertEquals(0, messages.get())
            }
        }

    @Test
    fun `an old id with a known row uses that row's creation time and title`() =
        runBlocking {
            val messages = Collections.synchronizedList(mutableListOf<String>())
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(
                            200,
                            """
                            {"sessions":[
                              {"id":"old","title":"Work log","profile":"work","created_at":1700000000000},
                              {"id":"same-window-other-title","title":"Other","profile":"work","created_at":1700000001000},
                              {"id":"old-tip","title":"Work log","profile":"work","created_at":1700000009000}
                            ],"total":3}
                            """.trimIndent(),
                        )

                    exchange.requestURI.path.endsWith("/messages") -> {
                        messages.add(exchange.requestURI.path)
                        exchange.respondJson(200, """{"messages":[{"id":9}]}""")
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                assertEquals("old-tip", resolver.resolve(endpoint, "old", "work"))
                assertEquals(listOf("/api/sessions/old-tip/messages"), messages.toList())
            }
        }

    @Test
    fun `a candidate that cannot be read is not adopted`() =
        runBlocking {
            val adopted = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            val messageCalls = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondJson(200, """{"session_id":"dead-tip"}""")

                    exchange.requestURI.path.endsWith("/dead-tip/messages") -> {
                        messageCalls.incrementAndGet()
                        exchange.respondEmpty(404)
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver =
                    SessionResolver(
                        api = Api(newHttpClient()),
                        onAdopt = { source, tip -> adopted.add(source to tip) },
                    )
                assertEquals(
                    "provisional",
                    resolver.resolve(Endpoint.parse(server.baseUrl), "provisional", "work"),
                )
                assertEquals("provisional", resolver.canonical("provisional"))
                assertNull(resolver.verifiedMessages("provisional"))
                assertTrue(adopted.isEmpty())
                assertEquals(1, messageCalls.get())
            }
        }

    @Test
    fun `a stored id hint is authoritative but is verified before adoption`() =
        runBlocking<Unit> {
            val adopted = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path == "/api/sessions/hint/latest-descendant" ->
                        exchange.respondJson(200, """{"session_id":"hint"}""")

                    exchange.requestURI.path.endsWith("/hint/messages") ->
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver =
                    SessionResolver(
                        api = Api(newHttpClient()),
                        onAdopt = { source, tip -> adopted.add(source to tip) },
                    )
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work", storedId = "hint")
                assertEquals("hint", resolver.canonical("provisional"))
                assertEquals("hint", resolver.resolve(endpoint, "provisional"))
                assertEquals(listOf("provisional" to "hint"), adopted.toList())
                assertNotNull(resolver.verifiedMessages("provisional"))
            }
        }

    @Test
    fun `a dead stored hint falls back to the create window and rewrites every alias`() =
        runBlocking<Unit> {
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(
                            200,
                            """{"sessions":[{"id":"new-tip","profile":"work","created_at":1700000003000}]}""",
                        )

                    exchange.requestURI.path.endsWith("/new-tip/messages") ->
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work", storedId = "hint")
                assertEquals("new-tip", resolver.resolve(endpoint, "provisional"))
                assertEquals("new-tip", resolver.canonical("provisional"))
                assertEquals("new-tip", resolver.canonical("hint"))
                assertNotNull(resolver.verifiedMessages("provisional"))
            }
        }

    @Test
    fun `create reads the held id once when no candidate resolves`() =
        runBlocking<Unit> {
            val messageCalls = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(200, """{"sessions":[],"total":0}""")

                    exchange.requestURI.path.endsWith("/provisional/messages") -> {
                        messageCalls.incrementAndGet()
                        exchange.respondJson(200, """{"messages":[{"id":1,"role":"user"}]}""")
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work")
                assertEquals("provisional", resolver.create(endpoint, "provisional"))
                assertEquals(1, messageCalls.get())
                assertNotNull(resolver.verifiedMessages("provisional"))
            }
        }

    @Test
    fun `create returns a resolved tip without reading the dead held id again`() =
        runBlocking {
            val heldMessages = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(
                            200,
                            """{"sessions":[{"id":"settled","profile":"work","created_at":1700000002000}]}""",
                        )

                    exchange.requestURI.path.endsWith("/settled/messages") ->
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")

                    exchange.requestURI.path.endsWith("/provisional/messages") -> {
                        heldMessages.incrementAndGet()
                        exchange.respondEmpty(404)
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work")
                assertEquals("settled", resolver.create(endpoint, "provisional"))
                assertEquals(0, heldMessages.get())
            }
        }

    @Test
    fun `create throws the named error after exactly one dead held-id read`() =
        runBlocking {
            val messageCalls = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(200, """{"sessions":[],"total":0}""")

                    exchange.requestURI.path.endsWith("/provisional/messages") -> {
                        messageCalls.incrementAndGet()
                        exchange.respondEmpty(404)
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                resolver.register("provisional", createAt, "work")
                val failure =
                    assertFailsWith<ApiException> {
                        resolver.create(endpoint, "provisional")
                    }
                assertContains(failure.message.orEmpty(), "provisional")
                assertContains(failure.message.orEmpty(), "reopen from Sessions or create a new chat")
                assertEquals(404, failure.httpCode)
                assertEquals(ApiErrorKind.HTTP, failure.kind)
                assertEquals(1, messageCalls.get())
            }
        }

    @Test
    fun `clear invalidates a resolution already in flight`() =
        runBlocking {
            val adopted = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            val messages = AtomicInteger()
            lateinit var resolver: SessionResolver
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") -> {
                        resolver.clear()
                        exchange.respondJson(200, """{"session_id":"tip"}""")
                    }

                    exchange.requestURI.path.endsWith("/messages") -> {
                        messages.incrementAndGet()
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                resolver =
                    SessionResolver(
                        api = Api(newHttpClient()),
                        onAdopt = { source, tip -> adopted.add(source to tip) },
                    )
                assertEquals(
                    "provisional",
                    resolver.resolve(Endpoint.parse(server.baseUrl), "provisional", "work"),
                )
                assertEquals("provisional", resolver.canonical("provisional"))
                assertNull(resolver.verifiedMessages("provisional"))
                assertTrue(adopted.isEmpty())
                assertEquals(0, messages.get())
            }
        }

    @Test
    fun `foreground change suppresses the whole adoption`() =
        runBlocking {
            val adopted = AtomicInteger()
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondJson(200, """{"session_id":"tip"}""")

                    exchange.requestURI.path.endsWith("/tip/messages") ->
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver =
                    SessionResolver(
                        api = Api(newHttpClient()),
                        current = { false },
                        onAdopt = { _, _ -> adopted.incrementAndGet() },
                    )
                assertEquals(
                    "provisional",
                    resolver.resolve(Endpoint.parse(server.baseUrl), "provisional", "work"),
                )
                assertEquals("provisional", resolver.canonical("provisional"))
                assertNull(resolver.verifiedMessages("provisional"))
                assertEquals(0, adopted.get())
            }
        }

    @Test
    fun `a failed re-resolution drops the previously verified page`() =
        runBlocking {
            var first = true
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") -> {
                        if (first) {
                            exchange.respondJson(200, """{"session_id":"tip"}""")
                        } else {
                            exchange.respondEmpty(404)
                        }
                    }

                    exchange.requestURI.path.endsWith("/tip/messages") ->
                        exchange.respondJson(200, """{"messages":[{"id":1}]}""")

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(200, """{"sessions":[],"total":0}""")

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                val endpoint = Endpoint.parse(server.baseUrl)
                assertEquals("tip", resolver.resolve(endpoint, "provisional", "work"))
                assertNotNull(resolver.verifiedMessages("tip"))
                first = false
                assertEquals("provisional", resolver.resolve(endpoint, "provisional", "work"))
                assertNull(resolver.verifiedMessages("tip"))
            }
        }

    @Test
    fun `a null default profile does not adopt an explicit other-profile row`() =
        runBlocking {
            val messages = Collections.synchronizedList(mutableListOf<String>())
            TestHttpServer { exchange ->
                when {
                    exchange.requestURI.path.endsWith("/latest-descendant") ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions" ->
                        exchange.respondJson(
                            200,
                            """
                            {"sessions":[
                              {"id":"held","title":"Work log","profile":null,"created_at":1700000000000},
                              {"id":"other","title":"Work log","profile":"work","created_at":1700000001000}
                            ],"total":2}
                            """.trimIndent(),
                        )

                    exchange.requestURI.path.endsWith("/messages") -> {
                        messages.add(exchange.requestURI.path)
                        exchange.respondJson(200, """{"messages":[]}""")
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val resolver = SessionResolver(api = Api(newHttpClient()))
                assertEquals("held", resolver.resolve(Endpoint.parse(server.baseUrl), "held"))
                assertEquals(listOf("/api/sessions/held/messages"), messages.toList())
            }
        }

    @Test
    fun `session rows keep creation time separate from last activity`() =
        runBlocking {
            TestHttpServer { exchange ->
                exchange.respondJson(
                    200,
                    """
                    {"sessions":[
                      {"id":"seconds","created_at":"1700000000","last_active":1700009999},
                      {"id":"started","session_started":1700000100,"last_activity_at":1700009999},
                      {"id":"started-at","started_at":1700000200,"last_active":1700009999}
                    ],"total":3}
                    """.trimIndent(),
                )
            }.use { server ->
                val page = Api(newHttpClient()).sessions(Endpoint.parse(server.baseUrl))
                assertEquals(1_700_000_000_000L, page.sessions[0].createdAtEpochMs)
                assertEquals(1_700_009_999_000L, page.sessions[0].updatedAtEpochMs)
                assertEquals(1_700_000_100_000L, page.sessions[1].createdAtEpochMs)
                assertEquals(1_700_009_999_000L, page.sessions[1].updatedAtEpochMs)
                assertEquals(1_700_000_200_000L, page.sessions[2].createdAtEpochMs)
                assertEquals(1_700_009_999_000L, page.sessions[2].updatedAtEpochMs)
            }
        }
}
