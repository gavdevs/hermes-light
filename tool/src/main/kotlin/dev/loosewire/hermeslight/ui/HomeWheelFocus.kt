package dev.loosewire.hermeslight.ui

/**
 * Home focus cycle: transcript → composer → Send → top-bar Menu → attention strip.
 *
 * The transcript is a hard stop at both ends: a wheel turn never crosses out of it. When the
 * turn reaches an end, older/newer paging happens only while the server reports more. The
 * composer, Send and Menu stay reachable through their explicit controls; the remaining states
 * are entered when Home starts there (an empty transcript or a restored draft) or from that
 * explicit traversal.
 */
internal enum class HomeWheelFocus {
    Thread,
    Composer,
    Send,
    Menu,
    Status,
    ;

    fun previous(hasMessages: Boolean): HomeWheelFocus =
        when (this) {
            Thread -> Thread
            Composer -> if (hasMessages) Thread else Composer
            Send -> Composer
            Menu -> Send
            Status -> Menu
        }

    fun next(
        hasMessages: Boolean,
        hasStatus: Boolean,
    ): HomeWheelFocus =
        when (this) {
            Thread -> Thread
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
 * Thread screen focus order: transcript, composer, its Send action.
 *
 * The transcript never crosses into chrome on a turn. An empty transcript is not focusable at
 * all, so the composer/Send pair stays a closed loop until there is something to read.
 */
internal enum class ThreadWheelFocus {
    Thread,
    Composer,
    Send,
    ;

    fun previous(hasMessages: Boolean): ThreadWheelFocus =
        when (this) {
            Thread -> Thread
            Composer -> if (hasMessages) Thread else Composer
            Send -> Composer
        }

    fun next(hasMessages: Boolean): ThreadWheelFocus =
        when (this) {
            Thread -> Thread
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
