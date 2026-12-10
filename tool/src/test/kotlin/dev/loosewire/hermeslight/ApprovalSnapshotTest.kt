package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.ApprovalKind
import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.GatewayEventParser
import dev.loosewire.hermeslight.net.ParsedFrame
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.ui.readerRows
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApprovalSnapshotTest {
    @Test
    fun `cold reconnect discovers an idle session approval without answering it`() {
        val result = hermesJson.parseToJsonElement("""{"sessions":[{"session_key":"waiting","status":"idle"}]}""")
        assertTrue(activeSessionIds(result, { it }).isEmpty())
        val session = activeSessionIds(result, { it }, includeIdle = true).single()
        val events =
            pendingApprovals(
                session,
                hermesJson.parseToJsonElement(
                    """{"approvals":[{"request_id":"req","description":"Proceed?","choices":["once","deny"]}]}""",
                ),
            )
        val recovered = AppState(selectedSession = "other").reconcileApprovals(session, events)
        val decision =
            recovered.conversations
                .getValue(session)
                .approvals
                .single()
        assertEquals(DecisionStatus.PENDING, decision.status)
        assertNull(decision.choice)
        assertEquals(session, recovered.statusStripUi()?.sessionId)
        assertEquals("other", recovered.selectedSession)
        val row = Conversation(approvals = listOf(decision)).liveRows().single()
        assertEquals("Proceed?", row.body)
        assertEquals(listOf("Yes", "No"), row.actions.map { it.label })
        assertEquals(listOf("approval:req:once", "approval:req:deny"), row.actions.mapNotNull { it.action })
        val reopened = recovered.copy(selectedSession = session)
        val restored = reopened.threadUi().messages.single()
        assertEquals(listOf("Yes", "No"), restored.actions.map { it.label })
        assertTrue(restored.actions.any { it.action == "approval:req:once" })
    }

    @Test
    fun `recovered snapshot prompt id and context are projected safely`() {
        val events =
            pendingApprovals(
                "s",
                hermesJson.parseToJsonElement(
                    """
                    {"approvals":[{
                      "prompt_id":"p-cold",
                      "label":"Read folder",
                      "path":"/etc",
                      "tool_name":"filesystem",
                      "host":"example.com"
                    }]}
                    """.trimIndent(),
                ),
            )
        val request = events.single()
        assertEquals("p-cold", request.requestId)
        assertEquals("p-cold", request.promptId)
        assertEquals("filesystem", request.toolName)
        assertEquals("example.com", request.host)
        val state = AppState().reconcileApprovals("s", events)
        val row =
            state
                .copy(selectedSession = "s")
                .threadUi()
                .messages
                .single()
        assertEquals("Read folder", row.body)
        assertTrue(row.origin.orEmpty().contains("tool: filesystem"))
        assertTrue(row.origin.orEmpty().contains("site: example.com"))
        assertEquals(listOf("Yes", "No"), row.actions.map { it.label })
        assertEquals(listOf("approval:p-cold:once", "approval:p-cold:deny"), row.actions.mapNotNull { it.action })

        val blankRequestId =
            pendingApprovals(
                "s",
                hermesJson.parseToJsonElement(
                    """{"approvals":[{"request_id":"","prompt_id":"p-blank","description":"Proceed?"}]}""",
                ),
            ).single()
        assertEquals("p-blank", blankRequestId.requestId)
        assertEquals("p-blank", blankRequestId.promptId)
    }

    @Test
    fun `direct clarify without canonical fences is idempotent and read only`() {
        val raw =
            """
            {"jsonrpc":"2.0","method":"event","params":{
              "type":"clarify.request",
              "session_id":"a",
              "request_id":"c-direct",
              "qid":"q1",
              "question":"Which environment?",
              "options":["staging","production"],
              "tool_name":"clarify",
              "host":"deploy.example"
            }}
            """.trimIndent()
        val parsed = GatewayEventParser.parse(raw) as? ParsedFrame.Event ?: error("expected clarify")
        val event = parsed.event as? GatewayEvent.ClarifyRequested ?: error("expected clarify")
        assertEquals("c-direct", event.clarifyId)
        assertEquals("q1", event.questionId)
        assertEquals(listOf("staging", "production"), event.options)
        assertEquals("clarify", event.toolName)
        assertEquals("deploy.example", event.host)

        val once = reduceGatewayEvent(AppState(selectedSession = "a"), event, "a")
        val twice = reduceGatewayEvent(once, event, "a")
        val decisions = twice.conversations.getValue("a").clarifications
        val decision = decisions.single()
        assertEquals("c-direct", decision.request.clarifyId)
        assertEquals(1, decisions.size)
        val message = twice.threadUi().messages.single()
        assertEquals("Which environment?\nanswer on desktop", message.body)
        assertTrue(message.actions.isEmpty())
        assertEquals("tool: clarify · site: deploy.example", message.origin)
        assertTrue(
            twice
                .threadUi()
                .messages
                .readerRows()
                .none { it.action != null },
        )
    }

    @Test
    fun `request-bearing approval pending renders while a bare refresh stays notice only`() {
        val parsed =
            GatewayEventParser.parse(
                """
                {"method":"event","params":{
                  "type":"approval.pending",
                  "session_id":"s",
                  "request_id":"req-cold",
                  "tool_name":"terminal",
                  "description":"Resume?",
                  "choices":["once","deny"]
                }}
                """.trimIndent(),
            ) as ParsedFrame.Event
        val recovered =
            parsed.event as? GatewayEvent.ApprovalRequested ?: error("expected request-bearing pending")
        assertEquals("req-cold", recovered.requestId)
        val state = reduceGatewayEvent(AppState(selectedSession = "s"), recovered, "s")
        val row = state.threadUi().messages.single()
        assertEquals("Resume?", row.body)
        assertEquals(listOf("Yes", "No"), row.actions.map { it.label })
        assertEquals("tool: terminal", row.origin)
        val refreshed = reduceGatewayEvent(state, GatewayEvent.ApprovalPending("s"), "s")
        val refreshedRow = refreshed.threadUi().messages.single()
        assertEquals(row.id, refreshedRow.id)
        assertEquals(listOf("Yes", "No"), refreshedRow.actions.map { it.label })

        val bare =
            (
                GatewayEventParser.parse(
                    """{"method":"event","params":{"type":"approval.pending","session_id":"s"}}""",
                ) as? ParsedFrame.Event
            )?.event
        assertEquals(GatewayEvent.ApprovalPending("s"), bare)
    }

    @Test
    fun `valid absence settles stale decision and clears home attention`() {
        val pending =
            pendingApprovals(
                "s",
                hermesJson.parseToJsonElement("""{"approvals":[{"request_id":"req","choices":["once","deny"]}]}"""),
            )
        val state = AppState().reconcileApprovals("s", pending)
        val settled = state.reconcileApprovals("s", pendingApprovals("s", hermesJson.parseToJsonElement("""{"approvals":[]}""")))
        val conversation = settled.conversations.getValue("s")
        assertEquals(DecisionStatus.SETTLED, conversation.approvals.single().status)
        assertNull(settled.statusStripUi())
        val message = conversation.liveRows().single()
        assertTrue(message.actions.isEmpty())
    }

    @Test
    fun `malformed snapshots cannot be mistaken for absence`() {
        for (raw in listOf("{}", """{"approvals":[null]}""", """{"approvals":[{}]}""")) {
            assertFailsWith<IllegalStateException> { pendingApprovals("s", hermesJson.parseToJsonElement(raw)) }
        }
    }

    // ── The fences a snapshot omits ──────────────────────────────────────

    @Test
    fun `cold resume recovers an approval with the fences its answer needs`() {
        val payloads =
            listOf(
                """{"prompts":[{"kind":"approval","prompt_id":"3d000a50","execution_generation":4,
                    "command":"rm -rf /home/gav/Projects/BrightHermes","description":"recursive delete",
                    "choices":["once","deny"],"timeout_s":3600}]}""",
                """{"open_requests":[{"id":"srq-1","method":"approval","params":{"session_id":"runtime",
                    "prompt_id":"3d000a50","execution_generation":4,"request_id":"3d000a50",
                    "command":"rm -rf /home/gav/Projects/BrightHermes","description":"recursive delete",
                    "choices":["once","deny"]}}]}""",
            )
        for (payload in payloads) {
            val snapshot = hermesJson.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject
            val request = GatewayEventParser.recoveredApprovals(snapshot, "runtime").single()
            assertEquals("3d000a50", request.requestId)
            assertEquals("3d000a50", request.promptId)
            assertEquals(4, request.executionGeneration)

            var state = AppState(selectedSession = "stored")
            repeat(2) { state = reduceGatewayEvent(state, request, "stored") }
            val conversation = state.conversations.getValue("stored")
            val decision = conversation.approvals.single()
            assertEquals(DecisionStatus.PENDING, decision.status)
            val params = decision.respondParams("once", sessionId = "runtime")
            assertTrue(params != null)
            assertEquals(
                setOf("session_id", "execution_generation", "prompt_id", "choice"),
                params.keys,
            )
            assertEquals("3d000a50", params["prompt_id"]?.jsonPrimitive?.content)
            assertEquals("4", params["execution_generation"]?.jsonPrimitive?.content)
            val row = state.threadUi().messages.single()
            assertEquals(listOf("Yes", "No"), row.actions.map { it.label })
        }
    }

    @Test
    fun `a legacy pending_approval alias is recovered only with both fences`() {
        val snapshot =
            hermesJson.parseToJsonElement(
                """{"pending_approval":{"request_id":"r1","prompt_id":"r1","execution_generation":4,
                    "command":"rm -rf build","description":"recursive delete","choices":["once","deny"]}}""",
            ) as kotlinx.serialization.json.JsonObject
        val fenced = GatewayEventParser.recoveredApprovals(snapshot, "runtime").single()
        assertEquals("r1", fenced.promptId)
        assertEquals(4, fenced.executionGeneration)

        // The legacy TUI projection sends the same object without fences: nothing to answer with.
        val sparse =
            GatewayEventParser.recoveredApprovals(
                hermesJson.parseToJsonElement(
                    """{"pending_approval":{"request_id":"r1","command":"rm -rf build","choices":["once","deny"]}}""",
                ) as kotlinx.serialization.json.JsonObject,
                "runtime",
            )
        assertTrue(sparse.isEmpty())
    }

    @Test
    fun `a resume prompt without both fences is not recovered`() {
        for (raw in listOf(
            """{"prompts":[{"kind":"approval","prompt_id":"p","command":"ls","choices":["once","deny"]}]}""",
            """{"prompts":[{"kind":"approval","execution_generation":4,"command":"ls","choices":["once","deny"]}]}""",
            """{"prompts":[{"kind":"clarify","prompt_id":"c1","execution_generation":1,"question":"Which?"}]}""",
        )) {
            val snapshot = hermesJson.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject
            val recovered = GatewayEventParser.recoveredApprovals(snapshot, "runtime")
            assertTrue(recovered.isEmpty())
        }
    }

    @Test
    fun `a sparse sweep projection never erases the recovered fences`() {
        val snapshot =
            hermesJson.parseToJsonElement(
                """{"prompts":[{"kind":"approval","prompt_id":"3d000a50","execution_generation":4,
                    "command":"rm -rf build","description":"recursive delete","choices":["once","deny"]}]}""",
            ) as kotlinx.serialization.json.JsonObject
        val recovered = GatewayEventParser.recoveredApprovals(snapshot, "runtime").single()
        var state = reduceGatewayEvent(AppState(selectedSession = "s"), recovered, "s")
        // `approval.pending` names the same request and carries no fences.
        state =
            state.reconcileApprovals(
                "s",
                pendingApprovals(
                    "s",
                    hermesJson.parseToJsonElement(
                        """{"approvals":[{"request_id":"3d000a50","command":"rm -rf build","description":"recursive delete","choices":["once","deny"]}]}""",
                    ),
                ),
            )
        val conversation = state.conversations.getValue("s")
        val decision = conversation.approvals.single()
        assertEquals(DecisionStatus.PENDING, decision.status)
        assertEquals("3d000a50", decision.request.promptId)
        assertEquals(4, decision.request.executionGeneration)
        assertTrue(decision.respondParams("deny", sessionId = "runtime") != null)
    }

    @Test
    fun `a fence-less approval refuses the press instead of sending`() {
        val decision =
            ApprovalDecision(
                GatewayEvent.ApprovalRequested(
                    requestId = "req",
                    kind = ApprovalKind.COMMAND,
                    command = "rm -rf build",
                    description = "recursive delete",
                    path = null,
                    host = null,
                    label = null,
                    risk = null,
                    choices = listOf("once", "deny"),
                    sessionId = "s",
                ),
            )
        assertEquals(listOf("once", "deny"), decision.allowedChoices())
        assertNull(decision.respondParams("once", sessionId = "runtime"))
        assertNull(decision.respondParams("deny", sessionId = "runtime"))
    }
}
