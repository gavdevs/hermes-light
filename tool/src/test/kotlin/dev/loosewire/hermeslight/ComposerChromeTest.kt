package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.dp
import dev.loosewire.hermeslight.ui.COMPOSER_COLLAPSED_HEIGHT
import dev.loosewire.hermeslight.ui.COMPOSER_CONTROLS_ACTION
import dev.loosewire.hermeslight.ui.COMPOSER_ICON_GLYPH
import dev.loosewire.hermeslight.ui.COMPOSER_ICON_TARGET
import dev.loosewire.hermeslight.ui.COMPOSER_MODEL_LABEL
import dev.loosewire.hermeslight.ui.HomeWheelFocus
import dev.loosewire.hermeslight.ui.TOP_BAR_BACK_TARGET
import dev.loosewire.hermeslight.ui.TOP_BAR_HEIGHT
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.ThreadUi
import dev.loosewire.hermeslight.ui.ThreadWheelFocus
import dev.loosewire.hermeslight.ui.canSendDraft
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.composerControls
import dev.loosewire.hermeslight.ui.composerLabel
import dev.loosewire.hermeslight.ui.readerRows
import kotlinx.coroutines.CoroutineScope
import java.io.ByteArrayInputStream
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun `default reader can enter model and stop controls without submitting or opening a message`() {
        for (running in listOf(false, true)) {
            val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
            reader.messages =
                listOf(ThreadMessageUi("tool-only-history", ThreadMessageKind.Tool, body = "output"))
                    .readerRows(includeComposerControls = true)
            var threadFocus = ThreadWheelFocus.Thread
            var homeFocus = HomeWheelFocus.Thread
            var openedMessages = 0
            reader.onActivate = { openedMessages++ }
            reader.onAction = { action ->
                assertEquals(COMPOSER_CONTROLS_ACTION, action)
                threadFocus = ThreadWheelFocus.Model
                homeFocus = HomeWheelFocus.Model
            }
            reader.ensureFocus()
            assertEquals("Message controls", reader.focusedMessage()?.body)
            assertTrue(reader.activate())
            assertEquals(ThreadWheelFocus.Model, threadFocus)
            assertEquals(HomeWheelFocus.Model, homeFocus)
            assertEquals(
                if (running) ThreadWheelFocus.Stop else ThreadWheelFocus.Send,
                threadFocus.next(hasMessages = true, running = running),
            )
            assertEquals(
                if (running) HomeWheelFocus.Stop else HomeWheelFocus.Send,
                homeFocus.next(hasMessages = true, hasStatus = false, running = running),
            )
            assertEquals(0, openedMessages)
            assertEquals(ThreadWheelFocus.Thread, ThreadWheelFocus.Thread.next(hasMessages = true, running = running))
        }
        assertTrue(emptyList<ThreadMessageUi>().readerRows(includeComposerControls = true).isEmpty())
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
    fun `the compact model label prefers the current display name and never uses a glyph`() {
        assertEquals("openai/gpt-5", ModelSelectorState(current = ModelOption("openai", "gpt-5")).composerLabel())
        assertEquals("gpt-5", ModelSelectorState(current = ModelOption("", "gpt-5")).composerLabel())
        assertEquals("models…", ModelSelectorState(loading = true).composerLabel())
        assertEquals(COMPOSER_MODEL_LABEL, ModelSelectorState().composerLabel())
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
