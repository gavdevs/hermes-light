/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for the one authenticated quota request.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class QuotaApiTest {
    private val healthy =
        """
        {"fetchedAt":"2026-12-08T00:12:34Z",
         "synthetic":{"ok":true,"percentRemaining":11.9,"nextRegenAt":"2026-12-08T00:33:18Z",
                      "nextRegenPercent":2,"renewsAt":"2026-12-08T05:29:56Z"},
         "opencode":{"ok":true,"monthly":{"status":"ok","percent":59,"resetsAt":"2026-12-24T17:42:35Z"}}}
        """.trimIndent()

    @Test
    fun `quota read is one authenticated GET on the plugin route`() =
        runBlocking {
            TestHttpServer { exchange ->
                assertEquals("GET", exchange.method)
                assertEquals("/dash/api/plugins/hermes-usage/quotas", exchange.requestURI.path)
                assertEquals("Bearer quota-token", exchange.requestHeaders.getFirst("Authorization"))
                exchange.respondJson(200, healthy)
            }.use { server ->
                val result = Api(newHttpClient(), tokenProvider = { "quota-token" }).quotaUsage(Endpoint.parse("${server.baseUrl}dash/"))

                val loaded = assertIs<UsageFetch.Loaded>(result)
                assertEquals(11.9, loaded.document.synthetic?.percentRemaining)
                val go = requireNotNull(loaded.document.opencode)
                assertEquals(59.0, requireNotNull(go.monthly).percentUsed)
                assertEquals(healthy, loaded.payload)
            }
        }

    @Test
    fun `a missing plugin reads as not installed rather than a crash`() =
        runBlocking {
            TestHttpServer { it.respondJson(404, """{"error":"Not found"}""") }.use { server ->
                val result = Api(newHttpClient()).quotaUsage(Endpoint.parse(server.baseUrl))

                assertEquals(UsageFetch.Failed(UsageFailure.PLUGIN_MISSING), result)
            }
        }

    @Test
    fun `a rejected session and a failed dashboard each name their cause`() =
        runBlocking {
            val cases =
                listOf(
                    401 to UsageFailure.REJECTED,
                    403 to UsageFailure.REJECTED,
                    503 to "Dashboard error (HTTP 503)",
                )
            for ((status, line) in cases) {
                TestHttpServer { it.respondJson(status, "{}") }.use { server ->
                    assertEquals(
                        UsageFetch.Failed(line),
                        Api(newHttpClient()).quotaUsage(Endpoint.parse(server.baseUrl)),
                    )
                }
            }
        }

    @Test
    fun `an unreadable payload is not rendered as an empty panel`() =
        runBlocking {
            for (body in listOf("not json", "{}", """{"opencode":[]}""")) {
                TestHttpServer { it.respondJson(200, body) }.use { server ->
                    assertEquals(
                        UsageFetch.Failed(UsageFailure.UNEXPECTED),
                        Api(newHttpClient()).quotaUsage(Endpoint.parse(server.baseUrl)),
                    )
                }
            }
        }

    @Test
    fun `an unreachable dashboard names the network cause`() =
        runBlocking {
            val server = TestHttpServer { it.respondEmpty(503) }
            val endpoint = Endpoint.parse(server.baseUrl)
            server.close()

            assertEquals(
                UsageFetch.Failed(UsageFailure.UNREACHABLE),
                Api(newHttpClient()).quotaUsage(endpoint),
            )
        }
}
