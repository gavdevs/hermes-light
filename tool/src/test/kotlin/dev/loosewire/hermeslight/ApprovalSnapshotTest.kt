package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.hermesJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
        val actions =
            Conversation(approvals = listOf(decision))
                .liveRows()
                .filter { it.action != null }
                .map { it.body }
        assertEquals(listOf("Yes", "No"), actions)
        val reopened = recovered.copy(selectedSession = session)
        assertTrue(reopened.threadUi().messages.any { it.action == "approval:req:once" })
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
        assertFalse(conversation.liveRows().any { it.action != null })
    }

    @Test
    fun `malformed snapshots cannot be mistaken for absence`() {
        for (raw in listOf("{}", """{"approvals":[null]}""", """{"approvals":[{}]}""")) {
            assertFailsWith<IllegalStateException> { pendingApprovals("s", hermesJson.parseToJsonElement(raw)) }
        }
    }
}
