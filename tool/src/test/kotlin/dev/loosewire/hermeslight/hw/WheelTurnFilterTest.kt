package dev.loosewire.hermeslight.hw

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The filter is a pass-through (see its KDoc): every notch is one step, because burst coalescing made
 * scrolling feel glitchy on the phone and the owner asked for the previous behaviour back.
 */
class WheelTurnFilterTest {
    @Test
    fun `every notch in a fast burst is accepted`() {
        val filter = WheelTurnFilter()
        val accepted = (0 until 10).count { index -> filter.accept(-1, index * 30L, WheelTurnSensitivity.Row) }
        assertEquals(10, accepted)
    }

    @Test
    fun `composer notches are accepted individually`() {
        val filter = WheelTurnFilter()
        val accepted = (0 until 4).count { index -> filter.accept(1, index * 20L, WheelTurnSensitivity.Deliberate) }
        assertEquals(4, accepted)
    }

    @Test
    fun `listening cancellation is accepted`() {
        val filter = WheelTurnFilter()
        assertEquals(true, filter.accept(1, 0L, WheelTurnSensitivity.Immediate))
    }
}
