package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.net.Api
import dev.loosewire.hermeslight.net.Endpoint
import dev.loosewire.hermeslight.net.GatewayRpcException
import dev.loosewire.hermeslight.net.RpcFailureKind
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.newHttpClient
import dev.loosewire.hermeslight.net.rpcFailureLogLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolClarificationTest {
    private fun requests(raw: String): List<ToolClarification> = toolClarifications(hermesJson.parseToJsonElement(raw))

    private fun request(raw: String): ToolClarification = requests(raw).single()

    private fun JsonObject.text(key: String): String = (this[key] as JsonPrimitive).content

    private suspend fun load(
        content: JsonObject,
        display: String = "clarify",
        reasoning: String? = null,
    ): TranscriptMessage {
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
                                put("display_content", display)
                                reasoning?.let { put("reasoning", it) }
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

    @Test
    fun `renders every question in response order with its qid and verbatim choices`() {
        val card =
            requests(
                """{"prompt_id":"p-1","execution_generation":2,"responses":[
                {"qid":"q1","question":"Pick a target","choices_offered":["Ship (Recommended)","Hold"],"status":"unanswered"},
                {"qid":"q2","question":"Why?","status":"unanswered"},
                {"qid":"q3","question":"When?","choices_offered":["Now","Later"],"multi_select":true,"status":"unanswered"}]}""",
            )
        assertEquals(listOf("q1", "q2", "q3"), card.map { it.questionId })
        assertTrue(card.all { it.promptId == "p-1" && it.executionGeneration == 2 })

        val first = card[0].rows(7, null, "clarify", null)
        assertEquals("q1: Pick a target", first.body)
        assertEquals(listOf("Ship (Recommended)", "Hold"), first.actions.map { it.label })
        assertEquals(listOf("clarify:tool:7:0:0", "clarify:tool:7:0:1"), first.actions.map { it.id })
        assertEquals("clarify:tool:7:0:0", first.decisionFocusId)

        val typed = card[1].rows(7, null, null, null)
        assertEquals("q2: Why?", typed.body)
        assertEquals(listOf("clarify:tool:7:1:type"), typed.actions.map { it.id })

        val last = card[2].rows(7, null, null, null)
        assertEquals(
            listOf(
                "clarify:tool:7:2:0",
                "clarify:tool:7:2:1",
                "clarify:tool:7:2:done",
            ),
            last.actions.map { it.id },
        )
    }

    @Test
    fun `answered results keep scalar and array user responses without rows`() {
        val card =
            requests(
                """{"prompt_id":"p","execution_generation":1,"outcome":"undelivered","responses":[
                {"qid":"q1","question":"Pick","choices_offered":["A","B"],"status":"answered","user_response":"B"},
                {"qid":"q2","question":"Multi","choices_offered":["A","B","C"],"status":"answered","user_response":["C","A"]}]}""",
            )
        assertEquals("B", card[0].answer)
        assertEquals("C, A", card[1].answer)
        assertTrue(card.all { it.status == DecisionStatus.SETTLED })
        val row = card[0].rows(7, null, null, null)
        assertEquals("q1: Pick\nanswered — B", row.body)
        assertTrue(row.actions.isEmpty())
        assertNull(row.decisionFocusId)
    }

    @Test
    fun `secure answered results mask the value without retaining it`() {
        val tagged =
            request(
                """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Enter the deploy token","status":"answered","user_response":"hunter2","secret":true}]}""",
            )
        val named =
            request(
                """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"What password should I use?","status":"answered","user_response":"hunter2"}]}""",
            )
        assertTrue(tagged.secure)
        assertTrue(named.secure)
        for (clarify in listOf(tagged, named)) {
            assertEquals(SECURE_ANSWER_MASK, clarify.answer)
            val row = clarify.rows(7, null, null, null)
            assertFalse(row.body.contains("hunter2"))
            assertTrue(row.body.contains(SECURE_ANSWER_MASK))
            assertTrue(row.actions.isEmpty())
        }
    }

    @Test
    fun `expired and missing fences render read-only without actions or focus`() {
        val expired =
            request(
                """{"prompt_id":"p","execution_generation":1,"outcome":"timed_out","responses":[
                {"qid":"q1","question":"Pick","choices_offered":["A","B"],"status":"unanswered"}]}""",
            )
        assertEquals(DecisionStatus.EXPIRED, expired.status)
        val expiredRow = expired.rows(7, null, null, null)
        assertEquals("q1: Pick\nexpired — answer on desktop", expiredRow.body)
        assertTrue(expiredRow.actions.isEmpty())
        assertNull(expiredRow.decisionFocusId)

        val missing =
            request(
                """{"responses":[
                {"qid":"q1","question":"Pick","choices_offered":["A","B"],"status":"unanswered"}]}""",
            )
        assertEquals(DecisionStatus.PENDING, missing.status)
        assertFalse(missing.hasCanonicalFences)
        assertNull(missing.responseParams("session", "A"))
        val missingRow = missing.rows(7, null, null, null)
        assertEquals("q1: Pick\nanswer on desktop", missingRow.body)
        assertTrue(missingRow.actions.isEmpty())
        assertNull(missingRow.decisionFocusId)
    }

    @Test
    fun `a question without choices offers a typed answer`() {
        val typed =
            request(
                """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Describe the issue","status":"unanswered"}]}""",
            )
        assertTrue(typed.choices.isEmpty())
        val row = typed.rows(7, null, null, null)
        assertEquals("q1: Describe the issue", row.body)
        assertEquals(listOf("clarify:tool:7:0:type"), row.actions.map { it.id })
        assertEquals("type answer", row.actions.single().label)

        val edited = typed.rows(7, null, null, ToolClarifyAnswer(DecisionStatus.PENDING, "the printer is offline"))
        assertEquals("q1: Describe the issue — the printer is offline", edited.body)
        assertEquals(listOf("clarify:tool:7:0:type"), edited.actions.map { it.id })
        assertEquals("clarify:tool:7:0:type", edited.decisionFocusId)
    }

    @Test
    fun `secure pending entry offers only enter and cancel`() {
        val secure =
            request(
                """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Enter your password","status":"unanswered"}]}""",
            )
        assertTrue(secure.secure)
        val row = secure.rows(7, null, null, null)
        assertEquals(
            listOf("clarify:tool:7:0:enter", "clarify:tool:7:0:cancel"),
            row.actions.map { it.id },
        )
        assertEquals(listOf("enter", "cancel"), row.actions.map { it.label })
        assertEquals("clarify:tool:7:0:enter", row.decisionFocusId)
    }

    @Test
    fun `multi select answers join offered labels in offered order`() {
        val multi =
            request(
                """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Choose","choices_offered":["A","B","C"],"multi_select":true,"status":"unanswered"}]}""",
            )
        assertEquals("A, C", multi.selectedAnswer(listOf("C", "A")))
        val row =
            multi.rows(
                7,
                null,
                null,
                ToolClarifyAnswer(DecisionStatus.PENDING, multi.selectedAnswer(listOf("C")), selected = listOf("C")),
            )
        assertEquals(listOf("A", "B", "selected — C"), row.actions.dropLast(1).map { it.label })
        assertEquals(
            listOf(
                "clarify:tool:7:0:0",
                "clarify:tool:7:0:1",
                "clarify:tool:7:0:2",
                "clarify:tool:7:0:done",
            ),
            row.actions.map { it.id },
        )
    }

    @Test
    fun `a pending single choice keeps its selected label visible`() {
        val single =
            request(
                """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Pick","choices_offered":["A","B"],"status":"unanswered"}]}""",
            )
        val row =
            single.rows(
                7,
                null,
                null,
                ToolClarifyAnswer(DecisionStatus.PENDING, "B", selected = listOf("B")),
            )
        assertEquals("q1: Pick — B", row.body)
        assertEquals(listOf("A", "selected — B"), row.actions.map { it.label })
        assertEquals(listOf("clarify:tool:7:0:0", "clarify:tool:7:0:1"), row.actions.map { it.id })
    }

    @Test
    fun `canonical response params contain exactly the session prompt generation and answer`() {
        val canonical =
            request(
                """{"prompt_id":"p-9","execution_generation":4,"responses":[
                {"qid":"q1","question":"Pick","choices_offered":["A"],"status":"unanswered"}]}""",
            )
        val params = assertNotNull(canonical.responseParams("session-1", "A"))
        assertEquals(
            listOf("session_id", "prompt_id", "execution_generation", "answer"),
            params.keys.toList(),
        )
        assertEquals("session-1", params.text("session_id"))
        assertEquals("p-9", params.text("prompt_id"))
        assertEquals("4", params.text("execution_generation"))
        assertEquals("A", params.text("answer"))
        assertFalse(params.containsKey("response"))
        assertFalse(params.containsKey("clarify_id"))
        assertFalse(params.containsKey("request_id"))
        assertFalse(params.containsKey("question_id"))

        assertNull(canonical.copy(status = DecisionStatus.SETTLED).responseParams("session-1", "A"))
        assertNull(canonical.copy(executionGeneration = null).responseParams("session-1", "A"))
        assertNull(canonical.copy(promptId = "").responseParams("session-1", "A"))
    }

    @Test
    fun `one RPC answers the whole card and a duplicate tap is suppressed`() =
        runBlocking {
            val card =
                requests(
                    """{"prompt_id":"p","execution_generation":5,"responses":[
                {"qid":"q1","question":"First","choices_offered":["A","B"],"status":"unanswered"},
                {"qid":"q2","question":"Second","choices_offered":["C","D"],"status":"unanswered"}]}""",
                )
            val states = mutableMapOf<Int, ToolClarifyAnswer>()
            val gate = CompletableDeferred<Unit>()
            var calls = 0
            var sent: JsonObject? = null
            val job =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    answerToolCard(
                        card,
                        mapOf(1 to "D", 0 to "A"),
                        "session-1",
                        { states[it] },
                        { index, answer -> states[index] = answer },
                    ) {
                        calls++
                        sent = it
                        gate.await()
                        buildJsonObject { put("status", "submitted") }
                    }
                }
            assertEquals(1, calls)
            assertEquals(DecisionStatus.SENDING, states[0]?.status)
            assertEquals(DecisionStatus.SENDING, states[1]?.status)

            answerToolCard(card, mapOf(0 to "B", 1 to "C"), "session-1", { states[it] }, { index, answer -> states[index] = answer }) {
                calls++
                buildJsonObject {}
            }
            assertEquals(1, calls)

            gate.complete(Unit)
            job.join()
            assertEquals(DecisionStatus.SETTLED, states[0]?.status)
            assertEquals(DecisionStatus.SETTLED, states[1]?.status)
            assertEquals("A", states[0]?.label)
            assertEquals("D", states[1]?.label)
            val params = assertNotNull(sent)
            assertEquals("A; D", params.text("answer"))
            assertEquals(
                setOf("session_id", "prompt_id", "execution_generation", "answer"),
                params.keys,
            )
        }

    @Test
    fun `partially settled cards answer only their pending entries`() =
        runBlocking {
            val card =
                requests(
                    """{"prompt_id":"p","execution_generation":5,"responses":[
                {"qid":"q1","question":"First","choices_offered":["A","B"],"status":"answered","user_response":"A"},
                {"qid":"q2","question":"Second","choices_offered":["C","D"],"status":"unanswered"}]}""",
                )
            val states = mutableMapOf<Int, ToolClarifyAnswer>()
            var sent: JsonObject? = null
            answerToolCard(card, mapOf(0 to "A", 1 to "D"), "session-1", { states[it] }, { index, answer -> states[index] = answer }) {
                sent = it
                buildJsonObject { put("status", "submitted") }
            }
            assertNull(states[0])
            assertEquals(DecisionStatus.SETTLED, states[1]?.status)
            assertEquals("D", states[1]?.label)
            assertEquals("D", assertNotNull(sent).text("answer"))
        }

    @Test
    fun `secure REST transcript never retains a submitted secret in text or toString`() =
        runBlocking {
            val secret = "hunter2-rest-secret"
            val content =
                buildJsonObject {
                    put("prompt_id", "p")
                    put("execution_generation", 1)
                    put(
                        "responses",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("qid", "q1")
                                    put("question", "Enter the API token")
                                    put("status", "answered")
                                    put("user_response", secret)
                                    put("secret", true)
                                },
                            )
                        },
                    )
                }
            val message = load(content, display = "clarify answer: $secret", reasoning = "raw reasoning $secret")
            val clarify = message.toolClarifications.single()
            assertTrue(clarify.secure)
            assertEquals(SECURE_ANSWER_MASK, clarify.answer)
            assertNull(message.reasoning)
            assertFalse(message.text.contains(secret))
            assertFalse(message.toString().contains(secret))
            assertTrue(message.toString().contains(SECURE_ANSWER_MASK))
        }

    @Test
    fun `diagnostics and the rpc log drop a fragment of the joined secure answer`() =
        runBlocking {
            val card =
                requests(
                    """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Pick a colour","choices_offered":["red"],"status":"unanswered"},
                {"qid":"q2","question":"Enter the deploy token","status":"unanswered"}]}""",
                )
            val fragment = "fragment-hunter2"
            var params: JsonObject? = null
            answerToolCard(card, mapOf(0 to "red", 1 to fragment), "session-1", { null }, { _, _ -> }) {
                params = it
                buildJsonObject { put("status", "submitted") }
            }
            val sent = assertNotNull(params)
            assertEquals("red; $fragment", sent.text("answer"))
            val failure =
                GatewayRpcException(
                    "dashboard rejected answer $fragment",
                    RpcFailureKind.REJECTED,
                    code = 4001,
                )
            val buffer = DiagnosticsBuffer()
            buffer.rpc("clarify.respond", failure, sent)
            val report = buffer.report("1.0", "http://127.0.0.1:8787")
            assertTrue(report.contains("method=clarify.respond"))
            assertFalse(report.contains(fragment))

            val line = rpcFailureLogLine("clarify.respond", failure, sent)
            assertFalse(line.contains(fragment))
            assertEquals("rpc clarify.respond failed: code=4001 kind=REJECTED message=answer rejected", line)
        }

    @Test
    fun `a failed RPC restores pending for an explicit retry`() =
        runBlocking {
            val card =
                requests(
                    """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Pick","choices_offered":["A"],"status":"unanswered"}]}""",
                ).single()
            val states = mutableMapOf<Int, ToolClarifyAnswer>()
            var calls = 0

            suspend fun answer() =
                answerToolCard(listOf(card), mapOf(0 to "A"), "session-1", { states[it] }, { index, value -> states[index] = value }) {
                    calls++
                    if (calls == 1) throw IllegalStateException("network down")
                    buildJsonObject { put("status", "submitted") }
                }

            answer()
            assertEquals(DecisionStatus.PENDING, states[0]?.status)
            assertEquals("A", states[0]?.label)
            assertEquals("network down", states[0]?.error)

            answer()
            assertEquals(DecisionStatus.SETTLED, states[0]?.status)
            assertNull(states[0]?.error)
            assertEquals(2, calls)
        }

    @Test
    fun `secure entry sends the value once but only ever updates with the mask`() =
        runBlocking {
            val secure =
                request(
                    """{"prompt_id":"p","execution_generation":3,"responses":[
                {"qid":"q1","question":"Enter the deploy token","status":"unanswered"}]}""",
                )
            assertTrue(secure.secure)
            val updates = mutableListOf<ToolClarifyAnswer>()
            var sent: JsonObject? = null
            answerToolCard(listOf(secure), mapOf(0 to "hunter2"), "session-1", { null }, { _, answer -> updates += answer }) {
                sent = it
                buildJsonObject { put("status", "submitted") }
            }
            val payload = assertNotNull(sent)
            assertEquals("hunter2", payload.text("answer"))
            assertEquals(
                setOf("session_id", "prompt_id", "execution_generation", "answer"),
                payload.keys,
            )
            assertEquals(DecisionStatus.SENDING, updates.first().status)
            assertEquals(DecisionStatus.SETTLED, updates.last().status)
            assertTrue(updates.none { it.label.contains("hunter2") })
            assertTrue(updates.none { answer -> answer.selected.any { it.contains("hunter2") } })
            assertEquals(SECURE_ANSWER_MASK, updates.last().label)
        }

    @Test
    fun `secure failure never reflects the value in an error`() =
        runBlocking {
            val secure =
                request(
                    """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Password?","status":"unanswered"}]}""",
                )
            var state: ToolClarifyAnswer? = null
            answerToolCard(listOf(secure), mapOf(0 to "hunter2"), "session-1", { state }, { _, answer -> state = answer }) {
                throw IllegalStateException("token hunter2 rejected")
            }
            assertEquals(DecisionStatus.PENDING, state?.status)
            assertEquals(SECURE_ANSWER_MASK, state?.label)
            assertEquals("Answer failed", state?.error)
            assertFalse(state?.error.orEmpty().contains("hunter2"))
            assertTrue(state?.selected.orEmpty().isEmpty())
        }

    @Test
    fun `cancellation restores pending with the mask and rethrows`() {
        val secure =
            request(
                """{"prompt_id":"p","execution_generation":1,"responses":[
                {"qid":"q1","question":"Password?","status":"unanswered"}]}""",
            )
        var state: ToolClarifyAnswer? = null
        var caught: CancellationException? = null
        try {
            runBlocking {
                answerToolCard(listOf(secure), mapOf(0 to "hunter2"), "session-1", { state }, { _, answer -> state = answer }) {
                    throw CancellationException("cancelled")
                }
            }
        } catch (error: CancellationException) {
            caught = error
        }
        assertNotNull(caught)
        assertEquals(DecisionStatus.PENDING, state?.status)
        assertEquals(SECURE_ANSWER_MASK, state?.label)
        assertNull(state?.error)
        assertTrue(state?.selected.orEmpty().isEmpty())
    }
}
