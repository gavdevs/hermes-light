package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.ui.HomeWheelFocus
import dev.loosewire.hermeslight.ui.ThreadWheelFocus
import dev.loosewire.hermeslight.ui.loadsOlderOnWheelUp
import dev.loosewire.hermeslight.ui.wheelRowAfter
import dev.loosewire.hermeslight.ui.wheelRowBefore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeWheelFocusTest {
    @Test
    fun `Home composer thread composer round trip never wraps to the top`() {
        for (hasStatus in listOf(false, true)) {
            val thread = HomeWheelFocus.Composer.previous(hasMessages = true)
            assertEquals(HomeWheelFocus.Thread, thread)
            assertEquals(HomeWheelFocus.Thread, thread.previous(hasMessages = true))
            val composer = thread.next(hasMessages = true, hasStatus = hasStatus)
            assertEquals(HomeWheelFocus.Composer, composer)
            assertEquals(HomeWheelFocus.Send, composer.next(hasMessages = true, hasStatus = hasStatus))
        }
    }

    @Test
    fun `Home keeps its other states for explicit entry`() {
        assertEquals(HomeWheelFocus.Thread, HomeWheelFocus.Composer.previous(hasMessages = true))
        assertEquals(HomeWheelFocus.Model, HomeWheelFocus.Send.previous(hasMessages = true))
        assertEquals(HomeWheelFocus.Stop, HomeWheelFocus.Send.previous(hasMessages = true, running = true))
        assertEquals(
            HomeWheelFocus.Menu,
            HomeWheelFocus.Send.next(hasMessages = true, hasStatus = false),
        )
        assertEquals(
            HomeWheelFocus.Status,
            HomeWheelFocus.Menu.next(hasMessages = true, hasStatus = true),
        )
        assertEquals(HomeWheelFocus.Menu, HomeWheelFocus.Status.previous(hasMessages = true))
    }

    @Test
    fun `chrome row reaches the model picker and a conditional stop`() {
        assertEquals(HomeWheelFocus.Model, HomeWheelFocus.Attach.next(hasMessages = true, hasStatus = false))
        assertEquals(HomeWheelFocus.Send, HomeWheelFocus.Model.next(hasMessages = true, hasStatus = false))
        assertEquals(HomeWheelFocus.Stop, HomeWheelFocus.Model.next(hasMessages = true, hasStatus = false, running = true))
        assertEquals(HomeWheelFocus.Send, HomeWheelFocus.Stop.next(hasMessages = true, hasStatus = false, running = true))
        assertEquals(HomeWheelFocus.Model, HomeWheelFocus.Stop.previous(hasMessages = true, running = true))

        assertEquals(ThreadWheelFocus.Model, ThreadWheelFocus.Attach.next(hasMessages = true))
        assertEquals(ThreadWheelFocus.Send, ThreadWheelFocus.Model.next(hasMessages = true))
        assertEquals(ThreadWheelFocus.Stop, ThreadWheelFocus.Model.next(hasMessages = true, running = true))
        assertEquals(ThreadWheelFocus.Send, ThreadWheelFocus.Stop.next(hasMessages = true, running = true))
        assertEquals(ThreadWheelFocus.Stop, ThreadWheelFocus.Send.previous(hasMessages = true, running = true))
        val afterStop = ThreadWheelFocus.Stop.next(hasMessages = true, running = true)
        assertEquals(ThreadWheelFocus.Thread, afterStop.next(hasMessages = true, running = true))
        assertEquals(ThreadWheelFocus.Composer, ThreadWheelFocus.Thread.next(hasMessages = true, running = true))
    }

    @Test
    fun `empty Home cycles composer chrome Send and Menu without entering the transcript`() {
        var focus = HomeWheelFocus.Composer
        focus = focus.previous(hasMessages = false)
        assertEquals(HomeWheelFocus.Attach, focus)
        focus = focus.next(hasMessages = false, hasStatus = false)
        assertEquals(HomeWheelFocus.Model, focus)
        focus = focus.next(hasMessages = false, hasStatus = false)
        assertEquals(HomeWheelFocus.Send, focus)
        focus = focus.next(hasMessages = false, hasStatus = false)
        assertEquals(HomeWheelFocus.Menu, focus)
        focus = focus.next(hasMessages = false, hasStatus = false)
        assertEquals(HomeWheelFocus.Composer, focus)
    }

    @Test
    fun `empty Home can reach a pending status and return to the composer`() {
        val status = HomeWheelFocus.Menu.next(hasMessages = false, hasStatus = true)
        assertEquals(HomeWheelFocus.Status, status)
        assertEquals(HomeWheelFocus.Menu, status.previous(hasMessages = false))
        assertEquals(HomeWheelFocus.Composer, status.next(hasMessages = false, hasStatus = true))
    }

    @Test
    fun `Menu and status enter the transcript only when messages exist`() {
        assertEquals(
            HomeWheelFocus.Thread,
            HomeWheelFocus.Menu.next(hasMessages = true, hasStatus = false),
        )
        assertEquals(
            HomeWheelFocus.Thread,
            HomeWheelFocus.Status.next(hasMessages = true, hasStatus = true),
        )
        assertEquals(
            HomeWheelFocus.Composer,
            HomeWheelFocus.Menu.next(hasMessages = false, hasStatus = false),
        )
    }

    @Test
    fun `Thread composer thread composer round trip stops at the oldest row`() {
        val thread = ThreadWheelFocus.Composer.previous(hasMessages = true)
        assertEquals(ThreadWheelFocus.Thread, thread)
        assertEquals(ThreadWheelFocus.Thread, thread.previous(hasMessages = true))
        val composer = thread.next(hasMessages = true)
        assertEquals(ThreadWheelFocus.Composer, composer)
        assertEquals(ThreadWheelFocus.Send, composer.next(hasMessages = true))
    }

    @Test
    fun `Thread screen cycle enters the transcript only when messages exist`() {
        assertEquals(ThreadWheelFocus.Model, ThreadWheelFocus.Send.previous(hasMessages = true))
        assertEquals(ThreadWheelFocus.Attach, ThreadWheelFocus.Composer.previous(hasMessages = false))
        assertEquals(ThreadWheelFocus.Send, ThreadWheelFocus.Composer.next(hasMessages = false))
        assertEquals(
            ThreadWheelFocus.Composer,
            ThreadWheelFocus.Send.next(hasMessages = false),
        )
        assertEquals(ThreadWheelFocus.Thread, ThreadWheelFocus.Composer.previous(hasMessages = true))
        assertEquals(ThreadWheelFocus.Thread, ThreadWheelFocus.Send.next(hasMessages = true))
    }

    @Test
    fun `plus and attachment removal stay reachable through the model chrome`() {
        assertEquals(ThreadWheelFocus.Attachments, ThreadWheelFocus.Model.previous(true, hasAttachments = true))
        assertEquals(ThreadWheelFocus.Attach, ThreadWheelFocus.Attachments.previous(true, hasAttachments = true))
        assertEquals(ThreadWheelFocus.Thread, ThreadWheelFocus.Attach.previous(true))
        assertEquals(ThreadWheelFocus.Attach, ThreadWheelFocus.Attach.previous(false))
        assertEquals(ThreadWheelFocus.Attachments, ThreadWheelFocus.Attach.next(false, hasAttachments = true))
        assertEquals(ThreadWheelFocus.Model, ThreadWheelFocus.Attachments.next(false, hasAttachments = true))
        assertEquals(HomeWheelFocus.Attachments, HomeWheelFocus.Model.previous(true, hasAttachments = true))
        assertEquals(HomeWheelFocus.Attach, HomeWheelFocus.Attachments.previous(true, hasAttachments = true))
        assertEquals(HomeWheelFocus.Thread, HomeWheelFocus.Attach.previous(true))
        assertEquals(HomeWheelFocus.Attachments, HomeWheelFocus.Attach.next(false, false, hasAttachments = true))
        assertEquals(HomeWheelFocus.Model, HomeWheelFocus.Attachments.next(false, false, hasAttachments = true))
    }

    @Test
    fun `older paging needs the oldest end and the server flag`() {
        assertTrue(loadsOlderOnWheelUp(moveHandled = false, hasOlder = true))
        assertFalse(loadsOlderOnWheelUp(moveHandled = false, hasOlder = false))
        assertFalse(loadsOlderOnWheelUp(moveHandled = true, hasOlder = true))
        assertFalse(loadsOlderOnWheelUp(moveHandled = true, hasOlder = false))
    }

    @Test
    fun `row focus stops at the first row instead of wrapping`() {
        assertEquals(0, wheelRowBefore(row = 0, firstRow = 0))
        assertEquals(-2, wheelRowBefore(row = -2, firstRow = -2))
        assertEquals(2, wheelRowBefore(row = 3, firstRow = 0))
        assertEquals(-1, wheelRowBefore(row = 0, firstRow = -2))
    }

    @Test
    fun `row focus stops at the last row instead of wrapping`() {
        assertEquals(5, wheelRowAfter(row = 5, lastRow = 5))
        assertEquals(2, wheelRowAfter(row = 1, lastRow = 5))
        assertEquals(7, wheelRowAfter(row = 7, lastRow = 7))
    }

    @Test
    fun `Sessions rows stop between Search and the Bots footer`() {
        val firstRow = -2
        val lastRow = 7
        assertEquals(firstRow, wheelRowBefore(firstRow, firstRow))
        assertEquals(-1, wheelRowAfter(firstRow, lastRow))
        assertEquals(lastRow, wheelRowAfter(lastRow, lastRow))
    }

    @Test
    fun `Menu and Bots rows stop at their own ends`() {
        assertEquals(0, wheelRowBefore(0))
        assertEquals(0, wheelRowBefore(0, firstRow = 0))
        assertEquals(5, wheelRowAfter(5, lastRow = 5))
        assertEquals(6, wheelRowAfter(5, lastRow = 6))
        assertEquals(6, wheelRowAfter(6, lastRow = 6))
    }
}
