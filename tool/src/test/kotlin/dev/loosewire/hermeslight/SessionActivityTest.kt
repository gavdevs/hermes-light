package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.SessionRuntime
import dev.loosewire.hermeslight.ui.composerControls
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionActivityTest {
    @Test
    fun `idle gateway state on open clears stale running and first submit goes directly`() =
        runBlocking {
            val sent = mutableListOf<JsonObject>()
            val runtime =
                SessionRuntime(
                    resolve = { "tip" },
                    resumeSession = { "runtime" },
                    request = {
                        sent.add(it)
                        buildJsonObject { put("status", "accepted") }
                    },
                )
            val stale =
                AppState(
                    selectedSession = "stored",
                    liveSessions = setOf("stored"),
                    conversations = mapOf("stored" to Conversation(running = true, stream = LiveReply("old answer"))),
                )
            runtime.resume("stored")
            val active = activeSessionIds(Json.parseToJsonElement("""{"sessions":[]}"""), runtime::storedId)
            val opened = stale.reconcileActivity(active, emptySet())
            assertFalse(opened.threadUi().running)
            assertFalse(composerControls(opened.threadUi().running, queued = false).showStop)
            assertNull(opened.statusStripUi())
            val conversation = opened.conversations.getValue("stored")
            assertFalse(conversation.stream!!.streaming)
            val prompt =
                conversation
                    .submit("p", "hello", 10)
                    .prompts
                    .single()
            runtime.submit("stored", prompt.text, prompt.queued)
            assertEquals(1, sent.size)
            assertEquals(setOf("session_id", "text", "submission_id"), sent.single().keys)
            val submitted = sent.single()
            assertEquals("runtime", submitted.getValue("session_id").jsonPrimitive.content)
            assertEquals("hello", submitted.getValue("text").jsonPrimitive.content)
            assertTrue(
                submitted
                    .getValue("submission_id")
                    .jsonPrimitive
                    .content
                    .isNotBlank(),
            )
        }

    @Test
    fun `live runtime aliases on resume override remembered idle state`() =
        runBlocking {
            val runtime =
                SessionRuntime(
                    resolve = { it },
                    resumeSession = { "runtime" },
                    request = { error("No prompt should be sent") },
                )
            runtime.resume("stored")
            val active =
                activeSessionIds(
                    Json.parseToJsonElement("""{"sessions":[{"session_key":"runtime","status":"working"}]}"""),
                    runtime::storedId,
                )
            val resumed =
                AppState(selectedSession = "stored", conversations = mapOf("stored" to Conversation()))
                    .reconcileActivity(active, emptySet())
            assertEquals(setOf("stored"), resumed.liveSessions)
            assertTrue(resumed.threadUi().running)
            assertTrue(composerControls(resumed.threadUi().running, queued = false).showStop)
            val prompt =
                resumed.conversations
                    .getValue("stored")
                    .submit("p", "next")
                    .prompts
                    .single()
            assertTrue(prompt.queued)
        }

    @Test
    fun `start or completion received during the snapshot wins over older gateway data`() {
        val started = reduceGatewayEvent(AppState(selectedSession = "a"), GatewayEvent.MessageStart("t", "a"))
        val afterStart = started.reconcileActivity(emptySet(), setOf("a"))
        assertTrue(afterStart.threadUi().running)
        assertEquals(setOf("a"), afterStart.liveSessions)
        val done = reduceGatewayEvent(afterStart, GatewayEvent.Done("a"))
        val afterDone = done.reconcileActivity(setOf("a"), setOf("a"))
        assertFalse(afterDone.threadUi().running)
        assertTrue(afterDone.liveSessions.isEmpty())
    }

    @Test
    fun `every terminal signal clears stop and the streaming caret in both state stores`() {
        for (
        event in
        listOf(
            GatewayEvent.Done("a"),
            GatewayEvent.Failure("provider failed", "a"),
            GatewayEvent.MessageComplete("final answer", null, false, "a"),
            GatewayEvent.MessageDone("a"),
            GatewayEvent.SessionInfo("idle", null, "a"),
            GatewayEvent.SessionStatus("idle", false, "a"),
        )
        ) {
            val running =
                reduceGatewayEvent(AppState(selectedSession = "a"), GatewayEvent.MessageStart("turn", "a"))
            val terminal = reduceGatewayEvent(running, event)
            val conversation = terminal.conversations.getValue("a")
            assertFalse(conversation.running, event.toString())
            assertFalse(conversation.stream!!.streaming, event.toString())
            assertTrue(terminal.liveSessions.isEmpty(), event.toString())
            assertFalse(composerControls(terminal.threadUi().running, queued = false).showStop, event.toString())
        }
    }

    @Test
    fun `active list breaks local disagreement in either direction including paused completion`() {
        val started = reduceGatewayEvent(AppState(selectedSession = "a"), GatewayEvent.MessageStart("turn", "a"))
        val completed = reduceGatewayEvent(started, GatewayEvent.MessageComplete("segment", null, false, "a"))
        val stillWorking = completed.reconcileActivity(setOf("a"), emptySet())
        assertTrue(composerControls(stillWorking.threadUi().running, queued = false).showStop)

        val paused = reduceGatewayEvent(started, GatewayEvent.MessageComplete("approval", null, true, "a"))
        assertTrue(paused.threadUi().running)
        val idle = paused.reconcileActivity(emptySet(), emptySet())
        assertFalse(composerControls(idle.threadUi().running, queued = false).showStop)
        assertTrue(idle.liveSessions.isEmpty())
    }

    @Test
    fun `malformed active lists cannot turn a remembered run into an idle send`() {
        for (json in listOf("{}", "null", """{"sessions":[{}]}""", """{"sessions":[{"session_key":"s","status":null}]}""")) {
            assertFailsWith<IllegalStateException> {
                activeSessionIds(Json.parseToJsonElement(json), { it })
            }
        }
    }
}
