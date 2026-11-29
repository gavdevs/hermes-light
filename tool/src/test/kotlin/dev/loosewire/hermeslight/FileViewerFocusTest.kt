package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import dev.loosewire.hermeslight.net.FileReadState
import dev.loosewire.hermeslight.net.loadFile
import dev.loosewire.hermeslight.ui.FileResult
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.common.ThreadReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FileViewerFocusTest {
    @Test
    fun `wheel opens the file instead of expanding or navigating Home and close restores its card`() {
        val file = FileResult("/home/gav/…/SOUL.md", 8213)
        val card = ThreadMessageUi("42", ThreadMessageKind.Tool, file = file)
        val newer = ThreadMessageUi("43", ThreadMessageKind.Assistant, body = "finished writing")
        val reader = ThreadReader(LazyListState(1, 17), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = listOf(card, newer)
        reader.focusOn(card.id)
        reader.onActivate = { error("A file must not open another thread") }
        reader.onAction = { error("A file must not submit a tool action") }

        repeat(2) {
            assertTrue(reader.activate())
            assertSame(card, reader.openFile)
            assertFalse(reader.isExpanded(card))
            // A new decision may take attention while the viewer covers the thread.
            reader.focusOn(newer.id)
            reader.closeFile()
            assertNull(reader.openFile)
            assertEquals(card.id, reader.focusId)
            assertEquals(1, reader.listState.firstVisibleItemIndex)
            assertEquals(17, reader.listState.firstVisibleItemScrollOffset)
        }
    }

    @Test
    fun `failed reads leave the viewer and its file card usable on reopen`() =
        runBlocking {
            val card = ThreadMessageUi("file", ThreadMessageKind.Tool, file = FileResult("/missing.md", 12))
            val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
            reader.messages = listOf(card)
            reader.focusOn(card.id)

            repeat(2) {
                assertTrue(reader.activate())
                val path = requireNotNull(reader.openFile?.file).path
                val failure = loadFile(path) { throw IOException("unreadable") }
                assertEquals(FileReadState.Failed("/missing.md"), failure)
                assertSame(card, reader.openFile)
                reader.closeFile()
                assertEquals(card.id, reader.focusId)
            }
        }
}
