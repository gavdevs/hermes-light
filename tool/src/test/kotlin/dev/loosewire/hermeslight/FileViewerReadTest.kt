package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import dev.loosewire.hermeslight.net.Api
import dev.loosewire.hermeslight.net.Endpoint
import dev.loosewire.hermeslight.net.FileContents
import dev.loosewire.hermeslight.net.FileReadState
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.newHttpClient
import dev.loosewire.hermeslight.net.queryParameters
import dev.loosewire.hermeslight.ui.FileResult
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.rememberFileReadState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileViewerReadTest {
    @Test
    fun `file selection reads once per viewer open and never while cards are merely rendered`() =
        runBlocking {
            val reads = AtomicInteger()
            TestHttpServer { request ->
                if (request.requestURI.path == "/api/files/read") {
                    reads.incrementAndGet()
                    assertEquals("/tmp/SOUL.md", queryParameters(request.requestURI)["path"])
                    request.respondJson(
                        200,
                        """{"name":"SOUL.md","path":"/tmp/SOUL.md","size":7,"mime_type":"text/plain","data_url":"data:text/plain,%20%20body%0A"}""",
                    )
                }
            }.use { server ->
                val api = Api(newHttpClient())
                val endpoint = Endpoint.parse(server.baseUrl)
                val card = ThreadMessageUi("file", ThreadMessageKind.Tool, file = FileResult("/tmp/SOUL.md", 7))
                val reader = ThreadReader(LazyListState(), this, mutableMapOf())
                reader.messages = listOf(card)
                reader.focusOn(card.id)
                val recomposer = Recomposer(coroutineContext)
                val composition = Composition(NoNodesApplier(), recomposer)
                var state: State<FileReadState>? = null

                fun render() {
                    composition.setContent {
                        state = rememberFileReadState(reader.openFile?.file?.path) { api.readFile(endpoint, it) }
                    }
                }

                suspend fun awaitContents() {
                    val ready =
                        withTimeout(2_000) {
                            while (state?.value !is FileReadState.Ready) delay(1)
                            assertIs<FileReadState.Ready>(state?.value)
                        }
                    assertEquals("  body\n", assertIs<FileContents.Text>(ready.contents).text)
                }

                try {
                    repeat(3) {
                        render()
                        assertNull(reader.openFile)
                        assertEquals(0, reads.get())
                    }
                    assertTrue(reader.activate())
                    render()
                    awaitContents()
                    assertEquals(1, reads.get())

                    // Refresh the transcript and recreate the read callback, retaining the viewer.
                    repeat(3) {
                        reader.messages = listOf(card.copy(body = "refresh $it"))
                        render()
                        awaitContents()
                        assertEquals(1, reads.get())
                    }

                    reader.closeFile()
                    render()
                    assertEquals(1, reads.get())
                    assertTrue(reader.activate())
                    render()
                    awaitContents()
                    assertEquals(2, reads.get())
                    assertEquals(card.id, reader.focusId)
                } finally {
                    composition.dispose()
                    recomposer.cancel()
                }
            }
        }

    private class NoNodesApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(
            index: Int,
            instance: Unit,
        ) = error("No UI nodes expected")

        override fun insertBottomUp(
            index: Int,
            instance: Unit,
        ) = error("No UI nodes expected")

        override fun move(
            from: Int,
            to: Int,
            count: Int,
        ) = error("No UI nodes expected")

        override fun remove(
            index: Int,
            count: Int,
        ) = error("No UI nodes expected")

        override fun onClear() = Unit
    }
}
