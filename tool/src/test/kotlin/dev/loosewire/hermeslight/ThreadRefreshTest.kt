package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.Profile
import dev.loosewire.hermeslight.data.ProfileStorage
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.data.SecretCipher
import dev.loosewire.hermeslight.data.StartupMode
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.newHttpClient
import dev.loosewire.hermeslight.ui.FileResult
import dev.loosewire.hermeslight.ui.formatFileSize
import dev.loosewire.hermeslight.ui.readerRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThreadRefreshTest {
    @Test
    fun `app resume refreshes tail before the socket settles and preserves older loaded history`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.call { resume() }
                fixture.awaitRows(1, 2, 3)
                fixture.call { pause() }
                fixture.latest.set(TAIL)
                fixture.call { resume() }
                val refreshed = fixture.awaitRows(1, 2, 3, 4)
                assertEquals("corrected", refreshed.messages.first { it.rowId == 3 }.text)
                assertFalse(refreshed.threadHasOlder)
                assertFalse(refreshed.threadHasNewer)
            }
        }

    @Test
    fun `thread regaining focus refreshes latest rows without reopening at its reading anchor`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.call { resume() }
                fixture.awaitRows(1, 2, 3)
                fixture.call { threadShown() }
                fixture.call { threadHidden() }
                fixture.latest.set(TAIL)
                fixture.call { threadShown() }
                val refreshed = fixture.awaitRows(1, 2, 3, 4)
                assertEquals("latest", refreshed.messages.last().text)
                assertEquals("session", refreshed.selectedSession)
            }
        }

    @Test
    fun `remembered session 404 remains a retryable thread and retry actually reloads`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.code.set(404)
                fixture.call { resume() }
                val failed = fixture.await { it.threadUi().messages.any { row -> row.action == "retry-transcript" } }
                assertEquals("session", failed.selectedSession)
                val loadError = failed.threadUi().error
                assertTrue(loadError.orEmpty().contains("session"), loadError)
                assertFalse(failed.threadUi().emptyText == "No messages yet.")
                assertFalse(failed.sessionsRequired)
                fixture.code.set(200)
                fixture.call { activate("session", "retry-transcript") }
                val reloaded = fixture.awaitRows(1, 2, 3)
                assertEquals("latest initial", reloaded.messages.last().text)
            }
        }

    @Test
    fun `rendering and refreshing file cards never reads file contents`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.latest.set(FILE_CARDS)
                fixture.call { resume() }
                val initial = fixture.awaitRows(1, 2, 3)

                fun assertCards(state: AppState) {
                    val cards =
                        state
                            .threadUi()
                            .messages
                            .readerRows()
                            .mapNotNull { it.file }
                    assertEquals(
                        listOf(FileResult("/tmp/SOUL.md", 8213), FileResult("/tmp/photo.png", 1024)),
                        cards,
                    )
                    assertEquals(listOf("SOUL.md", "photo.png"), cards.map { it.name })
                    assertEquals(listOf("md", "png"), cards.map { it.extension })
                    assertEquals(listOf("8.0 KB", "1.0 KB"), cards.map { formatFileSize(it.size) })
                    assertEquals(0, fixture.fileReads.get())
                }

                assertCards(initial)
                fixture.call { threadShown() }
                fixture.call { threadHidden() }
                fixture.latest.set(FILE_CARDS.replace("latest initial", "latest refreshed"))
                fixture.call { threadShown() }
                val refreshed = fixture.await { it.messages.lastOrNull()?.text == "latest refreshed" }
                assertCards(refreshed)
            }
        }

    private class Fixture : AutoCloseable {
        val latest = AtomicReference(INITIAL)
        val code = AtomicInteger(200)
        val fileReads = AtomicInteger()
        private val server =
            TestHttpServer { request ->
                when (request.requestURI.path) {
                    "/api/sessions/session/messages" -> request.respondJson(code.get(), latest.get())
                    "/api/files/read" -> {
                        fileReads.incrementAndGet()
                        request.respondJson(404, """{"error":"File not found"}""")
                    }
                    // Keep the gateway unavailable: REST refresh must not depend on socket success.
                    "/ws" -> request.respondJson(503, "{}")
                    else -> request.respondJson(404, """{"error":"Not found"}""")
                }
            }
        private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        private val store =
            ProfileStore(
                object : ProfileStorage {
                    private var blob: ByteArray? = null

                    override fun read(): ByteArray? = blob

                    override fun write(bytes: ByteArray) {
                        blob = bytes.copyOf()
                    }

                    override fun clear() {
                        blob = null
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
                        selectedSessionId = "session",
                        prefs = Prefs(startupDestination = StartupMode.LastUsedSession.value),
                    ),
                )
            }
        private val controller = AppController(store, CoroutineScope(SupervisorJob() + dispatcher), newHttpClient())

        suspend fun call(action: AppController.() -> Unit) = withContext(dispatcher) { controller.action() }

        suspend fun awaitRows(vararg rows: Int): AppState = await { it.messages.map { row -> row.rowId } == rows.toList() }

        suspend fun await(predicate: (AppState) -> Boolean): AppState =
            try {
                withTimeout(2_000) { controller.state.first(predicate) }
            } catch (error: TimeoutCancellationException) {
                val state = controller.state.value
                throw AssertionError(
                    "Thread rows=${state.messages.map { it.rowId }}, errors=${state.sessionErrors}, status=${state.status}",
                    error,
                )
            }

        override fun close() {
            runBlocking { call { close() } }
            server.close()
            dispatcher.close()
        }
    }
}

private const val INITIAL = """
    {"messages":[
      {"id":1,"role":"user","content":"older"},
      {"id":2,"role":"assistant","content":"middle"},
      {"id":3,"role":"assistant","content":"latest initial"}
    ],"has_older":false,"has_newer":false}
"""
private const val TAIL = """
    {"messages":[
      {"id":2,"role":"assistant","content":"middle"},
      {"id":3,"role":"assistant","content":"corrected"},
      {"id":4,"role":"assistant","content":"latest"}
    ],"has_older":true,"has_newer":false}
"""

private const val FILE_CARDS = """
    {"messages":[
      {"id":1,"role":"tool","name":"write_file",
       "content":"{\"resolved_path\":\"/tmp/SOUL.md\",\"bytes_written\":8213}"},
      {"id":2,"role":"tool","name":"read_file",
       "content":"{\"path\":\"/tmp/photo.png\",\"size\":1024}"},
      {"id":3,"role":"assistant","content":"latest initial"}
    ],"has_older":false,"has_newer":false}
"""
