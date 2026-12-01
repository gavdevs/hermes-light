package dev.loosewire.hermeslight.net

import dev.loosewire.hermeslight.data.AuthMode
import dev.loosewire.hermeslight.data.Profile
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LiveCredentialProviderTest {
    @Test
    fun `token retries re-probe and use the current dashboard token`() =
        runBlocking {
            val probes = AtomicInteger()
            TestHttpServer { request ->
                when (request.requestURI.path) {
                    "/api/status" -> {
                        probes.incrementAndGet()
                        request.respondJson(200, """{"auth_required":false}""")
                    }
                    "/" -> request.respondHtml(200, """<script>window.__HERMES_SESSION_TOKEN__ = "token-${probes.get()}";</script>""")
                    else -> request.respondEmpty(404)
                }
            }.use { server ->
                val auth = Auth(newHttpClient())
                val endpoint = Endpoint.parse(server.baseUrl)
                val saved = Profile(endpoint = server.baseUrl, token = "stale")
                assertEquals("token-1", refreshLiveCredential(auth, endpoint, WsAuthParam.TOKEN, saved))
                assertEquals("token-2", refreshLiveCredential(auth, endpoint, WsAuthParam.TOKEN, saved))
                assertEquals(2, probes.get())
            }
        }

    @Test
    fun `expired cookie is replaced by password login and a newly minted ticket`() =
        runBlocking {
            val tickets = AtomicInteger()
            val logins = AtomicInteger()
            val probes = AtomicInteger()
            TestHttpServer { request ->
                when (request.requestURI.path) {
                    "/api/status" -> {
                        probes.incrementAndGet()
                        request.respondJson(200, """{"auth_required":true,"auth_providers":["basic"]}""")
                    }
                    "/api/auth/providers" -> request.respondJson(200, """{"providers":[{"name":"basic","supports_password":true}]}""")
                    "/auth/password-login" -> {
                        logins.incrementAndGet()
                        request.respondJson(200, "{}", mapOf("Set-Cookie" to "hermes_session=fresh; Path=/; HttpOnly"))
                    }
                    "/api/auth/ws-ticket" -> {
                        val index = tickets.incrementAndGet()
                        if (request.requestHeaders.getFirst("Cookie") == null) {
                            request.respondEmpty(401)
                        } else {
                            request.respondJson(200, """{"ticket":"fresh-$index"}""")
                        }
                    }
                    else -> request.respondEmpty(404)
                }
            }.use { server ->
                val auth = Auth(newHttpClient())
                val endpoint = Endpoint.parse(server.baseUrl)
                val saved = Profile(endpoint = server.baseUrl, authMode = AuthMode.PASSWORD, username = "user", password = "password")
                assertEquals("fresh-2", refreshLiveCredential(auth, endpoint, WsAuthParam.TICKET, saved))
                assertEquals("fresh-3", refreshLiveCredential(auth, endpoint, WsAuthParam.TICKET, saved))
                assertEquals(2, probes.get())
                assertEquals(1, logins.get())
            }
        }

    @Test
    fun `probe failure never returns the previous token`(): Unit =
        runBlocking {
            TestHttpServer { it.respondEmpty(503) }.use { server ->
                assertFailsWith<IllegalStateException> {
                    refreshLiveCredential(
                        Auth(newHttpClient()),
                        Endpoint.parse(server.baseUrl),
                        WsAuthParam.TOKEN,
                        Profile(endpoint = server.baseUrl, token = "stale"),
                    )
                }
            }
        }
}
