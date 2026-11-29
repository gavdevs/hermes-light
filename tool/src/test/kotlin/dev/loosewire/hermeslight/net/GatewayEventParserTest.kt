/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for tolerant gateway frame parsing.
 */
package dev.loosewire.hermeslight.net

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GatewayEventParserTest {
    @Test
    fun `ready carries change-event and replay metadata`() {
        val event =
            event(
                type = "gateway.ready",
                payload = """{"change_events":true,"replay_epoch":"epoch-1"}""",
            )
        val ready = event as? GatewayEvent.Ready ?: error("expected ready, got $event")
        assertTrue(ready.changeEvents)
        assertEquals("epoch-1", ready.replayEpoch)
        assertNull(ready.sessionId)
    }

    @Test
    fun `message family maps all phases`() {
        assertEquals(
            GatewayEvent.MessageStart("turn-1", "s1"),
            event("message.start", """{"turn_id":"turn-1"}"""),
        )
        assertEquals(
            GatewayEvent.MessageDelta("hello", "s1"),
            event("message.delta", """{"text":"hello"}"""),
        )
        assertEquals(
            GatewayEvent.MessageInterim("s1"),
            event("message.interim"),
        )
        assertEquals(
            GatewayEvent.MessageInterim("s1", "partial"),
            event("message.interim", """{"text":"partial"}"""),
        )
        assertEquals(
            GatewayEvent.MessageComplete("answer", "because", true, "s1"),
            event(
                "message.complete",
                """{"text":"answer","reasoning":"because","paused":true}""",
            ),
        )
        assertEquals(GatewayEvent.MessageDone("s1"), event("message.done"))
        assertEquals(
            GatewayEvent.ReasoningDelta("thinking", "s1"),
            event("reasoning.delta", """{"text":"thinking"}"""),
        )
        assertEquals(
            GatewayEvent.ReasoningDelta("plain", "s1"),
            event("reasoning", """{"text":"plain"}"""),
        )
        assertEquals(
            GatewayEvent.ReasoningAvailable("done thinking", "s1"),
            event("reasoning.available", """{"text":"done thinking"}"""),
        )
    }

    @Test
    fun `tool family maps phases and detail`() {
        assertEquals(
            GatewayEvent.Tool(ToolPhase.START, "terminal", "run", "s1"),
            event("tool.start", """{"name":"terminal","description":"run"}"""),
        )
        assertEquals(
            GatewayEvent.Tool(ToolPhase.PROGRESS, "terminal", "half", "s1"),
            event("tool.progress", """{"name":"terminal","preview":"half"}"""),
        )
        assertEquals(
            GatewayEvent.Tool(ToolPhase.COMPLETE, "terminal", "ok", "s1"),
            event("tool.complete", """{"name":"terminal","summary":"ok"}"""),
        )
        assertEquals(
            GatewayEvent.Tool(ToolPhase.GENERATING, "terminal", null, "s1"),
            event("tool.generating", """{"name":"terminal"}"""),
        )
        assertEquals(
            GatewayEvent.Tool(ToolPhase.PROGRESS, "terminal", "high", "s1"),
            event("tool.output_risk", """{"name":"terminal","risk":"high"}"""),
        )
    }

    @Test
    fun `approval requests describe their gating and choices`() {
        val requested =
            event(
                "approval.request",
                """
                {
                  "request_id": "req-1",
                  "kind": "access",
                  "command": "cat secrets",
                  "description": "read a folder",
                  "path": "/etc",
                  "access": "read",
                  "risk": "sensitive",
                  "tool_name": "filesystem",
                  "choices": ["once", "deny"]
                }
                """.trimIndent(),
            ) as? GatewayEvent.ApprovalRequested ?: error("expected approval")
        assertEquals("req-1", requested.requestId)
        assertEquals(ApprovalKind.ACCESS, requested.kind)
        assertEquals("cat secrets", requested.command)
        assertEquals("/etc", requested.path)
        assertEquals("filesystem", requested.toolName)
        assertEquals(listOf("once", "deny"), requested.choices)
        assertEquals("s1", requested.sessionId)
        assertFalse(requested.allowAll)

        val defaults =
            event(
                "approval.request",
                """{"request_id":"req-2","smart_denied":true}""",
            ) as GatewayEvent.ApprovalRequested
        assertEquals(ApprovalKind.COMMAND, defaults.kind)
        assertEquals(listOf("once", "deny"), defaults.choices)
        assertFalse(defaults.allowAll)
        assertNull(defaults.toolName)

        assertEquals(
            GatewayEvent.ApprovalPending("s1"),
            event("approval.pending"),
        )
        assertEquals(
            GatewayEvent.ApprovalReceived("req-3", "s1"),
            event("approval.received", """{"request_id":"req-3"}"""),
        )

        val cancelled =
            event(
                "approval.cancelled",
                """
                {
                  "stored_session_id": "stored-1",
                  "reason": "interrupt",
                  "cancelled_count": 2,
                  "request_ids": ["r1", "r2"]
                }
                """.trimIndent(),
            ) as GatewayEvent.ApprovalCancelled
        assertEquals("stored-1", cancelled.sessionId)
        assertEquals("stored-1", cancelled.storedSessionId)
        assertEquals("interrupt", cancelled.reason)
        assertEquals(2, cancelled.cancelledCount)
        assertEquals(listOf("r1", "r2"), cancelled.requestIds)

        val cancelledWithoutCount =
            event("approval.cancelled", """{"request_ids":["r9"]}""")
                as GatewayEvent.ApprovalCancelled
        assertEquals(1, cancelledWithoutCount.cancelledCount)
        assertEquals(listOf("r9"), cancelledWithoutCount.requestIds)
    }

    @Test
    fun `blanket approval is offered only when the payload explicitly allows it`() {
        val bare =
            event("approval.request", """{"request_id":"r-bare"}""") as GatewayEvent.ApprovalRequested
        assertEquals(listOf("once", "deny"), bare.choices)
        assertFalse(bare.allowAll)

        val sessionOnly =
            event("approval.request", """{"allow_session":true}""") as GatewayEvent.ApprovalRequested
        assertEquals(listOf("once", "session", "deny"), sessionOnly.choices)
        assertFalse(sessionOnly.allowAll)

        val explicitAll =
            event(
                "approval.request",
                """{"request_id":"r-all","allow_all":true,"allow_session":false}""",
            ) as GatewayEvent.ApprovalRequested
        assertEquals(listOf("once", "always", "deny"), explicitAll.choices)
        assertTrue(explicitAll.allowAll)

        val allAlias =
            event("approval.request", """{"all":true,"execution_generation":"7"}""")
                as GatewayEvent.ApprovalRequested
        assertTrue(allAlias.allowAll)
        assertEquals(7, allAlias.executionGeneration)

        val canonical =
            event(
                "approval.request",
                """{"prompt_id":"p-7","execution_generation":3,"command":"rm x"}""",
            ) as GatewayEvent.ApprovalRequested
        assertEquals("p-7", canonical.requestId)
        assertEquals("p-7", canonical.promptId)
        assertEquals(3, canonical.executionGeneration)

        val permanent =
            event("approval.request", """{"allow_permanent":true}""") as GatewayEvent.ApprovalRequested
        assertTrue(permanent.allowAll)
        assertEquals(listOf("once", "always", "deny"), permanent.choices)

        val provided =
            event("approval.request", """{"choices":["once","always","deny"]}""")
                as GatewayEvent.ApprovalRequested
        assertTrue(provided.allowAll)
        assertEquals(listOf("once", "always", "deny"), provided.choices)

        val providedWithoutAlways =
            event("approval.request", """{"choices":["once","deny"],"allow_all":true}""")
                as GatewayEvent.ApprovalRequested
        assertTrue(providedWithoutAlways.allowAll)
        assertEquals(listOf("once", "deny"), providedWithoutAlways.choices)

        val smartDenied =
            event("approval.request", """{"smart_denied":true,"allow_all":true}""")
                as GatewayEvent.ApprovalRequested
        assertFalse(smartDenied.allowAll)

        val contradictoryChoices = """["once","always","deny"]"""
        val allowAllFalse =
            event("approval.request", """{"choices":$contradictoryChoices,"allow_all":false}""")
                as GatewayEvent.ApprovalRequested
        assertFalse(allowAllFalse.allowAll)
        assertEquals(listOf("once", "deny"), allowAllFalse.choices)

        val allFalse =
            event("approval.request", """{"choices":$contradictoryChoices,"all":false}""")
                as GatewayEvent.ApprovalRequested
        assertFalse(allFalse.allowAll)
        assertEquals(listOf("once", "deny"), allFalse.choices)

        val permanentFalse =
            event("approval.request", """{"choices":$contradictoryChoices,"allow_permanent":false}""")
                as GatewayEvent.ApprovalRequested
        assertFalse(permanentFalse.allowAll)
        assertEquals(listOf("once", "deny"), permanentFalse.choices)

        val positiveAliasWins =
            event("approval.request", """{"allow_all":false,"allow_permanent":true}""")
                as GatewayEvent.ApprovalRequested
        assertTrue(positiveAliasWins.allowAll)
    }

    @Test
    fun `approval and clarify requests accept a direct params body`() {
        val approval =
            GatewayEventParser.parse(
                """
                {"jsonrpc":"2.0","method":"event","params":{
                  "type":"approval.request",
                  "session_id":"s1",
                  "request_id":"req-direct",
                  "description":"Run it?",
                  "choices":["once","deny"]
                }}
                """.trimIndent(),
            ) as ParsedFrame.Event
        val requested = approval.event as GatewayEvent.ApprovalRequested
        assertEquals("req-direct", requested.requestId)
        assertEquals("Run it?", requested.description)
        assertEquals(listOf("once", "deny"), requested.choices)
        assertEquals("s1", requested.sessionId)

        val clarify =
            GatewayEventParser.parse(
                """
                {"jsonrpc":"2.0","method":"event","params":{
                  "type":"clarify.request",
                  "session_id":"s1",
                  "clarify_id":"cl-direct",
                  "question":"Which environment?",
                  "choices":["staging","production"],
                  "multi_select":false,
                  "tool_name":"terminal",
                  "host":"deploy.example"
                }}
                """.trimIndent(),
            ) as ParsedFrame.Event
        val question = clarify.event as GatewayEvent.ClarifyRequested
        assertEquals("cl-direct", question.clarifyId)
        assertEquals("Which environment?", question.text)
        assertEquals(listOf("staging", "production"), question.options)
        assertEquals("terminal", question.toolName)
        assertEquals("deploy.example", question.host)
        assertEquals("s1", question.sessionId)

        val legacyId =
            (
                GatewayEventParser.parse(
                    """
                    {"jsonrpc":"2.0","method":"event","params":{
                      "type":"clarify.request",
                      "stored_session_id":"stored/1",
                      "request_id":"cl-legacy",
                      "question_id":"q9",
                      "question":"Pick",
                      "options":["x"]
                    }}
                    """.trimIndent(),
                ) as ParsedFrame.Event
            ).event as GatewayEvent.ClarifyRequested
        assertEquals("stored/1", legacyId.sessionId)
        assertEquals("q9", legacyId.questionId)
        assertEquals(listOf("x"), legacyId.options)

        val runtimeWins =
            (
                GatewayEventParser.parse(
                    """
                    {"jsonrpc":"2.0","method":"event","params":{
                      "type":"clarify.request",
                      "session_id":"runtime/1",
                      "stored_session_id":"stored/1",
                      "request_id":"cl-runtime",
                      "question":"Pick"
                    }}
                    """.trimIndent(),
                ) as ParsedFrame.Event
            ).event as GatewayEvent.ClarifyRequested
        assertEquals("runtime/1", runtimeWins.sessionId)

        val partiallyWrapped =
            (
                GatewayEventParser.parse(
                    """
                    {"jsonrpc":"2.0","method":"event","params":{
                      "type":"clarify.request",
                      "session_id":"s1",
                      "payload":{},
                      "request_id":"cl-partial",
                      "question":"Pick",
                      "options":["x"]
                    }}
                    """.trimIndent(),
                ) as ParsedFrame.Event
            ).event as GatewayEvent.ClarifyRequested
        assertEquals("cl-partial", partiallyWrapped.clarifyId)
        assertEquals("Pick", partiallyWrapped.text)
        assertEquals(listOf("x"), partiallyWrapped.options)
    }

    @Test
    fun `approval pending carries a recovered prompt but keeps bare refreshes`() {
        val bare = event("approval.pending") as GatewayEvent.ApprovalPending
        assertEquals("s1", bare.sessionId)
        assertTrue(
            event(
                "approval.pending",
                """{"request_id":null,"description":null,"choices":[]}""",
            ) is GatewayEvent.ApprovalPending,
        )

        val recovered =
            event(
                "approval.pending",
                """
                {
                  "request_id":"req-recovered",
                  "tool_name":"terminal",
                  "host":"example.com",
                  "description":"Resume the command?",
                  "choices":["once","deny"]
                }
                """.trimIndent(),
            ) as? GatewayEvent.ApprovalRequested ?: error("expected recovered approval")
        assertEquals("req-recovered", recovered.requestId)
        assertEquals("terminal", recovered.toolName)
        assertEquals("example.com", recovered.host)
        assertEquals(listOf("once", "deny"), recovered.choices)
        assertEquals("s1", recovered.sessionId)
    }

    @Test
    fun `clarify supports batch and legacy payloads`() {
        val batch =
            event(
                "clarify.request",
                """
                {
                  "request_id": "cl-1",
                  "questions": [
                    {"qid": "q1", "question": "Which?", "choices": ["a", "b"]},
                    {"qid": "q2", "question": "Why?", "multi_select": true}
                  ]
                }
                """.trimIndent(),
            ) as? GatewayEvent.ClarifyRequested ?: error("expected clarify")
        assertEquals("cl-1", batch.clarifyId)
        assertEquals("q1", batch.questionId)
        assertEquals("1. Which?\n\n2. Why?", batch.text)
        assertEquals(listOf("a", "b"), batch.options)
        assertTrue(!batch.multiSelect)
        assertEquals(2, batch.questions.size)
        assertTrue(batch.questions[1].multiSelect)

        val legacy =
            event(
                "clarify.request",
                """{"clarify_id":"cl-2","qid":"one","question":"Pick","options":["x","y"],"multi_select":true}""",
            ) as GatewayEvent.ClarifyRequested
        assertEquals("cl-2", legacy.clarifyId)
        assertEquals("one", legacy.questionId)
        assertEquals("Pick", legacy.text)
        assertEquals(listOf("x", "y"), legacy.options)
        assertTrue(legacy.multiSelect)
        assertNull(legacy.promptId)
        assertNull(legacy.executionGeneration)
        assertTrue(legacy.lockedAnswers.isEmpty())

        val canonical =
            event(
                "clarify.request",
                """
                {
                  "prompt_id": "p-9",
                  "execution_generation": "7",
                  "question": "Which?",
                  "choices": ["a", "b"],
                  "answers": {"q1": "a", "q2": null}
                }
                """.trimIndent(),
            ) as GatewayEvent.ClarifyRequested
        assertEquals("p-9", canonical.promptId)
        assertEquals("p-9", canonical.clarifyId)
        assertEquals(7, canonical.executionGeneration)
        assertEquals(mapOf("q1" to "a", "q2" to ""), canonical.lockedAnswers)

        assertEquals(
            GatewayEvent.ClarifyExpired("cl-3", false, "s1"),
            event("clarify.expire", """{"clarify_id":"cl-3"}"""),
        )
        assertEquals(
            GatewayEvent.ClarifyExpired("cl-4", true, "s1"),
            event("clarify.settled", """{"prompt_id":"cl-4"}"""),
        )
    }

    @Test
    fun `clarify parses choices offered and detects secret questions`() {
        val batch =
            event(
                "clarify.request",
                """
                {
                  "prompt_id":"p-1",
                  "execution_generation":2,
                  "questions":[
                    {"qid":"q1","question":"Which?","choices_offered":["A","B"],"multi_select":true},
                    {"qid":"q2","question":"Paste password","type":"password"},
                    {"qid":"q3","question":"API token?","sensitive":true}
                  ],
                  "answers":{"q1":"A","q2":"hunter2","q3":"tok"}
                }
                """.trimIndent(),
            ) as GatewayEvent.ClarifyRequested
        assertEquals(listOf("A", "B"), batch.questions[0].choices)
        assertTrue(batch.questions[0].multiSelect)
        assertTrue(!batch.questions[0].secure)
        assertTrue(batch.questions[1].secure)
        assertTrue(batch.questions[2].secure)
        assertTrue(batch.secure)
        assertEquals(mapOf("q1" to "A", "q2" to "•••• sent", "q3" to "•••• sent"), batch.lockedAnswers)

        val legacy =
            event(
                "clarify.request",
                """{"qid":"q1","question":"Pick","choices_offered":["X","Y"]}""",
            ) as GatewayEvent.ClarifyRequested
        assertEquals(listOf("X", "Y"), legacy.options)
        assertTrue(!legacy.secure)

        val secret =
            event(
                "clarify.request",
                """{"qid":"q1","question":"Credential","secure":true,"answers":{"q1":"hunter2"}}""",
            ) as GatewayEvent.ClarifyRequested
        assertTrue(secret.secure)
        assertEquals(mapOf("q1" to "•••• sent"), secret.lockedAnswers)

        val inputType =
            event(
                "clarify.request",
                """{"questions":[{"qid":"q1","question":"Credential","input_type":"token"}]}""",
            ) as GatewayEvent.ClarifyRequested
        assertTrue(inputType.questions.single().secure)
    }

    @Test
    fun `process, done, error, status, notice, and change are recognized`() {
        val process =
            event("process.stdout", """{"pid":7,"line":"working"}""") as? GatewayEvent.Process
                ?: error("expected process")
        assertEquals("process.stdout", process.type)
        assertEquals(7, process.payload["pid"].toString().toInt())
        assertEquals("s1", process.sessionId)

        assertEquals(GatewayEvent.Done("s1"), event("done"))
        assertEquals(
            GatewayEvent.Failure("gateway crashed", "s1"),
            event("error", """{"message":"gateway crashed"}"""),
        )
        assertEquals(
            GatewayEvent.Status("heartbeat", "alive", "s1"),
            event("status.update", """{"kind":"heartbeat","text":"alive"}"""),
        )
        assertEquals(
            GatewayEvent.Notice("heads up", "info", "toast", "s1"),
            event(
                "notification.show",
                """{"text":"heads up","level":"info","kind":"toast"}""",
            ),
        )
        assertEquals(
            GatewayEvent.Change("sessions.changed"),
            event("sessions.changed"),
        )
    }

    @Test
    fun `session live flags derive from the gateway status`() {
        val working =
            event(
                "session.info",
                """{"status":"working","title":"Hermes"}""",
            ) as GatewayEvent.SessionInfo
        assertEquals("working", working.status)
        assertEquals("Hermes", working.title)
        assertEquals("s1", working.sessionId)

        assertEquals(
            GatewayEvent.SessionStatus("streaming", true, "s1"),
            event("session.status", """{"status":"streaming"}"""),
        )
        assertEquals(
            GatewayEvent.SessionStatus("idle", false, "s1"),
            event("session.status", """{"status":"idle"}"""),
        )
        assertEquals(
            GatewayEvent.SessionStatus(null, null, "s1"),
            event("session.status", "{}"),
        )
    }

    @Test
    fun `session info carries the session model and mutation fences`() {
        val info =
            event(
                "session.info",
                """{"status":"idle","model":"gpt-5","provider":"openai","revision":7,"execution_generation":2}""",
            ) as GatewayEvent.SessionInfo

        assertEquals("gpt-5", info.model)
        assertEquals("openai", info.provider)
        assertEquals(7, info.revision)
        assertEquals(2, info.executionGeneration)
    }

    @Test
    fun `json-rpc responses and server requests are classified`() {
        val response =
            GatewayEventParser.parse(
                """{"jsonrpc":"2.0","id":"7","result":{"ok":true}}""",
            ) as ParsedFrame.Response
        assertEquals("7", response.id)
        assertEquals(
            true,
            response.result
                ?.jsonObject
                ?.get("ok")
                ?.toString()
                ?.toBoolean(),
        )

        val error =
            GatewayEventParser.parse(
                """{"jsonrpc":"2.0","id":8,"error":{"code":-32601,"message":"unknown"}}""",
            ) as ParsedFrame.ResponseError
        assertEquals("8", error.id)
        assertEquals(-32601, error.error.code)
        assertEquals("unknown", error.error.message)

        val request =
            GatewayEventParser.parse(
                """{"jsonrpc":"2.0","id":"srv-1","method":"approval.request","params":{"session_id":"s1"}}""",
            ) as ParsedFrame.ServerRequest
        assertEquals("srv-1", request.id)
        assertEquals("approval.request", request.method)
        assertEquals("s1", request.params["session_id"].toString().trim('"'))
        val projected = request.event as? GatewayEvent.ApprovalRequested ?: error("expected approval projection")
        assertEquals("s1", projected.sessionId)
        // The JSON-RPC request id is the prompt identity when the params omit one.
        assertEquals("srv-1", projected.requestId)

        val unhandled =
            GatewayEventParser.parse(
                """{"jsonrpc":"2.0","id":"srv-2","method":"config.get","params":{}}""",
            ) as ParsedFrame.ServerRequest
        assertNull(unhandled.event)

        val canonicalClarify =
            GatewayEventParser.parse(
                """
                {"jsonrpc":"2.0","id":"srv-3","method":"clarify","params":{
                  "session_id":"s1",
                  "questions":[{"qid":"q1","question":"Which?","choices":["a"]}],
                  "answers":{"q1":"a"}
                }}
                """.trimIndent(),
            ) as ParsedFrame.ServerRequest
        val clarify = canonicalClarify.event as? GatewayEvent.ClarifyRequested ?: error("expected clarify projection")
        assertEquals("srv-3", clarify.clarifyId)
        assertEquals("q1", clarify.questionId)
        assertEquals(listOf("a"), clarify.options)
        assertEquals(mapOf("q1" to "a"), clarify.lockedAnswers)

        val canonicalApproval =
            GatewayEventParser.parse(
                """
                {"jsonrpc":"2.0","id":"srv-4","method":"approval","params":{
                  "session_id":"s1",
                  "request_id":"req-9",
                  "choices":["once","deny"]
                }}
                """.trimIndent(),
            ) as ParsedFrame.ServerRequest
        val approval = canonicalApproval.event as? GatewayEvent.ApprovalRequested ?: error("expected approval projection")
        assertEquals("req-9", approval.requestId)
        assertFalse(approval.allowAll)

        val settled =
            GatewayEventParser.parse(
                """{"jsonrpc":"2.0","id":"srv-5","method":"clarify.settled","params":{"session_id":"s1"}}""",
            ) as ParsedFrame.ServerRequest
        assertEquals(
            GatewayEvent.ClarifyExpired("srv-5", true, "s1"),
            settled.event,
        )
    }

    @Test
    fun `unknown, malformed, and incomplete frames never throw`() {
        val unknown = (event("queue.updated") as GatewayEvent.Unknown)
        assertEquals("queue.updated", unknown.type)
        assertNull(unknown.sessionId)

        assertTrue(GatewayEventParser.parse("not-json") is ParsedFrame.Invalid)
        assertTrue(GatewayEventParser.parse("{}") is ParsedFrame.Invalid)
        assertTrue(
            GatewayEventParser.parse("""{"method":"event","params":{}}""") is ParsedFrame.Invalid,
        )

        val missingPayload =
            (event("message.delta") as GatewayEvent.MessageDelta)
        assertEquals("", missingPayload.text)

        val primitivePayload =
            event(
                type = "message.delta",
                payload = "\"raw\"",
            ) as GatewayEvent.MessageDelta
        assertEquals("", primitivePayload.text)

        val noSession =
            GatewayEventParser.parse(
                """{"method":"event","params":{"type":"message.done","payload":{}}}""",
            ) as ParsedFrame.Event
        assertNull((noSession.event as GatewayEvent.MessageDone).sessionId)
    }

    @Test
    fun `backoff doubles to the ceiling`() {
        val config =
            GatewayConfig(
                initialBackoffMillis = 1_000L,
                maxBackoffMillis = 30_000L,
                factor = 2.0,
            )
        assertEquals(1_000L, backoffDelayMillis(config, 1))
        assertEquals(2_000L, backoffDelayMillis(config, 2))
        assertEquals(4_000L, backoffDelayMillis(config, 3))
        assertEquals(8_000L, backoffDelayMillis(config, 4))
        assertEquals(16_000L, backoffDelayMillis(config, 5))
        assertEquals(30_000L, backoffDelayMillis(config, 6))
        assertEquals(30_000L, backoffDelayMillis(config, 20))

        val flat = GatewayConfig(initialBackoffMillis = 1_000L, maxBackoffMillis = 30_000L, factor = 1.0)
        assertEquals(1_000L, backoffDelayMillis(flat, Int.MAX_VALUE))

        val slow = GatewayConfig(initialBackoffMillis = 1L, maxBackoffMillis = 30_000L, factor = 1.0001)
        assertTrue(backoffDelayMillis(slow, Int.MAX_VALUE) in 1L..30_000L)
    }

    private fun event(
        type: String,
        payload: String = "{}",
        sessionId: String? = "s1",
    ): GatewayEvent {
        val sessionField = if (sessionId == null) "" else ",\"session_id\":\"$sessionId\""
        val raw =
            """{"jsonrpc":"2.0","method":"event","params":{"type":"$type"$sessionField,"payload":$payload}}"""
        val parsed = GatewayEventParser.parse(raw)
        return (parsed as? ParsedFrame.Event)?.event ?: error("expected event, got $parsed")
    }
}
