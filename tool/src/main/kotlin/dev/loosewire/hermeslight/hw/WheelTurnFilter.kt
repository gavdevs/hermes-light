package dev.loosewire.hermeslight.hw

/** Data rows use the leading notch; small control groups require a deliberate pair. */
enum class WheelTurnSensitivity { Row, Deliberate, Immediate }

/**
 * Pass-through by owner direction.
 *
 * A burst-coalescing version of this filter (one step per 90 ms, two notches required in the composer)
 * shipped in 0.3.4 and made scrolling feel glitchy on the phone: a steady turn lost notches instead of
 * feeling calmer. The owner asked for the previous behaviour back, so every notch is one step again.
 * The type stays as the single seam for wheel sensitivity so any future tuning has one place to live.
 */
internal class WheelTurnFilter {
    fun accept(
        step: Int,
        nowMs: Long,
        sensitivity: WheelTurnSensitivity,
    ): Boolean = true
}
