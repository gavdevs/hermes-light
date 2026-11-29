/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for bounded whole-operation session 404 recovery.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SessionRecoveryTest {
    @Test
    fun `a 404 resolves once and retries the tip`() =
        runBlocking {
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val recovered = Collections.synchronizedList(mutableListOf<String>())
            val profiles = Collections.synchronizedList(mutableListOf<String?>())
            TestHttpServer { exchange ->
                requests.add(exchange.requestURI.path)
                when (exchange.requestURI.path) {
                    "/api/sessions/held/messages" -> exchange.respondEmpty(404)
                    "/api/sessions/tip/messages" ->
                        exchange.respondJson(200, """{"messages":[{"id":1,"role":"user","content":"hi"}]}""")

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val api =
                    Api(
                        client = newHttpClient(),
                        recoverSession = { _, id, profile ->
                            recovered.add(id)
                            profiles.add(profile)
                            "tip"
                        },
                    )
                val page = api.messages(Endpoint.parse(server.baseUrl), "held", profile = "work")
                assertEquals(1, page.messages.size)
                assertEquals(listOf("/api/sessions/held/messages", "/api/sessions/tip/messages"), requests.toList())
                assertEquals(listOf("held"), recovered.toList())
                assertEquals(listOf("work"), profiles.toList())
            }
        }

    @Test
    fun `a second 404 becomes the bounded named session error`() =
        runBlocking {
            val requests = AtomicInteger()
            val recovered = AtomicInteger()
            TestHttpServer { exchange ->
                requests.incrementAndGet()
                exchange.respondEmpty(404)
            }.use { server ->
                val api =
                    Api(
                        client = newHttpClient(),
                        recoverSession = { _, _, _ ->
                            recovered.incrementAndGet()
                            "tip"
                        },
                    )
                val failure =
                    assertFailsWith<ApiException> {
                        api.session(Endpoint.parse(server.baseUrl), "held", "work")
                    }
                assertEquals(2, requests.get())
                assertEquals(1, recovered.get(), "recovery must run exactly once")
                assertEquals(ApiErrorKind.HTTP, failure.kind)
                assertEquals(404, failure.httpCode)
                assertContains(failure.message.orEmpty(), "Session held")
                assertContains(failure.message.orEmpty(), "tried tip")
                assertContains(failure.message.orEmpty(), "reopen from Sessions or create a new chat")
            }
        }

    @Test
    fun `no recovery callback still names the held id`() =
        runBlocking {
            TestHttpServer { exchange -> exchange.respondEmpty(404) }.use { server ->
                val failure =
                    assertFailsWith<ApiException> {
                        Api(newHttpClient()).messages(Endpoint.parse(server.baseUrl), "held")
                    }
                assertEquals(404, failure.httpCode)
                assertContains(failure.message.orEmpty(), "Session held")
                assertContains(failure.message.orEmpty(), "reopen from Sessions or create a new chat")
            }
        }

    @Test
    fun `non404 failures are never retried and never recovered`() =
        runBlocking {
            val requests = AtomicInteger()
            val recovered = AtomicInteger()
            TestHttpServer { exchange ->
                requests.incrementAndGet()
                exchange.respondEmpty(500)
            }.use { server ->
                val api =
                    Api(
                        client = newHttpClient(),
                        recoverSession = { _, _, _ ->
                            recovered.incrementAndGet()
                            "tip"
                        },
                    )
                val failure =
                    assertFailsWith<ApiException> {
                        api.messages(Endpoint.parse(server.baseUrl), "held")
                    }
                assertEquals(500, failure.httpCode)
                assertEquals(1, requests.get())
                assertEquals(0, recovered.get())
            }
        }

    @Test
    fun `latest descendant is never itself recovered`() =
        runBlocking {
            val recovered = AtomicInteger()
            TestHttpServer { exchange -> exchange.respondEmpty(404) }.use { server ->
                val api =
                    Api(
                        client = newHttpClient(),
                        recoverSession = { _, _, _ ->
                            recovered.incrementAndGet()
                            "tip"
                        },
                    )
                assertFailsWith<ApiException> {
                    api.latestDescendant(Endpoint.parse(server.baseUrl), "held")
                }
                assertEquals(0, recovered.get())
            }
        }

    @Test
    fun `canonical session avoids a known-stale first request`() =
        runBlocking {
            val requests = Collections.synchronizedList(mutableListOf<String>())
            TestHttpServer { exchange ->
                requests.add(exchange.requestURI.path)
                if (exchange.requestURI.path == "/api/sessions/tip/messages") {
                    exchange.respondJson(200, """{"messages":[{"id":1}]}""")
                } else {
                    exchange.respondEmpty(404)
                }
            }.use { server ->
                val api =
                    Api(
                        client = newHttpClient(),
                        canonicalSession = { id -> if (id == "held") "tip" else id },
                    )
                assertEquals(
                    1,
                    api.messages(Endpoint.parse(server.baseUrl), "held").messages.size,
                )
                assertEquals(listOf("/api/sessions/tip/messages"), requests.toList())
            }
        }

    @Test
    fun `rename retargets the whole fenced mutation to the resolved tip`() =
        runBlocking {
            val requests = Collections.synchronizedList(mutableListOf<String>())
            var patched: JsonObject? = null
            val recovered = AtomicInteger()
            TestHttpServer { exchange ->
                requests.add("${exchange.method} ${exchange.requestURI.rawPath}")
                when {
                    exchange.requestURI.path == "/api/sessions/held/mutation-snapshot" ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions/tip/mutation-snapshot" ->
                        exchange.respondJson(
                            200,
                            """{"session_id":"tip","exists":true,"runtime_revision":"7","runtime_generation":2}""",
                        )

                    exchange.method == "PATCH" && exchange.requestURI.path == "/api/sessions/tip" -> {
                        patched = hermesJson.parseToJsonElement(exchange.bodyText()).jsonObject
                        exchange.respondEmpty(204)
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val api =
                    Api(
                        client = newHttpClient(),
                        recoverSession = { _, _, _ ->
                            recovered.incrementAndGet()
                            "tip"
                        },
                    )
                api.renameSession(Endpoint.parse(server.baseUrl), "held", "New title")
                assertEquals(1, recovered.get())
                assertEquals(
                    listOf(
                        "GET /api/sessions/held/mutation-snapshot",
                        "GET /api/sessions/tip/mutation-snapshot",
                        "PATCH /api/sessions/tip",
                    ),
                    requests.toList(),
                )
                assertEquals("New title", patched?.get("title")?.jsonPrimitive?.content)
                assertEquals("7", patched?.get("expected_revision")?.jsonPrimitive?.content)
                assertEquals("2", patched?.get("expected_generation")?.jsonPrimitive?.content)
            }
        }

    @Test
    fun `delete retargets the whole fenced mutation to the resolved tip`() =
        runBlocking {
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val recovered = AtomicInteger()
            TestHttpServer { exchange ->
                requests.add("${exchange.method} ${exchange.requestURI.rawPath}")
                when {
                    exchange.requestURI.path == "/api/sessions/held/mutation-snapshot" ->
                        exchange.respondEmpty(404)

                    exchange.requestURI.path == "/api/sessions/tip/mutation-snapshot" ->
                        exchange.respondJson(
                            200,
                            """{"session_id":"tip","exists":true,"runtime_revision":11,"runtime_generation":null}""",
                        )

                    exchange.method == "DELETE" && exchange.requestURI.path == "/api/sessions/tip" -> {
                        assertEquals("11", queryParameters(exchange.requestURI)["expected_revision"])
                        assertNull(queryParameters(exchange.requestURI)["expected_generation"])
                        exchange.respondEmpty(204)
                    }

                    else -> exchange.respondEmpty(404)
                }
            }.use { server ->
                val api =
                    Api(
                        client = newHttpClient(),
                        recoverSession = { _, _, _ ->
                            recovered.incrementAndGet()
                            "tip"
                        },
                    )
                api.deleteSession(Endpoint.parse(server.baseUrl), "held")
                assertEquals(1, recovered.get())
                assertEquals(
                    listOf(
                        "GET /api/sessions/held/mutation-snapshot",
                        "GET /api/sessions/tip/mutation-snapshot",
                        "DELETE /api/sessions/tip",
                    ),
                    requests.toList(),
                )
            }
        }
}
