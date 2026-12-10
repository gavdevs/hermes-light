package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.hw.ThreadWheelViewModel
import dev.loosewire.hermeslight.hw.WheelScheduler
import dev.loosewire.hermeslight.hw.WheelTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class BotRowInputTest {
    @Test
    fun `bot wheel hold and release do nothing while a short click still opens its chat`() {
        var pending: (() -> Unit)? = null
        val scheduler =
            WheelScheduler { _, action ->
                pending = action
                object : WheelTimeout {
                    override fun cancel() {
                        pending = null
                    }
                }
            }
        val wheel = ThreadWheelViewModel(scheduler)
        val opened = mutableListOf<String>()
        // A hold is consumed by a no-op so a release can never turn into a tap.
        wheel.bind(onClick = { opened += "profile:chef" }, onHoldStart = {})
        try {
            wheel.dispatch(319, down = true)
            requireNotNull(pending).invoke()
            wheel.dispatch(319, down = false)
            assertEquals(emptyList(), opened)

            wheel.dispatch(319, down = true)
            wheel.dispatch(319, down = false)
            assertEquals(listOf("profile:chef"), opened)
        } finally {
            wheel.unbind()
        }
    }
}
