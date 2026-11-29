package dev.loosewire.hermeslight.hw

/** Data rows use the leading notch; small control groups require a deliberate pair. */
enum class WheelTurnSensitivity { Row, Deliberate, Immediate }

/** Sliding-gap bursts, not fixed windows: a continuous flick can emit at most one step. */
internal class WheelTurnFilter {
    private var hasBurst = false
    private var lastNotchAt = 0L
    private var direction = 0
    private var notches = 0
    private var required = 1
    private var spent = false

    fun accept(
        step: Int,
        nowMs: Long,
        sensitivity: WheelTurnSensitivity,
    ): Boolean {
        // Listening turns cancel immediately; never throttle a safety gesture.
        if (sensitivity == WheelTurnSensitivity.Immediate) {
            hasBurst = false
            return true
        }
        if (!hasBurst || nowMs - lastNotchAt > BURST_GAP_MS) {
            hasBurst = true
            notches = 0
            spent = false
            direction = step
            required = if (sensitivity == WheelTurnSensitivity.Deliberate) 2 else 1
        } else if (direction != step) {
            // An unspent pair must agree in direction. Reversal cannot unspend a burst.
            direction = step
            notches = 0
        }
        lastNotchAt = nowMs
        if (spent) return false
        notches++
        if (notches < required) return false
        spent = true
        return true
    }

    private companion object {
        const val BURST_GAP_MS = 90L
    }
}
