package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.readerRows
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A failed load is an error with an explicit retry, never an empty session. */
class ThreadLoadErrorUiTest {
    private val failure = "Not found on the dashboard (HTTP 404)"

    @Test
    fun `failed empty load shows an explicit error and retry instead of the empty state`() {
        val ui = AppState(selectedSession = "s", sessionErrors = mapOf("s" to failure)).threadUi()
        assertEquals(failure, ui.error)
        assertEquals("", ui.emptyText)
        assertFalse(ui.loading)
        assertFalse(ui.loadingOlder)
        val error = ui.messages.single { it.kind == ThreadMessageKind.Error }
        assertEquals(failure, error.body)
        val retry = ui.messages.single { it.action == RETRY_TRANSCRIPT_ACTION }
        assertEquals("Retry transcript", retry.body)
        assertFalse(retry.decisionOption)
        assertTrue(ui.messages.indexOf(error) < ui.messages.indexOf(retry))
        assertTrue(ui.messages.none { it.body == "No messages yet." })
    }

    @Test
    fun `a genuinely empty session still says it has no messages`() {
        val ui = AppState(selectedSession = "s").threadUi()
        assertNull(ui.error)
        assertEquals("No messages yet.", ui.emptyText)
        assertTrue(ui.messages.isEmpty())
    }

    @Test
    fun `a pending load never claims emptiness and drops a stale failure retry`() {
        val ui =
            AppState(
                selectedSession = "s",
                sessionErrors = mapOf("s" to failure),
                threadLoading = true,
            ).threadUi()
        assertTrue(ui.loading)
        assertEquals("", ui.emptyText)
        assertTrue(ui.messages.isEmpty())
        assertTrue(ui.messages.none { it.action == RETRY_TRANSCRIPT_ACTION })
    }

    @Test
    fun `retry is reachable through the reader action model`() {
        val ui = AppState(selectedSession = "s", sessionErrors = mapOf("s" to failure)).threadUi()
        val rows = ui.messages.readerRows()
        val retry = rows.single { it.action == RETRY_TRANSCRIPT_ACTION }
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = rows
        var action: String? = null
        reader.onAction = { action = it }
        reader.focusOn(retry.id)
        assertNull(action)
        assertTrue(reader.activate())
        assertEquals(RETRY_TRANSCRIPT_ACTION, action)
    }

    @Test
    fun `failed load offers a new chat through the reader action model`() {
        val rows = AppState(selectedSession = "s", sessionErrors = mapOf("s" to failure)).threadUi().messages.readerRows()
        val alternative = rows.single { it.action == "new-chat" }
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = rows
        var action: String? = null
        reader.onAction = { action = it }
        reader.focusOn(alternative.id)
        assertNull(action)
        assertTrue(reader.activate())
        assertEquals("new-chat", action)
    }

    @Test
    fun `a failed tail refresh keeps loaded history and adds retry after it`() {
        val state =
            AppState(
                selectedSession = "s",
                messages = listOf(TranscriptMessage(1, "assistant", "earlier", null, null, null, null, null)),
                sessionErrors = mapOf("s" to failure),
                threadHasOlder = true,
            )
        val ui = state.threadUi()
        assertEquals(failure, ui.error)
        val loadedIndex = ui.messages.indexOfFirst { it.body == "earlier" }
        val errorIndex = ui.messages.indexOfFirst { it.kind == ThreadMessageKind.Error }
        val retryIndex = ui.messages.indexOfFirst { it.action == RETRY_TRANSCRIPT_ACTION }
        assertTrue(loadedIndex >= 0)
        assertTrue(errorIndex > loadedIndex)
        assertTrue(retryIndex > errorIndex)
        assertFalse(ui.loading)
    }

    @Test
    fun `a load in flight keeps loaded history and offers no retry`() {
        val state =
            AppState(
                selectedSession = "s",
                messages = listOf(TranscriptMessage(1, "assistant", "earlier", null, null, null, null, null)),
                sessionErrors = mapOf("s" to failure),
                threadLoading = true,
            )
        val ui = state.threadUi()
        assertEquals(listOf("earlier"), ui.messages.map { it.body })
        assertTrue(ui.messages.none { it.action == RETRY_TRANSCRIPT_ACTION })
        assertTrue(ui.messages.none { it.kind == ThreadMessageKind.Error })
        assertEquals("", ui.emptyText)
        assertTrue(ui.loadingOlder)
    }

    @Test
    fun `a failed load keeps live rows and offers retry above them`() {
        val state =
            AppState(
                selectedSession = "s",
                sessionErrors = mapOf("s" to failure),
                conversations =
                    mapOf(
                        "s" to
                            Conversation(
                                prompts = listOf(PendingPrompt("p", "hello", queued = false, status = PromptStatus.STARTED)),
                            ),
                    ),
            )
        val ui = state.threadUi()
        assertEquals("", ui.emptyText)
        val retryIndex = ui.messages.indexOfFirst { it.action == RETRY_TRANSCRIPT_ACTION }
        val liveIndex = ui.messages.indexOfFirst { it.id == "prompt:p" }
        assertTrue(retryIndex >= 0)
        assertTrue(liveIndex > retryIndex)
        assertEquals("hello", ui.messages[liveIndex].body)
    }
}
