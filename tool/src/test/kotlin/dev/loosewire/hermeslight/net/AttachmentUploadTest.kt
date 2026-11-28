/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for composer attachment uploads.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.util.Base64
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AttachmentUploadTest {
    private val bytes = ByteArray(64 * 1024) { (it % 251).toByte() }

    @Test
    fun `photo upload posts a streamed data url with profile and bearer auth`() =
        runBlocking {
            UploadTestServer { request ->
                assertEquals("/dash/api/chat/image-upload", request.uri.path)
                assertEquals("work", queryParameters(request.uri)["profile"])
                assertEquals("Bearer photo-token", request.header("Authorization"))
                assertTrue(request.header("Content-Type").orEmpty().startsWith("application/json"))
                val payload = hermesJson.parseToJsonElement(request.bodyText()).jsonObject
                assertEquals("pic \"1\".jpg", payload.getValue("filename").jsonPrimitive.content)
                val dataUrl = payload.getValue("data_url").jsonPrimitive.content
                assertTrue(dataUrl.startsWith("data:image/jpeg;base64,"))
                assertContentEquals(bytes, Base64.getDecoder().decode(dataUrl.substringAfter(',')))
                TestReply(200, """{"ok":true,"path":"/srv/images/dashboard_1.jpg"}""")
            }.use { server ->
                val upload = AttachmentUpload(newHttpClient(), { "photo-token" })
                val opens = AtomicInteger()
                val path =
                    upload.upload(
                        Endpoint.parse("${server.baseUrl}dash/"),
                        profile = "work",
                        photo = true,
                        name = "pic \"1\".jpg",
                        mimeType = "image/jpeg",
                        open = {
                            opens.incrementAndGet()
                            bytes.inputStream()
                        },
                    )
                assertEquals("/srv/images/dashboard_1.jpg", path)
                assertEquals(1, opens.get())
            }
        }

    @Test
    fun `file upload stages under the discovered managed root with cookies and no bearer`() =
        runBlocking {
            val stagedPath = AtomicReference("")
            UploadTestServer { request ->
                when (request.uri.path) {
                    "/dash/api/files" ->
                        TestReply(
                            200,
                            """{"path":"/home/u","root":null,"locked_root":null}""",
                            mapOf("Set-Cookie" to "hermes_session=upload-session; Path=/; HttpOnly"),
                        )

                    "/dash/api/files/upload" -> {
                        assertEquals("hermes_session=upload-session", request.header("Cookie"))
                        assertNull(request.header("Authorization"))
                        val payload = hermesJson.parseToJsonElement(request.bodyText()).jsonObject
                        val path = payload.getValue("path").jsonPrimitive.content
                        stagedPath.set(path)
                        assertTrue(path.startsWith("/home/u/.hermes-light-uploads/"))
                        assertTrue(path.endsWith("/My Report.pdf"))
                        assertFalse(path.contains(".."))
                        assertEquals("false", payload.getValue("overwrite").jsonPrimitive.content)
                        val dataUrl = payload.getValue("data_url").jsonPrimitive.content
                        assertTrue(dataUrl.startsWith("data:application/pdf;base64,"))
                        assertContentEquals(bytes, Base64.getDecoder().decode(dataUrl.substringAfter(',')))
                        TestReply(
                            200,
                            """{"ok":true,"entry":{"path":"/home/u/.hermes-light-uploads/u1/My Report.pdf"}}""",
                        )
                    }

                    else -> error("Unexpected path ${request.uri.path}")
                }
            }.use { server ->
                val upload = AttachmentUpload(newHttpClient(), { null })
                val path =
                    upload.upload(
                        Endpoint.parse("${server.baseUrl}dash/"),
                        profile = null,
                        photo = false,
                        name = "../../My Report.pdf",
                        mimeType = "application/pdf",
                        open = { bytes.inputStream() },
                    )
                assertEquals("/home/u/.hermes-light-uploads/u1/My Report.pdf", path)
                assertTrue(stagedPath.get().isNotEmpty())
            }
        }

    @Test
    fun `file upload reports a missing route exactly once`() =
        runBlocking {
            for (status in listOf(404, 405)) {
                val attempts = AtomicInteger()
                UploadTestServer { request ->
                    if (request.uri.path == "/dash/api/files") {
                        TestReply(200, """{"path":"/home/u"}""")
                    } else {
                        attempts.incrementAndGet()
                        TestReply(status, """{"detail":"upload route secret"}""")
                    }
                }.use { server ->
                    val upload = AttachmentUpload(newHttpClient(), { null })
                    val failure =
                        assertFailsWith<ApiException> {
                            upload.upload(
                                Endpoint.parse(server.baseUrl),
                                profile = null,
                                photo = false,
                                name = "report.pdf",
                                mimeType = "application/pdf",
                                open = { bytes.inputStream() },
                            )
                        }
                    assertEquals("file upload unavailable on this dashboard", failure.message)
                    assertEquals(ApiErrorKind.UNSUPPORTED, failure.kind)
                    assertEquals(status, failure.httpCode)
                    assertEquals(1, attempts.get())
                }
            }
        }

    @Test
    fun `malformed or rejected upload responses are never treated as success`() =
        runBlocking {
            val photoBodies =
                listOf(
                    "not json",
                    """{"ok":false,"path":"/srv/image.jpg","detail":"photo-secret"}""",
                    """{"ok":true,"path":"   "}""",
                    """{"ok":true}""",
                )
            for (body in photoBodies) {
                UploadTestServer { TestReply(200, body) }.use { server ->
                    val failure =
                        assertFailsWith<ApiException> {
                            AttachmentUpload(newHttpClient(), { null }).upload(
                                Endpoint.parse(server.baseUrl),
                                profile = "work",
                                photo = true,
                                name = "pic.jpg",
                                mimeType = "image/jpeg",
                                open = { bytes.inputStream() },
                            )
                        }
                    assertEquals(ApiErrorKind.INVALID_RESPONSE, failure.kind)
                    assertFalse(failure.message.orEmpty().contains("photo-secret"))
                }
            }

            UploadTestServer { request ->
                if (request.uri.path == "/dash/api/files") {
                    TestReply(200, """{"path":"/home/u"}""")
                } else {
                    TestReply(200, """{"ok":true,"path":"","entry":{"path":"  "}}""")
                }
            }.use { server ->
                val failure =
                    assertFailsWith<ApiException> {
                        AttachmentUpload(newHttpClient(), { null }).upload(
                            Endpoint.parse(server.baseUrl),
                            profile = null,
                            photo = false,
                            name = "report.pdf",
                            mimeType = "application/pdf",
                            open = { bytes.inputStream() },
                        )
                    }
                assertEquals(ApiErrorKind.INVALID_RESPONSE, failure.kind)
            }
        }

    @Test
    fun `auth and transport failures use safe names without response bodies`() =
        runBlocking {
            UploadTestServer { TestReply(401, """{"detail":"password photo-secret"}""") }.use { server ->
                val failure =
                    assertFailsWith<ApiException> {
                        AttachmentUpload(newHttpClient(), { null }).upload(
                            Endpoint.parse(server.baseUrl),
                            profile = "work",
                            photo = true,
                            name = "pic.jpg",
                            mimeType = "image/jpeg",
                            open = { bytes.inputStream() },
                        )
                    }
                assertEquals(ApiErrorKind.UNAUTHORIZED, failure.kind)
                assertEquals("Sign-in expired — reconnect from Setup", failure.message)
                assertFalse(failure.message.orEmpty().contains("photo-secret"))
            }

            val server = UploadTestServer { TestReply(200, """{"ok":true,"path":"/srv/image.jpg"}""") }
            val endpoint = Endpoint.parse(server.baseUrl)
            server.close()
            val failure =
                assertFailsWith<ApiException> {
                    AttachmentUpload(newHttpClient(), { null }).upload(
                        endpoint,
                        profile = "work",
                        photo = true,
                        name = "pic.jpg",
                        mimeType = "image/jpeg",
                        open = { bytes.inputStream() },
                    )
                }
            assertEquals(ApiErrorKind.NETWORK, failure.kind)
            assertEquals("Dashboard unreachable — check address", failure.message)
        }

    @Test
    fun `lost source grant names the attachment rather than the dashboard`() =
        runBlocking {
            UploadTestServer { TestReply(200, """{"ok":true,"path":"/srv/image.jpg"}""") }.use { server ->
                val failure =
                    assertFailsWith<ApiException> {
                        AttachmentUpload(newHttpClient(), { null }).upload(
                            Endpoint.parse(server.baseUrl),
                            profile = "work",
                            photo = true,
                            name = "pic.jpg",
                            mimeType = "image/jpeg",
                            open = { throw IOException("grant revoked") },
                        )
                    }
                assertEquals("Attachment unavailable — pick it again", failure.message)
                assertEquals(ApiErrorKind.UNSUPPORTED, failure.kind)
                assertFalse(failure.message.orEmpty().contains("grant revoked"))
                assertFalse(failure.message.orEmpty().contains("unreachable", ignoreCase = true))
            }
        }
}

/** Loopback fixture that also decodes the chunked bodies OkHttp uses for streamed uploads. */
private class UploadTestServer(
    private val handler: (CapturedUploadRequest) -> TestReply,
) : AutoCloseable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val sockets = Collections.synchronizedSet(mutableSetOf<Socket>())
    private val failure = AtomicReference<Throwable?>()
    private val workers =
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "hermes-attachment-test-http").apply { isDaemon = true }
        }

    init {
        workers.execute {
            while (!server.isClosed) {
                val socket =
                    try {
                        server.accept()
                    } catch (_: SocketException) {
                        break
                    }
                sockets.add(socket)
                workers.execute {
                    try {
                        socket.use {
                            it.soTimeout = 5_000
                            handler(CapturedUploadRequest.read(it)).writeTo(it)
                        }
                    } catch (_: IOException) {
                        // A failed assertion can close the socket before the reply is written.
                    } catch (error: Throwable) {
                        failure.compareAndSet(null, error)
                    } finally {
                        sockets.remove(socket)
                    }
                }
            }
        }
    }

    val baseUrl: String
        get() = "http://127.0.0.1:${server.localPort}/"

    override fun close() {
        server.close()
        synchronized(sockets) { sockets.forEach { it.close() } }
        workers.shutdownNow()
        failure.get()?.let { throw AssertionError("Test upload handler failed", it) }
    }
}

private class CapturedUploadRequest(
    val method: String,
    val uri: URI,
    private val headers: Map<String, String>,
    private val body: ByteArray,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    fun bodyText(): String = body.decodeToString()

    companion object {
        fun read(socket: Socket): CapturedUploadRequest {
            val input = socket.getInputStream().buffered()
            val requestLine = readLine(input)
            if (requestLine.isEmpty()) throw IOException("Connection closed before request")
            val first = requestLine.split(' ')
            require(first.size >= 2) { "Missing request target" }
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                val split = line.indexOf(':')
                require(split > 0) { "Malformed request header" }
                headers[line.substring(0, split).trim().lowercase()] = line.substring(split + 1).trim()
            }
            val body =
                when {
                    headers["content-length"] != null ->
                        input.readNBytes(headers.getValue("content-length").toInt())

                    headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true ->
                        readChunked(input)

                    else -> ByteArray(0)
                }
            return CapturedUploadRequest(first[0], URI(first[1]), headers, body)
        }

        private fun readChunked(input: InputStream): ByteArray {
            val body = ByteArrayOutputStream()
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) throw IOException("Truncated chunked request body")
                val size =
                    line.substringBefore(';').trim().toIntOrNull(16)
                        ?: throw IOException("Malformed chunk size")
                if (size == 0) {
                    while (readLine(input).isNotEmpty()) {
                        // Consume trailers.
                    }
                    break
                }
                val chunk = input.readNBytes(size)
                if (chunk.size != size) throw IOException("Truncated chunked request body")
                body.write(chunk)
                if (readLine(input).isNotEmpty()) throw IOException("Malformed chunk terminator")
            }
            return body.toByteArray()
        }

        private fun readLine(input: InputStream): String {
            val result = StringBuilder()
            while (true) {
                val byte = input.read()
                if (byte < 0 || byte == '\n'.code) return result.toString().trimEnd('\r')
                result.append(byte.toChar())
            }
        }
    }
}

private class TestReply(
    private val code: Int,
    private val body: String,
    private val headers: Map<String, String> = emptyMap(),
) {
    fun writeTo(socket: Socket) {
        val bytes = body.encodeToByteArray()
        val response =
            buildString {
                append("HTTP/1.1 $code Test\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ${bytes.size}\r\n")
                append("Connection: close\r\n")
                headers.forEach { (name, value) -> append("$name: $value\r\n") }
                append("\r\n")
            }
        socket.getOutputStream().apply {
            write(response.toByteArray(Charsets.ISO_8859_1))
            write(bytes)
            flush()
        }
    }
}
