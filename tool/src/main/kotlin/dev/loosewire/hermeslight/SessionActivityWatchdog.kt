package dev.loosewire.hermeslight

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val TURN_SILENCE_MILLIS = 60_000L

/** Silence asks the gateway; it never implies that a slow or approval-blocked turn has ended. */
internal class SessionActivityWatchdog(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val waitForSilence: suspend (Long) -> Unit = { delay(it) },
    private val reconcile: suspend () -> Unit,
) {
    private var focused: String? = null
    private var lastActivityAt = 0L
    private var job: Job? = null

    fun focus(session: String?) {
        if (focused == session) return
        focused = session
        lastActivityAt = nowMillis()
        restart()
    }

    fun turnEvent(session: String) {
        if (session == focused) lastActivityAt = nowMillis()
    }

    private fun restart() {
        job?.cancel()
        job =
            if (focused == null) {
                null
            } else {
                scope.launch {
                    while (currentCoroutineContext().isActive) {
                        val remaining = TURN_SILENCE_MILLIS - (nowMillis() - lastActivityAt)
                        if (remaining > 0) {
                            waitForSilence(remaining)
                        } else {
                            reconcile()
                            lastActivityAt = nowMillis()
                        }
                    }
                }
            }
    }
}
