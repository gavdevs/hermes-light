package dev.loosewire.hermeslight.ui

/**
 * Home focus: transcript; plus → attachments → model → stop (while running) → Send → Menu →
 * attention strip.
 *
 * The transcript is a hard stop at both ends: a wheel turn never crosses out of it. When the
 * turn reaches an end, older/newer paging happens only while the server reports more. The
 * composer, model, stop, Send and Menu stay reachable through their explicit controls; the
 * remaining states are entered when Home starts there (an empty transcript or a restored draft)
 * or from that explicit traversal.
 */
internal enum class HomeWheelFocus {
    Thread,
    Attach,
    Attachments,
    Model,
    Stop,
    Composer,
    Send,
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
            Composer -> if (hasAttachments) Attachments else Attach
            Send -> if (running) Stop else Model
            Menu -> Send
            Status -> Menu
        }

    fun next(
        hasMessages: Boolean,
        hasStatus: Boolean,
        hasAttachments: Boolean = false,
        running: Boolean = false,
    ): HomeWheelFocus =
        when (this) {
            Thread -> Thread
            Attach -> if (hasAttachments) Attachments else Model
            Attachments -> Model
            Model -> if (running) Stop else Send
            Stop -> Send
            Composer -> Send
            Send -> Menu
            Menu ->
                when {
                    hasStatus -> Status
                    hasMessages -> Thread
                    else -> Composer
                }
            Status -> if (hasMessages) Thread else Composer
        }
}

/**
 * Thread chrome focus order: plus, attachment removal, model, stop (while running), composer,
 * Send.
 *
 * The transcript never crosses into chrome on a turn. An empty transcript is not focusable at
 * all. From the composer, up reaches the chrome row; the plus stops at an empty thread's top.
 */
internal enum class ThreadWheelFocus {
    Thread,
    Attach,
    Attachments,
    Model,
    Stop,
    Composer,
    Send,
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
            Composer -> if (hasAttachments) Attachments else Attach
            Send -> if (running) Stop else Model
        }

    fun next(
        hasMessages: Boolean,
        hasAttachments: Boolean = false,
        running: Boolean = false,
    ): ThreadWheelFocus =
        when (this) {
            Thread -> Thread
            Attach -> if (hasAttachments) Attachments else Model
            Attachments -> Model
            Model -> if (running) Stop else Send
            Stop -> Send
            Composer -> Send
            Send -> if (hasMessages) Thread else Composer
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
