package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.Constraints
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.common.REASONING_CAPTION
import dev.loosewire.hermeslight.ui.common.REASONING_PREVIEW_LINES
import dev.loosewire.hermeslight.ui.common.TOOL_PREVIEW_LINES
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.common.blockTextConstraints
import dev.loosewire.hermeslight.ui.common.clampToMeasuredLines
import dev.loosewire.hermeslight.ui.common.defaultBlockExpanded
import dev.loosewire.hermeslight.ui.toolCaption
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ToolRowsTest {
    @Test
    fun `measured line count clamps to three lines and reports the exact remainder`() {
        val clamp = clampToMeasuredLines(lineCount = 12, collapsedLines = TOOL_PREVIEW_LINES, expanded = false)
        assertEquals(3, clamp.shownLines)
        assertEquals(9, clamp.hiddenLines)

        val expanded = clampToMeasuredLines(lineCount = 12, collapsedLines = TOOL_PREVIEW_LINES, expanded = true)
        assertEquals(12, expanded.shownLines)
        assertEquals(0, expanded.hiddenLines)

        val fits = clampToMeasuredLines(lineCount = 2, collapsedLines = TOOL_PREVIEW_LINES, expanded = false)
        assertEquals(2, fits.shownLines)
        assertEquals(0, fits.hiddenLines)
    }

    // Policy coverage only: no Android UI runtime is configured for actual glyph/layout proof.
    @Test
    fun `long unbroken output is measured at viewport width with room to wrap vertically`() {
        val constraints = blockTextConstraints(Constraints(maxWidth = 350, maxHeight = 100))
        assertTrue(constraints.hasBoundedWidth)
        assertEquals(350, constraints.maxWidth)
        assertFalse(constraints.hasBoundedHeight)
    }

    @Test
    fun `reasoning default follows measured lines rather than a text estimate`() {
        assertTrue(defaultBlockExpanded(ThreadMessageKind.Reasoning, REASONING_PREVIEW_LINES))
        assertFalse(defaultBlockExpanded(ThreadMessageKind.Reasoning, REASONING_PREVIEW_LINES + 1))
        assertFalse(defaultBlockExpanded(ThreadMessageKind.Tool, 1))
        assertFalse(defaultBlockExpanded(ThreadMessageKind.Reasoning, measuredLines = 12))
    }

    @Test
    fun `block captions keep the tool name, outcome and reasoning label`() {
        val tool = ThreadMessageUi("tool", ThreadMessageKind.Tool, toolName = "terminal", toolOutcome = "ok")
        assertEquals("TERMINAL · OK", tool.toolCaption())
        assertEquals("TOOL", tool.copy(toolName = null, toolOutcome = null).toolCaption())
        assertEquals("· reasoning", REASONING_CAPTION)
    }

    @Test
    fun `live terminal activity keeps its actual tool name in the caption`() {
        val conversation =
            Conversation().reduce(
                dev.loosewire.hermeslight.net.GatewayEvent.Tool(
                    dev.loosewire.hermeslight.net.ToolPhase.START,
                    "terminal",
                    "pwd",
                    "session",
                ),
            )
        val tool = conversation.liveRows().single { it.kind == ThreadMessageKind.Tool }
        assertEquals("TERMINAL", tool.toolCaption())
    }

    @Test
    fun `tool and reasoning blocks toggle both ways and keep an explicit override`() {
        val tool =
            ThreadMessageUi(
                "tool",
                ThreadMessageKind.Tool,
                body = "one\ntwo\nthree\nfour",
                toolName = "terminal",
                toolOutcome = "ok",
            )
        val longReasoning =
            ThreadMessageUi(
                "reason",
                ThreadMessageKind.Reasoning,
                body = (1..8).joinToString("\n") { "line $it" },
            )
        val shortReasoning =
            ThreadMessageUi("short", ThreadMessageKind.Reasoning, body = "one\ntwo")
        val reader = reader(tool, longReasoning, shortReasoning)
        reader.recordBlockLines(tool.id, 4)
        reader.recordBlockLines(longReasoning.id, 8)
        reader.recordBlockLines(shortReasoning.id, 2)
        var screenOpened = 0
        reader.onActivate = { screenOpened++ }

        assertFalse(reader.isExpanded(tool))
        assertFalse(reader.isExpanded(longReasoning))
        assertTrue(reader.isExpanded(shortReasoning))

        reader.focusOn(tool.id)
        assertTrue(reader.activate())
        assertTrue(reader.isExpanded(tool))
        assertTrue(reader.activate())
        assertFalse(reader.isExpanded(tool))

        reader.focusOn(longReasoning.id)
        assertTrue(reader.activate())
        assertTrue(reader.isExpanded(longReasoning))
        assertTrue(reader.activate())
        assertFalse(reader.isExpanded(longReasoning))

        reader.focusOn(shortReasoning.id)
        assertTrue(reader.activate())
        assertFalse(reader.isExpanded(shortReasoning))
        // A later measurement cannot reopen a block the user explicitly collapsed.
        reader.recordBlockLines(shortReasoning.id, 9)
        assertFalse(reader.isExpanded(shortReasoning))
        assertTrue(reader.activate())
        assertTrue(reader.isExpanded(shortReasoning))

        assertEquals(0, screenOpened)
    }

    @Test
    fun `reasoning default changes with measurement until the user overrides it`() {
        val reasoning =
            ThreadMessageUi(
                "reason",
                ThreadMessageKind.Reasoning,
                body = (1..2).joinToString("\n") { "line $it" },
            )
        val reader = reader(reasoning)
        reader.recordBlockLines(reasoning.id, 2)
        assertTrue(reader.isExpanded(reasoning))
        reader.recordBlockLines(reasoning.id, 9)
        assertFalse(reader.isExpanded(reasoning))
    }

    private fun reader(vararg messages: ThreadMessageUi): ThreadReader {
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = messages.toList()
        return reader
    }
}
