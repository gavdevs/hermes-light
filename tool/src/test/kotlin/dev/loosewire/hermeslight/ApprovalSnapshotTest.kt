package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.GatewayEventParser
import dev.loosewire.hermeslight.net.ParsedFrame
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.ui.readerRows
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
    fun `direct clarify params body is idempotent and exposes every option`() {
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
        assertEquals("Which environment?", message.body)
        assertEquals(listOf("staging", "production"), message.actions.map { it.label })
        assertEquals(
            listOf("clarify:c-direct:q1:0", "clarify:c-direct:q1:1"),
            message.actions.mapNotNull { it.action },
        )
        assertEquals("tool: clarify · site: deploy.example", message.origin)
        assertEquals(
            listOf("staging", "production"),
            twice
                .threadUi()
                .messages
                .readerRows()
                .filter { it.action != null }
                .map { it.body },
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
}
