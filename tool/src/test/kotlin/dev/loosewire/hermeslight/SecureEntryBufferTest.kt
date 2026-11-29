package dev.loosewire.hermeslight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SecureEntryBufferTest {
    @Test
    fun `secure display masks every code point without exposing plaintext`() {
        val buffer = SecureEntryBuffer()
        val secret = "hunter2-secret"

        buffer.edit(0, 0, secret)

        assertEquals(secret, buffer.displayText(secure = false))
        assertEquals(SECURE_ENTRY_MASK.toString().repeat(secret.length), buffer.displayText(secure = true))
        assertFalse(buffer.displayText(secure = true).contains(secret))
        assertFalse(buffer.toString().contains(secret))
    }

    @Test
    fun `mask offsets follow code points rather than UTF-16 units`() {
        val buffer = SecureEntryBuffer()
        buffer.edit(0, 0, "a\uD83D\uDE00b")

        assertEquals(4, buffer.textLength)
        assertEquals(SECURE_ENTRY_MASK.toString().repeat(3), buffer.displayText(secure = true))
        assertEquals(2, buffer.maskOffsetFor(3))
        assertEquals(3, buffer.textOffsetForMaskOffset(2))
        assertEquals(4, buffer.textOffsetForMaskOffset(3))
    }

    @Test
    fun `selection deletion and backspace remove whole code points`() {
        val buffer = SecureEntryBuffer()
        buffer.edit(0, 0, "a\uD83D\uDE00b")
        buffer.setSelection(1, 3)

        assertTrue(buffer.deleteSelection())
        assertEquals("ab", buffer.displayText(secure = false))

        buffer.clear()
        buffer.edit(0, 0, "a\uD83D\uDE00")
        assertTrue(buffer.backspace())
        assertEquals("a", buffer.displayText(secure = false))

        buffer.clear()
        buffer.edit(0, 0, "one two")
        assertTrue(buffer.deleteWordBackward())
        assertEquals("one ", buffer.displayText(secure = false))
    }

    @Test
    fun `removed and cleared code units are overwritten`() {
        val buffer = SecureEntryBuffer()
        buffer.edit(0, 0, "abcd")
        buffer.edit(1, 3, "")

        assertEquals("ad", buffer.displayText(secure = false))
        assertTrue(buffer.storageErasedFrom(buffer.textLength))

        buffer.setSelection(0, 2)
        assertTrue(buffer.deleteSelection())
        assertTrue(buffer.storageErasedFrom())

        buffer.clear()
        assertTrue(buffer.storageErasedFrom())
    }

    @Test
    fun `cancelled answer is cleared and its storage overwritten`() {
        val buffer = SecureEntryBuffer()
        val secret = "cancelled-answer"
        buffer.edit(0, 0, secret)

        buffer.clear()

        assertTrue(buffer.isEmpty)
        assertEquals("", buffer.displayText(secure = false))
        assertEquals("", buffer.displayText(secure = true))
        assertEquals(0, buffer.selectionStart)
        assertEquals(0, buffer.selectionEnd)
        assertTrue(buffer.storageErasedFrom())
    }

    @Test
    fun `consume passes the value once then clears even when the callback fails`() {
        val buffer = SecureEntryBuffer()
        val secret = "single-submit"
        buffer.edit(0, 0, secret)
        var calls = 0
        var received: String? = null

        buffer.consume { value ->
            calls++
            received = value
            assertEquals(secret, value)
            assertEquals(secret, buffer.displayText(secure = false))
        }

        assertEquals(1, calls)
        assertEquals(secret, received)
        assertTrue(buffer.isEmpty)
        assertEquals("", buffer.displayText(secure = true))
        assertTrue(buffer.storageErasedFrom())

        val failing = SecureEntryBuffer()
        failing.edit(0, 0, secret)
        assertFailsWith<IllegalStateException> {
            failing.consume { throw IllegalStateException("stop") }
        }
        assertTrue(failing.isEmpty)
        assertTrue(failing.storageErasedFrom())
    }
}
