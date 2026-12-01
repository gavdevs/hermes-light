package dev.loosewire.hermeslight.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import dev.loosewire.hermeslight.blockingDecisionFocusId

/** Owned above the editor branch so opening the keyboard cannot discard wheel focus. */
internal class ConversationWheelFocus(
    state: ThreadUi,
) {
    val home = mutableStateOf(if (state.messages.isEmpty()) HomeWheelFocus.Composer else HomeWheelFocus.Thread)
    val thread =
        mutableStateOf(
            when {
                state.messages.blockingDecisionFocusId() != null -> ThreadWheelFocus.Thread
                state.focusComposer || state.messages.isEmpty() -> ThreadWheelFocus.Composer
                else -> ThreadWheelFocus.Thread
            },
        )
}

@Composable
internal fun rememberConversationWheelFocus(
    state: ThreadUi,
    profileVersion: Int,
): ConversationWheelFocus = remember(state.sessionId, profileVersion) { ConversationWheelFocus(state) }

/**
 * Transcript and composer are adjacent zones: the oldest row stops; the newest exits to the
 * composer. Up from the composer re-enters the newest row. Other chrome stays wheel-reachable
 * through Send, Model and Attach.
 */
internal enum class HomeWheelFocus {
    Thread,
    Attach,
    Attachments,
    Model,
    Stop,
    Composer,
    Send,
    Latest,
    Menu,
    Status,
    ;

    fun previous(
        hasMessages: Boolean,
        hasAttachments: Boolean = false,
        running: Boolean = false,
    ): HomeWheelFocus =
        when (this) {
            Thread -> Thread
            Attach -> if (hasMessages) Thread else Attach
            Attachments -> Attach
            Model -> if (hasAttachments) Attachments else Attach
            Stop -> Model
            Composer ->
                when {
                    hasMessages -> Thread
                    hasAttachments -> Attachments
                    else -> Attach
                }
            Send -> if (running) Stop else Model
            Latest -> Send
            Menu -> Send
            Status -> Menu
        }

    fun next(
        hasMessages: Boolean,
        hasStatus: Boolean,
        hasAttachments: Boolean = false,
        running: Boolean = false,
        hasLatest: Boolean = false,
    ): HomeWheelFocus =
        when (this) {
            Thread -> Composer
            Attach -> if (hasAttachments) Attachments else Model
            Attachments -> Model
            Model -> if (running) Stop else Send
            Stop -> Send
            Composer -> Send
            Send -> if (hasLatest) Latest else Menu
            Latest -> Menu
            Menu ->
                when {
                    hasStatus -> Status
                    hasMessages -> Thread
                    else -> Composer
                }
            Status -> if (hasMessages) Thread else Composer
        }
}

/** Thread uses the same two-zone boundary as Home; an empty transcript is never entered. */
internal enum class ThreadWheelFocus {
    Thread,
    Attach,
    Attachments,
    Model,
    Stop,
    Composer,
    Send,
    Latest,
    ;

    fun previous(
        hasMessages: Boolean,
        hasAttachments: Boolean = false,
        running: Boolean = false,
    ): ThreadWheelFocus =
        when (this) {
            Thread -> Thread
            Attach -> if (hasMessages) Thread else Attach
            Attachments -> Attach
            Model -> if (hasAttachments) Attachments else Attach
            Stop -> Model
            Composer ->
                when {
                    hasMessages -> Thread
                    hasAttachments -> Attachments
                    else -> Attach
                }
            Send -> if (running) Stop else Model
            Latest -> Send
        }

    fun next(
        hasMessages: Boolean,
        hasAttachments: Boolean = false,
        running: Boolean = false,
        hasLatest: Boolean = false,
    ): ThreadWheelFocus =
        when (this) {
            Thread -> Composer
            Attach -> if (hasAttachments) Attachments else Model
            Attachments -> Model
            Model -> if (running) Stop else Send
            Stop -> Send
            Composer -> Send
            Send ->
                if (hasLatest) {
                    Latest
                } else if (hasMessages) {
                    Thread
                } else {
                    Composer
                }
            Latest -> if (hasMessages) Thread else Composer
        }
}

/**
 * A wheel turn at the oldest end pages older messages only while the server says more exist;
 * otherwise the turn is spent scrolling the reader and nothing else happens.
 */
internal fun loadsOlderOnWheelUp(
    moveHandled: Boolean,
    hasOlder: Boolean,
): Boolean = !moveHandled && hasOlder

/** Row focus stops at the screen's first row instead of wrapping to its last. */
internal fun wheelRowBefore(
    row: Int,
    firstRow: Int = 0,
): Int = (row - 1).coerceAtLeast(firstRow)

/** Row focus stops at the screen's last row instead of wrapping to its first. */
internal fun wheelRowAfter(
    row: Int,
    lastRow: Int,
): Int = (row + 1).coerceAtMost(lastRow)
