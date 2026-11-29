package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.MessageWindow
import dev.loosewire.hermeslight.data.TranscriptMessage
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThreadTranscriptTest {
    @Test
    fun `paging stops at both response boundaries even with a full window`() =
        runBlocking {
            val fixture = Fixture(window(1, 2, 3))
            fixture.reader.open("session", null)
            fixture.reader.page(older = true)
            fixture.reader.page(older = false)
            assertEquals(1, fixture.latestCalls)
            assertEquals(emptyList(), fixture.anchors)
            assertFalse(fixture.state.threadHasOlder)
            assertFalse(fixture.state.threadHasNewer)
        }

    @Test
    fun `older and newer stop requesting after their last server window`() =
        runBlocking {
            val fixture = Fixture(window(3, 4, older = true, newer = true))
            fixture.reader.open("session", null)
            fixture.around = window(1, 2, 3, newer = true)
            fixture.reader.page(older = true)
            fixture.reader.page(older = true)
            fixture.around = window(4, 5, 6, older = true)
            fixture.reader.page(older = false)
            fixture.reader.page(older = false)
            assertEquals(listOf(3, 4), fixture.anchors)
            assertEquals((1..6).toList(), fixture.state.messages.map { it.rowId })
            assertFalse(fixture.state.threadHasOlder)
            assertFalse(fixture.state.threadHasNewer)
        }

    @Test
    fun `server flags are retained when an overlapping page adds no rows`() =
        runBlocking {
            val fixture = Fixture(window(3, 4, older = true, newer = true))
            fixture.reader.open("session", null)
            fixture.around = window(3, 4, older = true, newer = true)
            fixture.reader.page(older = true)
            fixture.reader.page(older = false)
            assertEquals(listOf(3, 4), fixture.anchors)
            assertTrue(fixture.state.threadHasOlder)
            assertTrue(fixture.state.threadHasNewer)
        }

    @Test
    fun `REST replaces overlapping rows rather than retaining stale text or duplicates`() {
        val initial =
            AppState(
                messages = listOf(message(1), message(2), message(3), message(3), message(4), message(5)),
                threadHasOlder = false,
                threadHasNewer = true,
            )
        val response =
            MessageWindow(
                listOf(message(2, "corrected"), message(4, "replacement"), message(4, "replacement")),
                hasOlder = true,
                hasNewer = true,
                total = null,
            )
        val reconciled = initial.reconcileTranscript(response)
        assertEquals(listOf(1, 2, 4, 5), reconciled.messages.map { it.rowId })
        assertEquals(listOf("row 1", "corrected", "replacement", "row 5"), reconciled.messages.map { it.text })
        assertFalse(reconciled.threadHasOlder)
        assertTrue(reconciled.threadHasNewer)
    }

    @Test
    fun `opening the same thread repairs missing rows without dropping loaded older history`() =
        runBlocking {
            val fixture = Fixture(window(3, 4, 5, older = true))
            fixture.state =
                fixture.state.copy(
                    messages = listOf(message(1), message(2), message(3, "stale"), message(5)),
                )
            fixture.reader.open("session", null)
            assertEquals((1..5).toList(), fixture.state.messages.map { it.rowId })
            assertEquals("row 3", fixture.state.messages[2].text)
        }

    @Test
    fun `a gapped around response refetches the exact window once`() =
        runBlocking {
            val fixture = Fixture(window(4, 5, older = true))
            fixture.reader.open("session", null)
            fixture.around = window(1, 3, 4, newer = true)
            fixture.onAround = { fixture.around = window(1, 2, 3, 4, newer = true) }
            fixture.reader.page(older = true)
            assertEquals(listOf(4, 4), fixture.anchors)
            assertEquals((1..5).toList(), fixture.state.messages.map { it.rowId })
        }

    @Test
    fun `persistent gaps retry only once and synthetic ids do not imply gaps`() =
        runBlocking {
            val fixture = Fixture(window(1, 3))
            fixture.reader.open("session", null)
            assertEquals(2, fixture.latestCalls)
            assertEquals(listOf(1, 3), fixture.state.messages.map { it.rowId })
            fixture.latest = window(-2, -5)
            fixture.reader.open("session", null)
            assertEquals(3, fixture.latestCalls)
            assertEquals(listOf(-2, -5), fixture.state.messages.map { it.rowId })
        }

    @Test
    fun `reconnect replaces the remembered window and reconciles a completed live reply`() =
        runBlocking {
            val fixture = Fixture(window(1, 2))
            fixture.reader.open("session", 2)
            fixture.state =
                fixture.state.copy(
                    conversations = mapOf("session" to Conversation(stream = LiveReply("finished", streaming = false))),
                )
            fixture.around = window(1, 2, 3)
            fixture.reader.open("session", 2)
            fixture.reader.open("session", 2)
            assertEquals(listOf(2, 2, 2), fixture.anchors)
            assertEquals(listOf(1, 2, 3), fixture.state.messages.map { it.rowId })
            assertNull(fixture.state.conversations["session"]?.stream)
        }

    @Test
    fun `a response for a session left during the request cannot replace its successor`() =
        runBlocking {
            val fixture = Fixture(window(1, 2))
            fixture.onAround = { fixture.state = AppState(selectedSession = "other", messages = listOf(message(20))) }
            fixture.reader.open("session", 1)
            assertEquals("other", fixture.state.selectedSession)
            assertEquals(listOf(20), fixture.state.messages.map { it.rowId })
        }

    @Test
    fun `reconnect bridges disjoint latest and loaded windows before clearing newer`() =
        runBlocking {
            val fixture = Fixture(window(1, 2, 3))
            fixture.reader.open("session", null)
            fixture.latest = window(8, 9, 10, older = true)
            fixture.around = window(6, 7, 8, 9, older = true, newer = true)
            fixture.onAround = { fixture.around = window(3, 4, 5, 6, older = true, newer = true) }
            fixture.reader.open("session", null)
            assertEquals(listOf(8, 6), fixture.anchors)
            assertEquals((1..10).toList(), fixture.state.messages.map { it.rowId })
            assertFalse(fixture.state.threadHasOlder)
            assertFalse(fixture.state.threadHasNewer)
        }

    @Test
    fun `a disjoint latest response with no older history discards obsolete prefix without fetching`() =
        runBlocking {
            val fixture = Fixture(window(1, 2, 3))
            fixture.reader.open("session", null)
            fixture.latest = window(8, 9, 10)
            fixture.reader.open("session", null)
            assertEquals(emptyList(), fixture.anchors)
            assertEquals(listOf(8, 9, 10), fixture.state.messages.map { it.rowId })
            assertFalse(fixture.state.threadHasOlder)
        }

    @Test
    fun `a bridge that does not advance fails without looping or installing an unreachable gap`() =
        runBlocking {
            val fixture = Fixture(window(1, 2, 3))
            fixture.reader.open("session", null)
            fixture.latest = window(8, 9, 10, older = true)
            fixture.around = window(8, 9, 10, older = true)
            assertFailsWith<IllegalStateException> { fixture.reader.open("session", null) }
            assertEquals(listOf(8), fixture.anchors)
            assertEquals(listOf(1, 2, 3), fixture.state.messages.map { it.rowId })
        }

    @Test
    fun `healthy thread load does not inherit a stale session error`() =
        runBlocking {
            val fixture = Fixture(window(1))
            val missing = "Not found on the dashboard (HTTP 404)"
            fixture.state = fixture.state.withSessionError("stale", missing)
            fixture.reader.open("session", null)

            val rendered = fixture.state.threadUi()
            assertEquals("row 1", rendered.messages.single().body)
            assertNull(rendered.error)
            assertEquals(missing, fixture.state.sessionErrors["stale"])
            assertEquals(
                missing,
                fixture.state
                    .copy(selectedSession = "stale")
                    .threadUi()
                    .error,
            )
        }

    @Test
    fun `successful reopen clears only that session request error`() =
        runBlocking {
            val fixture = Fixture(window(1))
            fixture.state =
                fixture.state
                    .withSessionError("session", "Not found on the dashboard (HTTP 404)")
                    .withSessionError("other", "Dashboard unavailable")
            assertEquals("Not found on the dashboard (HTTP 404)", fixture.state.threadUi().error)

            fixture.reader.open("session", null)

            assertNull(fixture.state.threadUi().error)
            assertEquals(mapOf("other" to "Dashboard unavailable"), fixture.state.sessionErrors)
        }

    @Test
    fun `new chat cannot acquire a late failure from the previously selected session`() {
        val created =
            AppState(selectedSession = "stale")
                .openCreatedSession("new")
                .withSessionError("stale", "Not found on the dashboard (HTTP 404)")
        assertEquals("new", created.threadUi().sessionId)
        assertNull(created.threadUi().error)
        assertEquals("Not found on the dashboard (HTTP 404)", created.copy(selectedSession = "stale").threadUi().error)
    }

    private class Fixture(
        var latest: MessageWindow,
    ) {
        var state = AppState(selectedSession = "session")
        var around = latest
        var latestCalls = 0
        val anchors = mutableListOf<Int>()
        var onAround: () -> Unit = {}
        val reader =
            ThreadTranscript(
                state = { state },
                update = { transform -> state = transform(state) },
                latest = {
                    latestCalls++
                    latest
                },
                around = { _, row ->
                    anchors += row
                    val response = around
                    onAround()
                    response
                },
            )
    }
}

private fun window(
    vararg ids: Int,
    older: Boolean = false,
    newer: Boolean = false,
): MessageWindow = MessageWindow(ids.map { message(it) }, older, newer, null)

private fun message(
    id: Int,
    text: String = "row $id",
): TranscriptMessage = TranscriptMessage(id, "assistant", text, null, null, null, null, null)
