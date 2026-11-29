package dev.loosewire.hermeslight

import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightIcons
import dev.loosewire.hermeslight.ui.COMPOSER_COLLAPSED_HEIGHT
import dev.loosewire.hermeslight.ui.COMPOSER_ICON_GLYPH
import dev.loosewire.hermeslight.ui.COMPOSER_ICON_TARGET
import dev.loosewire.hermeslight.ui.COMPOSER_MODEL_ICON
import dev.loosewire.hermeslight.ui.COMPOSER_MODEL_TARGET
import dev.loosewire.hermeslight.ui.HomeWheelFocus
import dev.loosewire.hermeslight.ui.TOP_BAR_BACK_TARGET
import dev.loosewire.hermeslight.ui.TOP_BAR_HEIGHT
import dev.loosewire.hermeslight.ui.ThreadUi
import dev.loosewire.hermeslight.ui.ThreadWheelFocus
import dev.loosewire.hermeslight.ui.ambientModelLabel
import dev.loosewire.hermeslight.ui.canSendDraft
import dev.loosewire.hermeslight.ui.composerControls
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ComposerChromeTest {
    @Test
    fun `collapsed composer is one compact row with 20 dp drawn controls`() {
        assertEquals(56.dp, COMPOSER_COLLAPSED_HEIGHT)
        assertTrue(COMPOSER_COLLAPSED_HEIGHT <= 56.dp)
        assertEquals(40.dp, COMPOSER_ICON_TARGET)
        assertEquals(20.dp, COMPOSER_ICON_GLYPH)
        assertEquals(44.dp, TOP_BAR_HEIGHT)
        assertEquals(32.dp, TOP_BAR_BACK_TARGET)
    }

    @Test
    fun `composer makes model and stop reachable even with tool-only history`() {
        for (running in listOf(false, true)) {
            val threadSend = ThreadWheelFocus.Composer.next(hasMessages = true, running = running)
            val homeSend = HomeWheelFocus.Composer.next(hasMessages = true, hasStatus = false, running = running)
            assertEquals(ThreadWheelFocus.Send, threadSend)
            assertEquals(HomeWheelFocus.Send, homeSend)
            val threadChrome = threadSend.previous(hasMessages = true, running = running)
            val homeChrome = homeSend.previous(hasMessages = true, running = running)
            assertEquals(if (running) ThreadWheelFocus.Stop else ThreadWheelFocus.Model, threadChrome)
            assertEquals(if (running) HomeWheelFocus.Stop else HomeWheelFocus.Model, homeChrome)
            assertEquals(ThreadWheelFocus.Send, threadChrome.next(hasMessages = true, running = running))
            assertEquals(HomeWheelFocus.Send, homeChrome.next(hasMessages = true, hasStatus = false, running = running))
        }
    }

    @Test
    fun `running exposes both stop and send while idle exposes only send`() {
        val idle = composerControls(running = false, queued = false)
        assertTrue(idle.showSend)
        assertFalse(idle.showStop)
        assertFalse(idle.queued)

        val running = composerControls(running = true, queued = false)
        assertTrue(running.showSend)
        assertTrue(running.showStop)

        val idleQueued = composerControls(running = false, queued = true)
        assertTrue(idleQueued.showSend)
        assertFalse(idleQueued.showStop)
        assertTrue(idleQueued.queued)
        assertTrue(composerControls(running = true, queued = true).queued)
    }

    @Test
    fun `the arrow submits with a draft while running and sends nothing when empty`() {
        assertFalse(ThreadUi().canSendDraft())
        assertFalse(ThreadUi(running = true).canSendDraft())
        assertTrue(ThreadUi(running = true, composer = "next").canSendDraft())
        assertTrue(ThreadUi(composer = "first").canSendDraft())
    }

    @Test
    fun `an uploading or failed attachment blocks a send even beside a draft`() {
        val uploading = attachment(uploading = true)
        val failed = attachment(uploading = false, path = null, error = "HTTP 500")
        val ready = attachment(uploading = false)
        assertFalse(ThreadUi(composer = "look", attachments = listOf(uploading)).canSendDraft())
        assertFalse(ThreadUi(composer = "look", attachments = listOf(failed)).canSendDraft())
        assertTrue(ThreadUi(composer = "look", attachments = listOf(ready)).canSendDraft())
        assertTrue(ThreadUi(attachments = listOf(ready)).canSendDraft())
    }

    @Test
    fun `ambient label uses the confirmed model and stays absent until one is known`() {
        assertEquals("openai/gpt-5", ModelSelectorState(current = ModelOption("openai", "gpt-5")).ambientModelLabel())
        assertEquals("gpt-5", ModelSelectorState(current = ModelOption("", "gpt-5")).ambientModelLabel())
        assertNull(ModelSelectorState(loading = true).ambientModelLabel())
        assertNull(ModelSelectorState().ambientModelLabel())
    }

    @Test
    fun `model action is a small SDK list icon with a fixed 40 dp footprint instead of text`() {
        assertSame(LightIcons.LIST, COMPOSER_MODEL_ICON)
        assertEquals(40.dp, COMPOSER_MODEL_TARGET)
        assertTrue(COMPOSER_ICON_GLYPH < COMPOSER_MODEL_TARGET)
    }

    private fun attachment(
        uploading: Boolean,
        path: String? = "/images/photo.png",
        error: String? = null,
    ): ComposerAttachment =
        ComposerAttachment(
            id = "photo",
            name = "photo.png",
            mimeType = "image/png",
            photo = true,
            open = { ByteArrayInputStream(ByteArray(0)) },
            path = path,
            uploading = uploading,
            error = error,
        )
}
