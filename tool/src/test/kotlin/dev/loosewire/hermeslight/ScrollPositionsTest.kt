package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import dev.loosewire.hermeslight.ui.HomeWheelFocus
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.ThreadWheelFocus
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.common.rememberTopListState
import dev.loosewire.hermeslight.ui.common.threadRestoreTarget
import dev.loosewire.hermeslight.ui.wheelRowAfter
import dev.loosewire.hermeslight.ui.wheelRowBefore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ScrollPositionsTest {
    private fun rows(count: Int) = List(count) { ThreadMessageUi("$it", ThreadMessageKind.Assistant, body = "message $it") }

    @Test
    fun `first loaded window requests latest before layout and attached refresh stays at latest`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val list = LazyListState()
            val reader = ThreadReader(list, scope, mutableMapOf())
            reader.updateMessages(emptyList())
            reader.updateMessages(rows(20))
            assertEquals(19, list.firstVisibleItemIndex)
            assertEquals(19, threadRestoreTarget(reader.messages)?.index)
            assertFalse(reader.showLatest)
            list.requestScrollToItem(19, 52)
            reader.updateMessages(rows(20))
            assertEquals(52, list.firstVisibleItemScrollOffset, "unchanged messages while typing must not reset the viewport")
            // A replacement window, including a changed first row, must not reapply the old anchor.
            reader.updateMessages(rows(24).drop(3))
            assertEquals(20, list.firstVisibleItemIndex)
            assertEquals("23", reader.focusId)
            assertFalse(reader.showLatest)
            // Completion replaces a streaming row with a delivered row at the same position.
            reader.updateMessages(reader.messages.dropLast(1) + ThreadMessageUi("done", ThreadMessageKind.Assistant, body = "delivered"))
            assertEquals(20, list.firstVisibleItemIndex)
            assertTrue(reader.followingLatest)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `detached refresh preserves viewport and jump selects latest and resumes following`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val list = LazyListState()
            val reader = ThreadReader(list, scope, mutableMapOf())
            reader.updateMessages(rows(20))
            reader.observeScroll(atBottom = false, scrolling = true)
            list.requestScrollToItem(4, 17)
            reader.focusOn("4")
            assertTrue(reader.showLatest)
            reader.updateMessages(rows(22))
            assertEquals(4, list.firstVisibleItemIndex)
            assertEquals(17, list.firstVisibleItemScrollOffset)
            assertEquals("4", reader.focusId)
            reader.jumpToLatest()
            assertEquals(21, list.firstVisibleItemIndex)
            assertEquals("21", reader.focusId)
            assertFalse(reader.showLatest)
            reader.updateMessages(rows(23))
            assertEquals(22, list.firstVisibleItemIndex)
            reader.observeScroll(atBottom = false, scrolling = true)
            reader.observeScroll(atBottom = true, scrolling = true)
            assertFalse(reader.showLatest)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `jump target is wheel reachable without replacing composer navigation`() {
        assertEquals(ThreadWheelFocus.Send, ThreadWheelFocus.Composer.next(hasMessages = true, hasLatest = true))
        assertEquals(HomeWheelFocus.Send, HomeWheelFocus.Composer.next(hasMessages = true, hasStatus = false, hasLatest = true))
        assertEquals(ThreadWheelFocus.Latest, ThreadWheelFocus.Send.next(hasMessages = true, hasLatest = true))
        assertEquals(HomeWheelFocus.Latest, HomeWheelFocus.Send.next(hasMessages = true, hasStatus = false, hasLatest = true))
        assertEquals(ThreadWheelFocus.Thread, ThreadWheelFocus.Send.next(hasMessages = true))
        assertEquals(HomeWheelFocus.Menu, HomeWheelFocus.Send.next(hasMessages = true, hasStatus = false))
    }

    @Test
    fun `thread and list boundary steps never wrap`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val reader = ThreadReader(LazyListState(), scope, mutableMapOf())
            reader.updateMessages(rows(3))
            reader.focusOn("2")
            repeat(10) { assertFalse(reader.moveFocus(forward = true)) }
            assertEquals("2", reader.focusId)
            reader.focusOn("0")
            repeat(10) { assertFalse(reader.moveFocus(forward = false)) }
            assertEquals("0", reader.focusId)
            assertEquals(2, wheelRowAfter(2, 2))
            assertEquals(0, wheelRowBefore(0))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `sessions and bots viewport resets to zero on every return and profile change`() {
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
        var current: LazyListState? = null

        fun render(
            profile: String?,
            revision: Int,
        ) {
            composition.setContent { current = rememberTopListState(profile, revision) }
        }
        try {
            for (destination in listOf("sessions", "bots")) {
                render(destination, 1)
                val first = current!!
                assertEquals(0, first.firstVisibleItemIndex)
                first.requestScrollToItem(8, 19)
                render(destination, 1)
                assertSame(first, current)
                assertEquals(8, current!!.firstVisibleItemIndex)
                render(destination, 2)
                assertNotSame(first, current)
                assertEquals(0, current!!.firstVisibleItemIndex)
                assertEquals(0, current!!.firstVisibleItemScrollOffset)
                current!!.requestScrollToItem(4, 9)
                render("other-$destination", 2)
                assertEquals(0, current!!.firstVisibleItemIndex)
            }
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
    }
}
