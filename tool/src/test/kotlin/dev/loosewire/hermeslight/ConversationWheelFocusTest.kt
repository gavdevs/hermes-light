package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Recomposer
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.ui.ConversationWheelFocus
import dev.loosewire.hermeslight.ui.HomeWheelFocus
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.ThreadPosition
import dev.loosewire.hermeslight.ui.ThreadUi
import dev.loosewire.hermeslight.ui.ThreadWheelFocus
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.common.threadRestoreTarget
import dev.loosewire.hermeslight.ui.readerRows
import dev.loosewire.hermeslight.ui.rememberConversationWheelFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ConversationWheelFocusTest {
    @Test
    fun `composer up selects the last real message instead of restoring an earlier row or reloading`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val reader = ThreadReader(LazyListState(), scope, mutableMapOf())
            val rows =
                listOf(
                    ThreadMessageUi("old", ThreadMessageKind.User, body = "question"),
                    ThreadMessageUi("new", ThreadMessageKind.Assistant, body = "answer"),
                ).readerRows()
            reader.messages = rows
            reader.focusOn("old")
            var home = HomeWheelFocus.Composer
            var thread = ThreadWheelFocus.Composer
            reader.onPositionChanged = { error("Focus transfer must not report a restored window") }
            reader.onAction = { error("Focus transfer must not activate a row") }
            reader.onActivate = { error("Focus transfer must not open another screen") }
            repeat(3) {
                reader.focusLast()
                home = home.previous(hasMessages = true)
                thread = thread.previous(hasMessages = true)
                assertEquals("new", reader.focusedMessage()?.id)
                assertEquals(HomeWheelFocus.Thread, home)
                assertEquals(ThreadWheelFocus.Thread, thread)
                home = home.next(hasMessages = true, hasStatus = false)
                thread = thread.next(hasMessages = true)
                assertEquals(HomeWheelFocus.Composer, home)
                assertEquals(ThreadWheelFocus.Composer, thread)
                assertEquals("new", reader.focusId)
                assertSame(rows, reader.messages)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `wheel selection skips visible expired cards in both directions and on restore`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val expired =
                toolClarifications(
                    hermesJson.parseToJsonElement(
                        """{"responses":[{"question":"Which?","choices_offered":["A","B"],
                        "status":"unanswered","user_response":null}],"outcome":"timed_out"}""",
                    ),
                ).single().rows(42, null, "clarify", null)
            val before = ThreadMessageUi("before", ThreadMessageKind.User, body = "question")
            val after = ThreadMessageUi("after", ThreadMessageKind.Assistant, body = "answer")
            val rows = listOf(before, expired, after, expired.copy(id = "trailing")).readerRows()
            val reader = ThreadReader(LazyListState(), scope, mutableMapOf())
            reader.messages = rows
            reader.focusOn(before.id)
            assertTrue(reader.moveFocus(forward = true))
            assertEquals(after.id, reader.focusId)
            assertFalse(reader.moveFocus(forward = true))
            assertTrue(reader.moveFocus(forward = false))
            assertEquals(before.id, reader.focusId)
            assertFalse(reader.moveFocus(forward = false))
            reader.focusLast()
            assertEquals(after.id, reader.focusId)
            reader.focusOn(expired.id)
            assertEquals(after.id, reader.focusId)
            assertEquals("Which?\nexpired — answer on desktop", reader.messages[1].body)
            val saved = threadRestoreTarget(rows, ThreadPosition(expired.id))
            assertEquals(1, saved?.index)
            assertEquals(after.id, saved?.id)
            assertEquals(after.id, threadRestoreTarget(rows, null)?.id)

            reader.messages = listOf(expired)
            reader.ensureFocus()
            assertNull(reader.focusId)
            assertNull(reader.focusedMessage())
            assertFalse(reader.activate())
            assertNull(threadRestoreTarget(reader.messages, null)?.id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `keyboard branch and draft changes preserve focus but another session or profile resets it`() {
        val applier =
            object : AbstractApplier<Unit>(Unit) {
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
        val recomposer = Recomposer(EmptyCoroutineContext)
        val composition = Composition(applier, recomposer)
        var current: ConversationWheelFocus? = null
        var readerMounts = 0
        var readerDisposals = 0

        fun render(
            state: ThreadUi,
            keyboardOpen: Boolean = false,
            profileVersion: Int = 0,
        ) {
            composition.setContent {
                val focus = rememberConversationWheelFocus(state, profileVersion)
                current = focus
                if (!keyboardOpen) {
                    DisposableEffect(Unit) {
                        readerMounts++
                        onDispose { readerDisposals++ }
                    }
                }
            }
        }
        try {
            val state =
                ThreadUi(
                    sessionId = "a",
                    composer = "existing draft",
                    messages = listOf(ThreadMessageUi("last", ThreadMessageKind.Assistant, body = "reply")),
                )
            render(state)
            val saved = current!!
            saved.home.value = saved.home.value.next(hasMessages = true, hasStatus = false)
            saved.thread.value = saved.thread.value.next(hasMessages = true)
            render(state, keyboardOpen = true)
            assertEquals(1, readerDisposals)
            assertSame(saved, current)
            render(state.copy(composer = "draft"))
            assertEquals(2, readerMounts)
            assertSame(saved, current)
            assertEquals(HomeWheelFocus.Composer, current.home.value)
            assertEquals(ThreadWheelFocus.Composer, current.thread.value)
            render(state.copy(composer = "draft"), keyboardOpen = true)
            assertEquals(2, readerDisposals)
            assertSame(saved, current)
            assertEquals(HomeWheelFocus.Composer, current.home.value)
            assertEquals(ThreadWheelFocus.Composer, current.thread.value)
            render(state.copy(composer = "draft"))
            assertEquals(3, readerMounts)
            assertSame(saved, current)
            assertEquals(HomeWheelFocus.Composer, current.home.value)
            assertEquals(ThreadWheelFocus.Composer, current.thread.value)
            render(state.copy(sessionId = "b"))
            assertNotSame(saved, current)
            assertEquals(HomeWheelFocus.Thread, current.home.value)
            assertEquals(ThreadWheelFocus.Thread, current.thread.value)
            val otherSession = current
            render(state.copy(sessionId = "b"), profileVersion = 1)
            assertNotSame(otherSession, current)
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
    }
}
