package dev.loosewire.hermeslight.net

import okhttp3.Request
import java.net.Socket
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals

class TestHttpServerTest {
    @Test
    fun `unhandled routes return 404 with a body without poisoning the fixture`() {
        TestHttpServer { request ->
            if (request.requestURI.path == "/known") request.respondJson(200, """{"ok":true}""")
        }.use { server ->
            val client = newHttpClient()
            client.newCall(Request.Builder().url("${server.baseUrl}unknown").build()).execute().use { response ->
                assertEquals(404, response.code)
                assertEquals("""{"error":"Not found"}""", response.body?.string())
            }
            client.newCall(Request.Builder().url("${server.baseUrl}known").build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("""{"ok":true}""", response.body?.string())
            }
        }
    }

    @Test
    fun `a client disconnecting before its request does not become a handler failure`() {
        TestHttpServer { it.respondJson(200, """{"ok":true}""") }.use { server ->
            val address = URI(server.baseUrl)
            Socket(address.host, address.port).use { socket -> socket.shutdownOutput() }
            newHttpClient().newCall(Request.Builder().url(server.baseUrl).build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("""{"ok":true}""", response.body?.string())
            }
        }
    }
}
