/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for dashboard file reads and viewer decoding.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class DashboardFileTest {
    @Test
    fun `read file requests the exact encoded path with bearer auth`() =
        runBlocking {
            val path = "/home/gav/My Projects/SOUL #1 & notes.md"
            val text = "# SOUL\n"
            val payload = dataUrl("text/markdown", text.toByteArray())
            TestHttpServer { exchange ->
                assertEquals("/dash/api/files/read", exchange.requestURI.path)
                assertEquals(
                    "path=%2Fhome%2Fgav%2FMy%20Projects%2FSOUL%20%231%20%26%20notes.md",
                    exchange.requestURI.rawQuery,
                )
                assertEquals(path, queryParameters(exchange.requestURI)["path"])
                assertEquals("Bearer file-token", exchange.requestHeaders.getFirst("Authorization"))
                assertEquals("application/json", exchange.requestHeaders.getFirst("Accept"))
                exchange.respondJson(
                    200,
                    """{"name":"SOUL #1 & notes.md","path":"$path","size":7,""" +
                        """"mime_type":"text/markdown","data_url":"$payload","extra":true}""",
                )
            }.use { server ->
                val api = Api(newHttpClient(), tokenProvider = { "file-token" })
                assertEquals(
                    DashboardFile(
                        name = "SOUL #1 & notes.md",
                        path = path,
                        size = 7,
                        mimeType = "text/markdown",
                        dataUrl = payload,
                    ),
                    api.readFile(Endpoint.parse("${server.baseUrl}dash/"), path),
                )
            }
        }

    @Test
    fun `text data urls preserve leading trailing and interior whitespace`() {
        val text = "  héllo\n\n\tworld  \r\n"
        val contents = dashboardFile("SOUL.md", text.toByteArray(), "text/markdown").decode()
        val decoded = assertIs<FileContents.Text>(contents)
        assertEquals(text, decoded.text)
    }

    @Test
    fun `common application text types decode as text`() {
        val text = "\n  {\"answer\": 42}\n"
        for (mime in listOf("application/json", "application/xml", "application/javascript")) {
            val contents = dashboardFile("payload", text.toByteArray(), mime).decode()
            assertEquals(text, assertIs<FileContents.Text>(contents).text)
        }
    }

    @Test
    fun `plain data url text is percent decoded without trimming`() {
        val file =
            DashboardFile(
                name = "notes.txt",
                path = "/tmp/notes.txt",
                size = 12,
                mimeType = "text/plain",
                dataUrl = "data:text/plain,%20%20line%0A%09end%20+é",
            )
        val contents = assertIs<FileContents.Text>(file.decode())
        assertEquals("  line\n\tend +é", contents.text)
    }

    @Test
    fun `image data urls expose their bytes`() {
        val bytes =
            byteArrayOf(
                0x89.toByte(),
                0x50,
                0x4E,
                0x47,
                0x0D,
                0x0A,
                0x1A,
                0x0A,
            )
        val contents = assertIs<FileContents.Image>(dashboardFile("pixel.png", bytes, "image/png").decode())
        assertContentEquals(bytes, contents.bytes)
    }

    @Test
    fun `binary contents do not decode the payload`() {
        val file =
            DashboardFile(
                name = "archive.bin",
                path = "/tmp/archive.bin",
                size = 12,
                mimeType = "application/octet-stream",
                dataUrl = "data:application/octet-stream;base64,%%not-base64%%",
            )
        assertEquals(FileContents.Binary, file.decode())
    }

    @Test
    fun `generic mime falls back to the data url media type`() {
        val file =
            DashboardFile(
                name = "SOUL.md",
                path = "/tmp/SOUL.md",
                size = 4,
                mimeType = "application/octet-stream",
                dataUrl = dataUrl("text/markdown", "  hi".toByteArray()),
            )
        assertEquals("  hi", assertIs<FileContents.Text>(file.decode()).text)
    }

    @Test
    fun `malformed data urls base64 and text fail instead of returning garbage`() {
        val valid = dashboardFile("notes.md", "text".toByteArray(), "text/plain")
        assertFailsWith<FileDecodeException> {
            valid.copy(dataUrl = "not-a-data-url").decode()
        }
        assertFailsWith<FileDecodeException> {
            valid.copy(dataUrl = "data:text/plain;base64,!!!!").decode()
        }
        assertFailsWith<FileDecodeException> {
            dashboardFile("bad.md", byteArrayOf(0xC3.toByte(), 0x28), "text/plain").decode()
        }
        assertFailsWith<FileDecodeException> {
            valid.copy(dataUrl = "data:text/plain,%zz").decode()
        }
    }

    @Test
    fun `load file maps read and decode failures but propagates cancellation`() =
        runBlocking {
            val path = "/home/gav/notes.md"
            val file = dashboardFile("notes.md", "  body\n".toByteArray(), "text/markdown")
            var requested: String? = null
            val ready =
                loadFile(path) {
                    requested = it
                    file
                }
            assertEquals(path, requested)
            assertEquals(file, assertIs<FileReadState.Ready>(ready).file)
            assertEquals("  body\n", assertIs<FileContents.Text>(assertIs<FileReadState.Ready>(ready).contents).text)

            assertEquals(FileReadState.Failed(path), loadFile(path) { throw IOException("offline") })
            assertEquals(
                FileReadState.Failed(path),
                loadFile(path) { throw ApiException("gone", ApiErrorKind.HTTP, 404) },
            )
            assertEquals(
                FileReadState.Failed(path),
                loadFile(path) { file.copy(dataUrl = "data:text/plain;base64,!!!!") },
            )
            assertEquals(
                FileReadState.Failed(path),
                loadFile(path) { throw IllegalStateException("not connected") },
            )
            val cancellation = CancellationException("viewer closed")
            val thrown =
                assertFailsWith<CancellationException> {
                    loadFile(path) { throw cancellation }
                }
            assertSame(cancellation, thrown)
        }

    @Test
    fun `read file uses the shared session cookie when no token is configured`() =
        runBlocking {
            val payload = dataUrl("text/plain", "cookie body".toByteArray())
            TestHttpServer { exchange ->
                if (exchange.requestURI.path == "/api/cron/jobs") {
                    exchange.respondJson(
                        200,
                        "[]",
                        mapOf("Set-Cookie" to "hermes_session=file-session; Path=/; HttpOnly"),
                    )
                } else {
                    assertEquals("hermes_session=file-session", exchange.requestHeaders.getFirst("Cookie"))
                    assertNull(exchange.requestHeaders.getFirst("Authorization"))
                    exchange.respondJson(
                        200,
                        """{"name":"notes.md","path":"/tmp/notes.md","size":11,""" +
                            """"mime_type":"text/plain","data_url":"$payload"}""",
                    )
                }
            }.use { server ->
                val api = Api(newHttpClient())
                val endpoint = Endpoint.parse(server.baseUrl)
                api.cronJobs(endpoint)
                assertEquals("notes.md", api.readFile(endpoint, "/tmp/notes.md").name)
            }
        }

    @Test
    fun `read file surfaces authentication and HTTP failures`() =
        runBlocking {
            val cases =
                listOf(
                    401 to ApiErrorKind.UNAUTHORIZED,
                    404 to ApiErrorKind.HTTP,
                    503 to ApiErrorKind.HTTP,
                )
            for ((status, kind) in cases) {
                TestHttpServer { it.respondJson(status, "{}") }.use { server ->
                    val failure =
                        assertFailsWith<ApiException> {
                            Api(newHttpClient()).readFile(Endpoint.parse(server.baseUrl), "/tmp/notes.md")
                        }
                    assertEquals(kind, failure.kind)
                    assertEquals(status, failure.httpCode)
                }
            }
        }

    @Test
    fun `read file rejects malformed responses`() =
        runBlocking {
            val bodies =
                listOf(
                    "not json",
                    "{}",
                    """{"name":"notes.md","path":"/tmp/notes.md","size":1,"mime_type":"text/plain"}""",
                    """{"size":-1,"mime_type":"text/plain","data_url":"data:text/plain;base64,dGV4dA=="}""",
                    """{"mime_type":"text/plain","data_url":"data:text/plain;base64,dGV4dA=="}""",
                )
            for (body in bodies) {
                TestHttpServer { it.respondJson(200, body) }.use { server ->
                    val failure =
                        assertFailsWith<ApiException> {
                            Api(newHttpClient()).readFile(Endpoint.parse(server.baseUrl), "/tmp/notes.md")
                        }
                    assertEquals(ApiErrorKind.INVALID_RESPONSE, failure.kind)
                }
            }
        }

    @Test
    fun `read file reports an unreachable dashboard`() =
        runBlocking {
            val server = TestHttpServer { it.respondEmpty(200) }
            val endpoint = Endpoint.parse(server.baseUrl)
            server.close()
            val failure =
                assertFailsWith<ApiException> {
                    Api(newHttpClient()).readFile(endpoint, "/tmp/notes.md")
                }
            assertEquals(ApiErrorKind.NETWORK, failure.kind)
        }

    private fun dashboardFile(
        name: String,
        bytes: ByteArray,
        mimeType: String,
    ): DashboardFile =
        DashboardFile(
            name = name,
            path = "/tmp/$name",
            size = bytes.size.toLong(),
            mimeType = mimeType,
            dataUrl = dataUrl(mimeType, bytes),
        )

    private fun dataUrl(
        mimeType: String,
        bytes: ByteArray,
    ): String = "data:$mimeType;base64,${Base64.getEncoder().encodeToString(bytes)}"
}
