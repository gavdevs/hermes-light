/*
 * Copyright 2026 LooseWireDev
 *
 * Deterministic stop orchestration tests: resume fallback, terminal acknowledgement, bounded
 * settle timeout, stale-false run state, and duplicate-tap/race guards. Waits are injected, so no
 * test sleeps or depends on wall-clock timing.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StopDeliveryTest {
    @Test
    fun `resume failure falls back to the stored id and still interrupts`() {
        val fixture = Fixture()
        fixture.resumeFailure = IllegalStateException("resume failed")
        fixture.polls += false

        fixture.run()

        assertEquals(listOf("stored"), fixture.resumeCalls)
        assertEquals(listOf("stored"), fixture.interruptCalls)
        assertEquals(1, fixture.pollCalls)
        assertFalse(fixture.conversation.running)
        assertFalse(fixture.conversation.stopping)
        assertNull(fixture.conversation.stopError)
        assertEquals(1, fixture.clearCalls)
    }

    @Test
    fun `successful resume sends the runtime id`() {
        val fixture = Fixture()
        fixture.polls += false

        fixture.run()

        assertEquals(listOf("stored"), fixture.resumeCalls)
        assertEquals(listOf("runtime"), fixture.interruptCalls)
        assertEquals(1, fixture.pollCalls)
        assertFalse(fixture.conversation.running)
    }

    @Test
    fun `not_running acknowledgement clears stale run state and says already finished`() {
        val fixture =
            Fixture(Conversation(running = true, stream = LiveReply("partial")))
        fixture.interruptResult = buildJsonObject { put("status", "not_running") }

        fixture.run()

        assertEquals(listOf("runtime"), fixture.interruptCalls)
        assertEquals(0, fixture.waitCalls)
        assertEquals(0, fixture.pollCalls)
        assertFalse(fixture.conversation.running)
        assertFalse(fixture.conversation.stopping)
        assertEquals(STOP_ALREADY_FINISHED, fixture.conversation.stopError)
        assertFalse(fixture.conversation.stream?.streaming ?: true)
        assertEquals(1, fixture.clearCalls)
        val rows = fixture.conversation.liveRows()
        assertTrue(rows.any { it.id == "control:error" && it.body == STOP_ALREADY_FINISHED })
        assertTrue(rows.none { it.action == "stop" })
    }

    @Test
    fun `stale-false run flag still attempts the interrupt`() {
        val fixture = Fixture(Conversation(running = false))
        fixture.interruptResult = buildJsonObject { put("status", "not_running") }

        fixture.run()

        assertEquals(listOf("runtime"), fixture.interruptCalls)
        assertFalse(fixture.conversation.running)
        assertEquals(STOP_ALREADY_FINISHED, fixture.conversation.stopError)
    }

    @Test
    fun `ack without a settle event re-reads live state and says still running`() {
        val fixture = Fixture()
        fixture.polls += true

        fixture.run()

        assertEquals(1, fixture.waitCalls)
        assertEquals(1, fixture.pollCalls)
        assertTrue(fixture.conversation.running)
        assertFalse(fixture.conversation.stopping)
        assertEquals(STOP_SENT_STILL_RUNNING, fixture.conversation.stopError)
        assertEquals(0, fixture.clearCalls)
        val rows = fixture.conversation.liveRows()
        assertTrue(rows.any { it.id == "control:stop" && it.action == "stop" })
        assertTrue(rows.any { it.id == "control:error" && it.body == STOP_SENT_STILL_RUNNING })
    }

    @Test
    fun `ack without a settle event but an idle snapshot clears the run`() {
        val fixture = Fixture()
        fixture.polls += false

        fixture.run()

        assertEquals(1, fixture.pollCalls)
        assertFalse(fixture.conversation.running)
        assertFalse(fixture.conversation.stopping)
        assertNull(fixture.conversation.stopError)
        assertEquals(1, fixture.clearCalls)
        assertTrue(fixture.conversation.liveRows().none { it.action == "stop" })
    }

    @Test
    fun `unknown post-timeout state clears stopping without claiming still running`() {
        val fixture = Fixture()
        fixture.pollFailure = IllegalStateException("active list unavailable")

        fixture.run()

        assertFalse(fixture.conversation.stopping)
        assertEquals(STOP_STATE_UNKNOWN, fixture.conversation.stopError)
        assertEquals(0, fixture.clearCalls)
    }

    @Test
    fun `interrupt failure restores a retryable stop`() {
        val fixture = Fixture()
        fixture.interruptFailure = IllegalStateException("interrupt failed")

        fixture.run()

        assertEquals(0, fixture.waitCalls)
        assertTrue(fixture.conversation.running)
        assertFalse(fixture.conversation.stopping)
        assertEquals("interrupt failed", fixture.conversation.stopError)
        assertEquals(0, fixture.clearCalls)
        assertTrue(fixture.conversation.liveRows().any { it.action == "stop" })
    }

    @Test
    fun `second tap during the settle wait cannot double-fire`() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val fixture =
                Fixture(
                    onWait = {
                        entered.complete(Unit)
                        release.await()
                    },
                )
            fixture.polls += false

            val first = launch { fixture.delivery.stop("stored") }
            entered.await()

            fixture.delivery.stop("stored")

            release.complete(Unit)
            first.join()

            assertEquals(listOf("stored"), fixture.resumeCalls)
            assertEquals(listOf("runtime"), fixture.interruptCalls)
            assertEquals(1, fixture.pollCalls)
            assertFalse(fixture.conversation.running)
        }

    @Test
    fun `done during the wait wins without a stale still-running message`() {
        val fixture =
            Fixture(
                onWait = { current ->
                    current.conversation = current.conversation.reduce(GatewayEvent.Done("s"))
                },
            )

        fixture.run()

        assertEquals(0, fixture.pollCalls)
        assertFalse(fixture.conversation.running)
        assertFalse(fixture.conversation.stopping)
        assertNull(fixture.conversation.stopError)
        assertEquals(0, fixture.clearCalls)
    }

    @Test
    fun `new turn during the wait is not overwritten by the old stop`() {
        val fixture =
            Fixture(
                onWait = { current ->
                    current.conversation = current.conversation.reduce(GatewayEvent.MessageStart("next", "s"))
                },
            )

        fixture.run()

        assertEquals(0, fixture.pollCalls)
        assertTrue(fixture.conversation.running)
        assertFalse(fixture.conversation.stopping)
        assertNull(fixture.conversation.stopError)
    }

    @Test
    fun `an older timeout cannot settle a newer stop request`() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val fixture =
                Fixture(
                    onWait = {
                        entered.complete(Unit)
                        release.await()
                    },
                )
            fixture.polls += true

            val first = launch { fixture.delivery.stop("stored") }
            entered.await()

            // The first stop is ended by a gateway event, then the owner taps stop again.
            fixture.conversation = fixture.conversation.reduce(GatewayEvent.Done("s")).beginStop()
            val newerRevision = fixture.conversation.stopRevision
            assertTrue(fixture.conversation.stopping)

            release.complete(Unit)
            first.join()

            assertEquals(0, fixture.pollCalls)
            assertTrue(fixture.conversation.stopping)
            assertNull(fixture.conversation.stopError)
            assertEquals(newerRevision, fixture.conversation.stopRevision)
        }

    @Test
    fun `another message in the same turn cannot abandon the stop timeout`() {
        val fixture =
            Fixture(
                Conversation(running = true, turnId = "same"),
                onWait = { current ->
                    current.conversation = current.conversation.reduce(GatewayEvent.MessageStart("same", "s"))
                },
            )
        fixture.polls += true

        fixture.run()

        assertEquals(1, fixture.pollCalls)
        assertFalse(fixture.conversation.stopping)
        assertEquals(STOP_SENT_STILL_RUNNING, fixture.conversation.stopError)
    }

    @Test
    fun `stale-false conversation still shows stop while the session is live`() {
        val state =
            AppState(
                selectedSession = "stored",
                liveSessions = setOf("stored"),
                conversations =
                    mapOf(
                        "stored" to
                            Conversation(
                                running = false,
                                stream = LiveReply(text = "partial"),
                            ),
                    ),
            )

        val ui = state.threadUi()

        assertTrue(ui.running)
        assertTrue(ui.messages.any { it.id == "control:stop" && it.action == "stop" })
    }

    private class Fixture(
        initial: Conversation = Conversation(running = true),
        private val onWait: (suspend (Fixture) -> Unit)? = null,
    ) {
        var conversation: Conversation = initial
        val resumeCalls = mutableListOf<String>()
        val interruptCalls = mutableListOf<String>()
        val polls = mutableListOf<Boolean>()
        var pollCalls = 0
            private set
        var waitCalls = 0
            private set
        var clearCalls = 0
            private set
        var resumeFailure: Exception? = null
        var interruptFailure: Exception? = null
        var interruptResult: JsonElement = buildJsonObject { put("status", "ok") }
        var pollFailure: Exception? = null

        val delivery =
            StopDelivery(
                conversation = { conversation },
                update = { transform -> conversation = transform(conversation) },
                resume = { stored ->
                    resumeCalls += stored
                    resumeFailure?.let { throw it }
                    "runtime"
                },
                interrupt = { id ->
                    interruptCalls += id
                    interruptFailure?.let { throw it }
                    interruptResult
                },
                pollRunning = {
                    pollCalls++
                    pollFailure?.let { throw it }
                    polls.removeAt(0)
                },
                clearRunning = { clearCalls++ },
                waitForSettle = {
                    waitCalls++
                    onWait?.invoke(this@Fixture)
                },
            )

        fun run() {
            runBlocking { delivery.stop("stored") }
        }
    }
}
