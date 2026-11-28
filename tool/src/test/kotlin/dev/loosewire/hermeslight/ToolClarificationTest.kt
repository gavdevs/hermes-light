package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.net.Api
import dev.loosewire.hermeslight.net.Endpoint
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.newHttpClient
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.readerRows
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolClarificationTest {
    private val question = "You asked for three choices — here they are. Which should I pick up now?"
    private val labels =
        listOf(
            "Hermes Light — next step on the phone app (dev.loosewire.hermeslight)",
            "Hermes Mobile LP3 — audit loop or next release on hermes-mobile",
            "Something outside the Light projects (research, planning, Isengard, admin)",
        )
    private val fixture =
        """{"responses":[{"question":"You asked for three choices — here they are. Which should I pick up now?",
          "choices_offered":["Hermes Light — next step on the phone app (dev.loosewire.hermeslight)",
          "Hermes Mobile LP3 — audit loop or next release on hermes-mobile",
          "Something outside the Light projects (research, planning, Isengard, admin)"],
          "status":"unanswered","user_response":null}],"outcome":"undelivered"}"""

    private fun payload(outcome: String? = null): JsonObject {
        val parsed = hermesJson.parseToJsonElement(fixture) as JsonObject
        return JsonObject(parsed - "outcome" + outcome?.let { mapOf("outcome" to JsonPrimitive(it)) }.orEmpty())
    }

    private suspend fun load(content: JsonObject): TranscriptMessage {
        val response =
            buildJsonObject {
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("id", 42)
                                put("role", "tool")
                                put("name", "clarify")
                                put("display_content", "clarify")
                                put("content", content.toString())
                            },
                        )
                    },
                )
            }
        return TestHttpServer { it.respondJson(200, response.toString()) }.use { server ->
            Api(newHttpClient()).messages(Endpoint.parse(server.baseUrl), "stored").messages.single()
        }
    }

    private fun state(
        message: TranscriptMessage,
        local: ToolClarifyAnswer? = null,
    ): AppState =
        AppState(
            selectedSession = "stored",
            messages = listOf(message),
            conversations =
                mapOf(
                    "stored" to
                        Conversation(
                            toolClarifyAnswers = local?.let { mapOf("clarify:tool:42:0" to it) }.orEmpty(),
                        ),
                ),
        )

    @Test
    fun `captured REST JSON overrides lossy caption and exposes every expired choice verbatim`() =
        runBlocking {
            val message = load(hermesJson.parseToJsonElement(fixture) as JsonObject)
            val rows = state(message).threadUi().messages
            val block = rows.single()
            assertEquals(ThreadMessageKind.Clarify, block.kind)
            assertEquals("$question\nexpired — answer on desktop", block.body)
            assertEquals("tool: clarify", block.origin)
            assertEquals(labels, block.actions.map { it.label })
            assertTrue(block.actions.all { it.action == null })
            assertNull(block.expandableText)
            assertFalse(rows.readerRows().any { it.body.contains("choices_offered") })
            assertEquals(labels, rows.readerRows().filter { it.decisionOption }.map { it.body })
            assertNull(rows.blockingDecisionFocusId())
        }

    @Test
    fun `literal short owner fixture retains its question and all three disabled labels`() {
        val exact =
            """{"responses":[{"question":"…","choices_offered":["A","B","C"],"status":"unanswered","user_response":null}],"outcome":"undelivered"}"""
        val request = toolClarifications(JsonPrimitive(exact)).single()
        val block = request.rows(1, null, null, null)
        assertEquals("…\nexpired — answer on desktop", block.body)
        assertEquals(listOf("A", "B", "C"), block.actions.map { it.label })
        assertTrue(block.actions.all { it.action == null })
    }

    @Test
    fun `pending tool options take wheel focus without answering until explicit activation`() =
        runBlocking {
            val rows = state(load(payload())).threadUi().messages
            val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
            reader.messages = rows.readerRows()
            var action: String? = null
            reader.onAction = { action = it }
            assertEquals(1, reader.focusDecision(rows.blockingDecisionFocusId()!!))
            assertEquals(labels.first(), reader.focusedMessage()?.body)
            assertNull(action)
            reader.activate()
            assertEquals("clarify:tool:42:0:0", action)
        }

    @Test
    fun `answered result keeps chosen label without rows even when outcome is undelivered`() =
        runBlocking {
            val root = payload("undelivered")
            val request = toolClarifications(root).single().copy(status = DecisionStatus.SETTLED, answer = labels[1])
            val message = load(root).copy(toolClarifications = listOf(request))
            val block = state(message, ToolClarifyAnswer(DecisionStatus.SENDING, labels[0])).threadUi().messages.single()
            assertEquals("$question\nanswered — ${labels[1]}", block.body)
            assertTrue(block.actions.isEmpty())
            val answeredJson =
                buildJsonObject {
                    put("outcome", "undelivered")
                    put(
                        "responses",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("question", question)
                                    put("choices_offered", buildJsonArray { labels.forEach { add(JsonPrimitive(it)) } })
                                    put("status", "answered")
                                    put("user_response", labels[1])
                                },
                            )
                        },
                    )
                }
            assertEquals(DecisionStatus.SETTLED, toolClarifications(answeredJson).single().status)
            assertEquals(labels[1], toolClarifications(answeredJson).single().answer)
        }

    @Test
    fun `response sends verbatim label twice and optional ids then disables other choices`() =
        runBlocking {
            val message = load(payload())
            val request = message.toolClarifications.single().copy(clarifyId = "c", requestId = "r", questionId = "q")
            var local: ToolClarifyAnswer? = null
            var sent: JsonObject? = null
            answerToolClarification(request, labels[1], "runtime", { local }, { local = it }) {
                sent = it
                assertEquals(DecisionStatus.SENDING, local?.status)
                buildJsonObject { put("status", "answered") }
            }
            assertEquals(
                buildJsonObject {
                    put("session_id", "runtime")
                    put("response", labels[1])
                    put("answer", labels[1])
                    put("clarify_id", "c")
                    put("request_id", "r")
                    put("question_id", "q")
                },
                sent,
            )
            val block = state(message, local).threadUi().messages.single()
            assertEquals("$question\nanswered — ${labels[1]}", block.body)
            assertTrue(block.actions.isEmpty())
            val withoutIds = request.copy(clarifyId = null, requestId = null, questionId = null)
            assertEquals(
                setOf("session_id", "response", "answer"),
                withoutIds.responseParams("runtime", labels[1]).keys,
            )
        }

    @Test
    fun `duplicate tap cannot send another response during or after acknowledgement`() =
        runBlocking {
            val request = toolClarifications(payload()).single()
            var local: ToolClarifyAnswer? = null
            var calls = 0
            val ack = CompletableDeferred<Unit>()

            suspend fun answer(label: String) =
                answerToolClarification(request, label, "runtime", { local }, { local = it }) {
                    calls++
                    ack.await()
                    buildJsonObject { put("status", "answered") }
                }
            val first = launch(start = CoroutineStart.UNDISPATCHED) { answer(labels[0]) }
            answer(labels[1])
            assertEquals(1, calls)
            ack.complete(Unit)
            first.join()
            answer(labels[2])
            assertEquals(1, calls)
            assertEquals(labels[0], local?.label)
        }

    @Test
    fun `expired choices cannot activate navigation or send a response`() =
        runBlocking {
            for (outcome in listOf("undelivered", "expired")) {
                val message = load(payload(outcome))
                val rows = state(message).threadUi().messages.readerRows()
                val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
                reader.messages = rows
                var navigated = false
                var sent = false
                reader.onActivate = { navigated = true }
                reader.onAction = { sent = true }
                reader.focusOn(rows[1].id)
                reader.activate()
                answerToolClarification(message.toolClarifications.single(), labels[0], "runtime", { null }, {}) {
                    sent = true
                    buildJsonObject {}
                }
                assertFalse(navigated)
                assertFalse(sent)
            }
        }

    @Test
    fun `multiple questions retain per-question ids and independent answer state`() {
        val raw =
            """{"clarify_id":"c","request_id":"r","responses":[
                {"question_id":"q1","question":"First?","choices_offered":[" A ","B"]},
                {"question_id":"q2","question":"Second?","choices_offered":["C","D"]}]}"""
        val requests = toolClarifications(JsonPrimitive(raw))
        assertEquals(listOf("q1", "q2"), requests.map { it.questionId })
        assertEquals(listOf("clarify:tool:42:0", "clarify:tool:42:1"), requests.map { it.key(42) })
        assertEquals(" A ", requests.first().responseParams("s", " A ")["answer"]?.let { (it as JsonPrimitive).content })
        assertEquals("c", requests.last().clarifyId)
        assertEquals("r", requests.last().requestId)
    }
}
