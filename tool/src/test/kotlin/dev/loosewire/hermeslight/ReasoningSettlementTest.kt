/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Host regression tests for reasoning-row settlement.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReasoningSettlementTest {
    private val placeholder = "(-_-) formulating..."

    private fun render(
        conversation: Conversation,
        messages: List<TranscriptMessage> = emptyList(),
    ): List<ThreadMessageUi> =
        AppState(
            selectedSession = "s",
            messages = messages,
            conversations = mapOf("s" to conversation),
        ).threadUi()
            .messages

    private fun reasoningBodies(rows: List<ThreadMessageUi>): List<String> =
        rows.filter { it.kind == ThreadMessageKind.Reasoning }.map { it.body }

    private fun active(placeholder: String = this.placeholder): Conversation =
        Conversation()
            .reduce(GatewayEvent.MessageStart("t1", "s"))
            .reduce(GatewayEvent.ReasoningDelta(placeholder, "s"))
            .reduce(GatewayEvent.MessageDelta("Answer", "s"))

    private fun stored(
        rowId: Int,
        role: String,
        text: String = "",
        reasoning: String? = null,
        type: String? = null,
    ): TranscriptMessage =
        TranscriptMessage(
            rowId = rowId,
            role = role,
            text = text,
            reasoning = reasoning,
            type = type,
            toolCallId = null,
            timestampEpochMs = null,
            displayKind = null,
        )

    @Test
    fun `active turn may show the gateway status line as live reasoning activity`() {
        assertEquals(listOf(placeholder), reasoningBodies(render(active())))
    }

    @Test
    fun `a completed turn collapses the status-only reasoning placeholder`() {
        val complete =
            active()
                .reduce(GatewayEvent.MessageComplete("Answer final", null, false, "s"))

        assertTrue(reasoningBodies(render(complete)).isEmpty())
        assertEquals("Answer final", render(complete).single { it.kind == ThreadMessageKind.Assistant }.body)

        val echoedStatus = active().reduce(GatewayEvent.MessageComplete("Answer", placeholder, false, "s"))
        assertTrue(reasoningBodies(render(echoedStatus)).isEmpty())
    }

    @Test
    fun `repeated status frames keep one status line and never stack`() {
        val streamed =
            active()
                .reduce(GatewayEvent.ReasoningDelta("(o_o) pondering...", "s"))
        assertEquals(listOf("(o_o) pondering..."), reasoningBodies(render(streamed)))

        val complete = streamed.reduce(GatewayEvent.MessageComplete("Answer", null, false, "s"))
        assertTrue(reasoningBodies(render(complete)).isEmpty())
    }

    @Test
    fun `cleared status frame removes the active placeholder`() {
        val cleared = active().reduce(GatewayEvent.ReasoningDelta("", "s"))
        assertTrue(reasoningBodies(render(cleared)).isEmpty())
    }

    @Test
    fun `status frames with spaced kawaii faces are recognised`() {
        val face = "( ˘⌣˘)♡ formulating..."
        val streamed =
            Conversation()
                .reduce(GatewayEvent.MessageStart("t1", "s"))
                .reduce(GatewayEvent.ReasoningDelta(face, "s"))
                .reduce(GatewayEvent.MessageDelta("Answer", "s"))
        assertEquals(listOf(face), reasoningBodies(render(streamed)))

        val complete = streamed.reduce(GatewayEvent.MessageComplete("Answer", null, false, "s"))
        assertTrue(reasoningBodies(render(complete)).isEmpty())
    }

    @Test
    fun `a status frame never joins a genuine reasoning trace`() {
        val streamed =
            active()
                .reduce(GatewayEvent.ReasoningDelta("Real trace", "s"))
                .reduce(GatewayEvent.ReasoningDelta("(o_o) pondering...", "s"))
                .reduce(GatewayEvent.ReasoningDelta("(x_x) musing...", "s"))
        assertEquals(listOf("Real trace"), reasoningBodies(render(streamed)))
    }

    @Test
    fun `message done and turn done settle the placeholder without a final reasoning frame`() {
        for (terminal in listOf(GatewayEvent.MessageDone("s"), GatewayEvent.Done("s"))) {
            val settled = active().reduce(terminal)
            assertTrue(reasoningBodies(render(settled)).isEmpty(), terminal.toString())
        }
    }

    @Test
    fun `reconnect reporting the session idle settles the placeholder`() {
        val idle = active().reduce(GatewayEvent.SessionStatus("idle", false, "s"))
        assertTrue(reasoningBodies(render(idle)).isEmpty())
        assertEquals("Answer", render(idle).single { it.kind == ThreadMessageKind.Assistant }.body)

        val reconnected =
            AppState(
                selectedSession = "s",
                liveSessions = setOf("s"),
                conversations = mapOf("s" to active()),
            ).reconcileActivity(active = emptySet(), changed = emptySet())
        assertTrue(reasoningBodies(reconnected.threadUi().messages).isEmpty())
        assertFalse(reconnected.threadUi().running)
    }

    @Test
    fun `a stale live flag cannot resurrect a settled placeholder`() {
        val complete = active().reduce(GatewayEvent.MessageComplete("Answer", null, false, "s"))
        val state =
            AppState(
                selectedSession = "s",
                liveSessions = setOf("s"),
                conversations = mapOf("s" to complete),
            )
        assertTrue(reasoningBodies(state.threadUi().messages).isEmpty())
    }

    @Test
    fun `final reasoning from the completion frame replaces the placeholder`() {
        val complete =
            active()
                .reduce(GatewayEvent.MessageComplete("Answer", "The final trace", false, "s"))
        assertEquals(listOf("The final trace"), reasoningBodies(render(complete)))
    }

    @Test
    fun `final reasoning keeps the text that streamed after the status line`() {
        val streamed =
            active()
                .reduce(GatewayEvent.ReasoningDelta("The real trace", "s"))
                .reduce(GatewayEvent.ReasoningDelta("continues", "s"))
        assertEquals(listOf("The real tracecontinues"), reasoningBodies(render(streamed)))

        val complete =
            streamed.reduce(GatewayEvent.MessageComplete("Answer", placeholder, false, "s"))
        assertEquals(listOf("The real tracecontinues"), reasoningBodies(render(complete)))
    }

    @Test
    fun `reasoning available only replaces a real trace when it carries one`() {
        val placeholderOnly =
            active().reduce(GatewayEvent.ReasoningAvailable(placeholder, "s"))
        assertEquals(listOf(placeholder), reasoningBodies(render(placeholderOnly)))

        val final =
            active()
                .reduce(GatewayEvent.ReasoningDelta("Streamed trace", "s"))
                .reduce(GatewayEvent.ReasoningAvailable(" Authoritative trace", "s"))
        assertEquals(listOf("Authoritative trace"), reasoningBodies(render(final)))

        val preserved =
            active()
                .reduce(GatewayEvent.ReasoningDelta("Streamed trace", "s"))
                .reduce(GatewayEvent.ReasoningAvailable(placeholder, "s"))
        assertEquals(listOf("Streamed trace"), reasoningBodies(render(preserved)))
    }

    @Test
    fun `a later turn starts with its own status line and settles on its own completion`() {
        val second =
            active()
                .reduce(GatewayEvent.MessageComplete("First answer", null, false, "s"))
                .reduce(GatewayEvent.MessageStart("t2", "s"))
                .reduce(GatewayEvent.ReasoningDelta(placeholder, "s"))
        assertEquals(listOf(placeholder), reasoningBodies(render(second)))

        val settled = second.reduce(GatewayEvent.MessageComplete("Second answer", null, false, "s"))
        assertTrue(reasoningBodies(render(settled)).isEmpty())
    }

    @Test
    fun `stored reasoning rows drop a status-only placeholder and keep genuine traces`() {
        val rows =
            render(
                Conversation(),
                listOf(
                    stored(1, "assistant", text = "first", reasoning = placeholder),
                    stored(2, "assistant", text = "second", reasoning = "Genuine trace"),
                    stored(3, "reasoning", text = placeholder, type = "reasoning"),
                    stored(4, "reasoning", text = "$placeholder Continued trace", type = "reasoning"),
                    stored(5, "assistant", text = "third", reasoning = "$placeholder Attached trace"),
                ),
            )

        assertEquals(listOf("Genuine trace", "Continued trace", "Attached trace"), reasoningBodies(rows))
        assertEquals(6, rows.size, "the status-only reasoning row leaves no empty row behind")
    }
}
