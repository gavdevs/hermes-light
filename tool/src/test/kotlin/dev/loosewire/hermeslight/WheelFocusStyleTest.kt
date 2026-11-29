package dev.loosewire.hermeslight

import androidx.compose.ui.unit.dp
import dev.loosewire.hermeslight.ui.common.FRAMED_BLOCK_BORDER_WIDTH
import dev.loosewire.hermeslight.ui.common.FocusZone
import dev.loosewire.hermeslight.ui.common.wheelFocusStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WheelFocusStyleTest {
    @Test
    fun `composer selection fills the block and thickens its existing frame`() {
        val idle = wheelFocusStyle(FocusZone.Composer, focused = false)
        val focused = wheelFocusStyle(FocusZone.Composer, focused = true)
        assertEquals(0f, idle.washAlpha)
        assertEquals(FRAMED_BLOCK_BORDER_WIDTH, idle.borderWidth)
        assertTrue(focused.washAlpha > 0f && focused.washAlpha < 0.25f)
        assertTrue(focused.borderWidth > idle.borderWidth)
    }

    @Test
    fun `row selection shares the composer fill and frame but leaves idle rows unframed`() {
        val idle = wheelFocusStyle(FocusZone.Row, focused = false)
        val focused = wheelFocusStyle(FocusZone.Row, focused = true)
        assertEquals(0f, idle.washAlpha)
        assertEquals(0.dp, idle.borderWidth)
        assertTrue(focused.borderWidth > idle.borderWidth)
        assertEquals(wheelFocusStyle(FocusZone.Composer, focused = true), focused)
    }
}
