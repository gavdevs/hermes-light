package dev.loosewire.hermeslight.hw

import dev.loosewire.hermeslight.ui.ThreadWheelFocus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WheelTurnFilterTest {
    @Test
    fun `ten notches across 300 ms move only one list row`() {
        val filter = WheelTurnFilter()
        var row = 0
        repeat(10) { index ->
            if (filter.accept(-1, index * 300L / 9, WheelTurnSensitivity.Row)) row++
        }
        assertEquals(1, row)
    }

    @Test
    fun `two notches separated by a pause each move one row`() {
        val filter = WheelTurnFilter()
        assertTrue(filter.accept(1, 0, WheelTurnSensitivity.Row))
        assertTrue(filter.accept(1, 120, WheelTurnSensitivity.Row))
    }

    @Test
    fun `a single stray composer notch does not leave the input or accumulate across pauses`() {
        val filter = WheelTurnFilter()
        var focus = ThreadWheelFocus.Composer
        for (time in listOf(0L, 200L)) {
            if (filter.accept(-1, time, WheelTurnSensitivity.Deliberate)) focus = focus.next(hasMessages = true)
        }
        assertEquals(ThreadWheelFocus.Composer, focus)
    }

    @Test
    fun `a deliberate composer burst moves one control only`() {
        val filter = WheelTurnFilter()
        var focus = ThreadWheelFocus.Composer
        repeat(10) { index ->
            if (filter.accept(-1, index * 40L, WheelTurnSensitivity.Deliberate)) focus = focus.next(hasMessages = true)
        }
        assertEquals(ThreadWheelFocus.Send, focus)
    }

    @Test
    fun `entering composer on a leading thread notch cannot spend the same burst again`() {
        val filter = WheelTurnFilter()
        assertTrue(filter.accept(-1, 0, WheelTurnSensitivity.Row))
        assertFalse(filter.accept(-1, 40, WheelTurnSensitivity.Deliberate))
        assertFalse(filter.accept(-1, 80, WheelTurnSensitivity.Deliberate))
        assertFalse(filter.accept(-1, 200, WheelTurnSensitivity.Deliberate))
        assertTrue(filter.accept(-1, 240, WheelTurnSensitivity.Deliberate))
        assertFalse(filter.accept(-1, 280, WheelTurnSensitivity.Row))
    }

    @Test
    fun `a reversal does not form a deliberate pair or unspend the burst`() {
        val filter = WheelTurnFilter()
        assertFalse(filter.accept(1, 0, WheelTurnSensitivity.Deliberate))
        assertFalse(filter.accept(-1, 40, WheelTurnSensitivity.Deliberate))
        assertTrue(filter.accept(-1, 80, WheelTurnSensitivity.Deliberate))
        assertFalse(filter.accept(1, 120, WheelTurnSensitivity.Deliberate))
        assertFalse(filter.accept(1, 160, WheelTurnSensitivity.Deliberate))
    }

    @Test
    fun `90 ms is still the same burst but a longer gap starts another`() {
        val filter = WheelTurnFilter()
        assertTrue(filter.accept(-1, 0, WheelTurnSensitivity.Row))
        assertFalse(filter.accept(-1, 90, WheelTurnSensitivity.Row))
        assertFalse(filter.accept(-1, 180, WheelTurnSensitivity.Row))
        assertTrue(filter.accept(-1, 271, WheelTurnSensitivity.Row))
    }

    @Test
    fun `listening cancellation bypasses a spent navigation burst`() {
        val filter = WheelTurnFilter()
        assertTrue(filter.accept(-1, 0, WheelTurnSensitivity.Row))
        assertTrue(filter.accept(-1, 40, WheelTurnSensitivity.Immediate))
        assertTrue(filter.accept(1, 50, WheelTurnSensitivity.Immediate))
    }
}
