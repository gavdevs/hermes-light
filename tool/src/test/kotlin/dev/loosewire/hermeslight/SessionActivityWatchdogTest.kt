package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.ToolPhase
import dev.loosewire.hermeslight.ui.composerControls
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SessionActivityWatchdogTest {
    @Test
    fun `sixty seconds of focused silence reconciles stale stop against idle gateway`() =
        runBlocking {
            val fixture = Fixture(this)
            try {
                fixture.watchdog.focus("a")
                yield()
                fixture.clock.advance(59_999)
                yield()
                assertEquals(0, fixture.checks)
                assertTrue(fixture.showStop())
                fixture.clock.advance(1)
                yield()
                assertEquals(1, fixture.checks)
                assertFalse(fixture.showStop())
                assertTrue(fixture.state.liveSessions.isEmpty())
                val conversation = fixture.state.conversations.getValue("a")
                assertFalse(conversation.stream!!.streaming)
            } finally {
                fixture.watchdog.focus(null)
            }
        }

    @Test
    fun `a genuinely running silent turn keeps stop and is checked again after another minute`() =
        runBlocking {
            val fixture = Fixture(this, active = setOf("a"))
            try {
                fixture.watchdog.focus("a")
                yield()
                repeat(2) {
                    fixture.clock.advance(60_000)
                    yield()
                    assertEquals(it + 1, fixture.checks)
                    assertTrue(fixture.showStop())
                    assertTrue(fixture.state.threadUi().running)
                }
            } finally {
                fixture.watchdog.focus(null)
            }
        }

    @Test
    fun `tool and reasoning events restart the full silence interval but unrelated sessions do not`() =
        runBlocking {
            val fixture = Fixture(this)
            try {
                fixture.watchdog.focus("a")
                yield()
                fixture.clock.advance(59_000)
                fixture.event(GatewayEvent.Tool(ToolPhase.PROGRESS, "shell", "working", "a"))
                yield()
                fixture.clock.advance(59_000)
                fixture.event(GatewayEvent.ReasoningDelta("thinking", "a"))
                yield()
                fixture.clock.advance(59_000)
                fixture.event(GatewayEvent.MessageDelta("other", "b"))
                yield()
                assertEquals(0, fixture.checks)
                fixture.clock.advance(1_000)
                yield()
                assertEquals(1, fixture.checks)
                assertFalse(fixture.showStop())
            } finally {
                fixture.watchdog.focus(null)
            }
        }

    @Test
    fun `leaving or switching the focused session cancels the old silence timer`() =
        runBlocking {
            val fixture = Fixture(this)
            fixture.watchdog.focus("a")
            yield()
            fixture.clock.advance(59_000)
            fixture.watchdog.focus(null)
            yield()
            fixture.clock.advance(120_000)
            yield()
            assertEquals(0, fixture.checks)
            fixture.watchdog.focus("a")
            yield()
            fixture.clock.advance(59_000)
            fixture.watchdog.focus("b")
            yield()
            fixture.clock.advance(1_000)
            yield()
            assertEquals(0, fixture.checks)
            fixture.watchdog.focus(null)
        }

    private class Fixture(
        scope: CoroutineScope,
        active: Set<String> = emptySet(),
    ) {
        val clock = SilenceClock()
        var state =
            AppState(
                selectedSession = "a",
                liveSessions = setOf("a"),
                conversations = mapOf("a" to Conversation(running = true, stream = LiveReply("partial"))),
            )
        var checks = 0
        val watchdog =
            SessionActivityWatchdog(scope, nowMillis = { clock.now }, waitForSilence = clock::wait) {
                checks++
                state = state.reconcileActivity(active, emptySet())
            }

        fun event(event: GatewayEvent) {
            state = reduceGatewayEvent(state, event)
            if (event.isTurnActivity()) event.sessionId?.let(watchdog::turnEvent)
        }

        fun showStop() = composerControls(state.threadUi().running, queued = false).showStop
    }

    /** Test-only delay clock: advancing time never sleeps or relies on coroutine scheduler timing. */
    private class SilenceClock {
        var now = 0L
            private set
        private val waits = mutableMapOf<CompletableDeferred<Unit>, Long>()

        suspend fun wait(millis: Long) {
            val signal = CompletableDeferred<Unit>()
            waits[signal] = now + millis
            try {
                signal.await()
            } finally {
                waits.remove(signal)
            }
        }

        fun advance(millis: Long) {
            now += millis
            for ((signal, deadline) in waits) {
                if (deadline <= now) signal.complete(Unit)
            }
        }
    }
}
