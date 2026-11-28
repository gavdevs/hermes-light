package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.ApprovalKind
import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.ThreadPosition
import dev.loosewire.hermeslight.ui.common.threadRestoreTarget
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationRowsTest {
    private fun approval(
        choices: List<String>,
        toolName: String? = null,
        label: String? = null,
        description: String? = null,
        host: String? = null,
        path: String? = null,
        risk: String? = null,
        allowAll: Boolean = false,
    ) = GatewayEvent.ApprovalRequested(
        requestId = "request:with:colons",
        kind = if (host != null) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
        command = "write report",
        description = description,
        path = path,
        host = host,
        label = label,
        risk = risk,
        choices = choices,
        sessionId = "a",
        allowAll = allowAll,
        toolName = toolName,
    )

    @Test
    fun `approval actions start on Yes and never invent Always`() {
        val conversation = Conversation().reduce(approval(listOf("once", "deny")))
        val actions = conversation.liveRows().filter { it.action?.startsWith("approval:") == true }
        assertEquals(listOf("Yes", "No"), actions.map { it.body })
        assertEquals("approval:request:with:colons:once", actions.first().action)
        val sending = conversation.markApprovalSending("request:with:colons", "once")
        assertTrue(sending.liveRows().none { it.action?.startsWith("approval:") == true })
        assertTrue(sending.liveRows().any { it.body == "sending…" })
        val acknowledged = sending.reduce(GatewayEvent.ApprovalReceived("request:with:colons", "a"))
        val acknowledgedRows = acknowledged.liveRows()
        assertTrue(acknowledgedRows.none { it.body == "sending…" })
        assertTrue(acknowledgedRows.any { it.body == "acknowledged — awaiting gateway" })
        // Display acknowledgement is not settlement: no answer rows and no settled claim.
        assertTrue(acknowledgedRows.none { it.action?.startsWith("approval:") == true })
        assertTrue(acknowledgedRows.none { it.body == "approval settled" })
        assertNull(acknowledgedRows.blockingDecisionFocusId())
        val settled = acknowledged.settleApprovalResponse("request:with:colons")
        assertTrue(settled.liveRows().any { it.body == "approval settled" })
        val expired =
            acknowledged.reduce(
                GatewayEvent.ApprovalCancelled("a", reason = "interrupted", requestIds = listOf("request:with:colons")),
            )
        assertTrue(expired.liveRows().any { it.body == "expired — answer on desktop" })
    }

    @Test
    fun `approval rows pair the question with the requesting tool and permitted choices`() {
        val allowed =
            Conversation()
                .reduce(
                    approval(
                        listOf("once", "session", "always", "deny"),
                        toolName = "terminal",
                        label = "Run formatter?",
                        path = "/work",
                        risk = "writes files",
                        allowAll = true,
                    ),
                ).liveRows()
        assertTrue(allowed.any { it.body == "Run formatter?" })
        val context = allowed.single { it.id == "approval:request:with:colons:origin" }.body
        assertEquals("tool: terminal · path: /work · command: write report · risk: writes files", context)
        val choices = allowed.filter { it.action?.startsWith("approval:") == true }
        assertEquals(listOf("Yes", "No", "Always"), choices.map { it.body })
        assertTrue(allowed.none { it.body == "Session" })

        val unpermitted =
            Conversation()
                .reduce(
                    approval(
                        listOf("once", "always", "deny"),
                        toolName = "terminal",
                        host = "example.com",
                    ),
                ).liveRows()
        assertEquals(
            listOf("Yes", "No"),
            unpermitted.filter { it.action?.startsWith("approval:") == true }.map { it.body },
        )
        assertTrue(unpermitted.any { it.id == "approval:request:with:colons:origin" && it.body.contains("site: example.com") })
    }

    @Test
    fun `blocking focus starts on Yes then the first clarify option`() {
        val approvalRows = Conversation().reduce(approval(listOf("once", "deny"))).liveRows()
        assertEquals("approval:request:with:colons:once", approvalRows.blockingDecisionFocusId())

        val clarify =
            GatewayEvent.ClarifyRequested(
                clarifyId = "c1",
                questionId = "q1",
                text = "Which?",
                options = listOf("Alpha", "Beta"),
                multiSelect = false,
                questions = emptyList(),
                sessionId = "a",
            )
        val clarifyRows = Conversation().reduce(clarify).liveRows()
        assertEquals("clarify:c1:q1:0", clarifyRows.blockingDecisionFocusId())

        val settled = Conversation().reduce(clarify).reduce(GatewayEvent.ClarifyExpired("c1", true, "a"))
        assertNull(settled.liveRows().blockingDecisionFocusId())
    }

    @Test
    fun `an approval without offered choices is a desktop placeholder with no focus target`() {
        val rows = Conversation().reduce(approval(emptyList(), toolName = "terminal")).liveRows()
        assertTrue(rows.any { it.body == "Details unavailable — answer on desktop" })
        assertTrue(rows.none { it.action?.startsWith("approval:") == true })
        assertNull(rows.blockingDecisionFocusId())
    }

    @Test
    fun `restoring a thread prioritises the blocking decision over the saved position`() {
        val earlier =
            listOf(
                ThreadMessageUi("1", ThreadMessageKind.User, body = "earlier"),
                ThreadMessageUi("2", ThreadMessageKind.Assistant, body = "reply"),
            )
        val rows = earlier + Conversation().reduce(approval(listOf("once", "deny"))).liveRows()
        val focusId = rows.blockingDecisionFocusId()
        assertEquals("approval:request:with:colons:once", focusId)
        val blocking = threadRestoreTarget(rows, ThreadPosition("1"), focusId)
        assertEquals(focusId, blocking?.id)
        assertEquals(rows.indexOfFirst { it.id == focusId }, blocking?.index)

        val saved = threadRestoreTarget(rows, ThreadPosition("1"))
        assertEquals("1", saved?.id)
        // A stale action id (for example, answered between composition and restore) falls back.
        val stale = threadRestoreTarget(rows, ThreadPosition("1"), "approval:gone:once")
        assertEquals("1", stale?.id)
        val newest = threadRestoreTarget(rows, null)
        assertEquals(rows.last().id, newest?.id)
        assertTrue(newest?.alignBottom == true)
    }

    @Test
    fun `pending and rejected prompts are not rendered as delivered users`() {
        val pending = Conversation(composer = "hello").submit("p", "hello", 10)
        assertTrue(pending.liveRows().any { it.body.contains("pending: hello") })
        assertTrue(pending.liveRows().none { it.kind == ThreadMessageKind.User })
        val rejected = pending.submitResult("p", null, "Not allowed")
        assertEquals("hello", rejected.composer)
        assertTrue(rejected.liveRows().any { it.action == "retry:p" })
        assertTrue(rejected.liveRows().any { it.kind == ThreadMessageKind.Error && it.body == "Not allowed" })
        assertTrue(rejected.liveRows().none { it.kind == ThreadMessageKind.User })
    }

    @Test
    fun `conflict row offers a new chat instead of retry and hides it while recovering`() {
        val text = "  keep\n\nthis exact text  "
        val failed =
            Conversation()
                .submit("p", text)
                .submitResult("p", null, "rejected (4090)", rejectionCode = SESSION_CONFLICT_CODE)

        val rows = failed.liveRows()
        assertTrue(rows.any { it.body == "$SESSION_CONFLICT_ERROR: $text" })
        assertTrue(rows.none { it.action == "retry:p" })
        val action = rows.single { it.action?.startsWith("new-chat:") == true }
        assertEquals("start a new chat here", action.body)
        assertEquals("new-chat:p", action.action)

        val recovering =
            failed.copy(
                prompts = failed.prompts.map { it.copy(recovering = true) },
            )
        val recoveringRows = recovering.liveRows()
        assertTrue(recoveringRows.any { it.body == "$SESSION_CONFLICT_ERROR: $text" })
        assertTrue(recoveringRows.any { it.body == "creating session…" })
        assertTrue(recoveringRows.none { it.action?.startsWith("new-chat:") == true })
        assertTrue(recoveringRows.none { it.action == "retry:p" })
    }

    @Test
    fun `queue cancellation needs a receipt and streamed caret waits for gateway completion`() {
        val queued =
            Conversation(running = true)
                .submit("p", "next")
                .submitResult("p", buildJsonObject { put("status", "queued") })
        assertTrue(queued.liveRows().none { it.action == "cancel:p" })
        val receipted =
            queued.submitResult(
                "p",
                buildJsonObject {
                    put("status", "queued")
                    put("admission_id", "a1")
                },
            )
        assertTrue(receipted.liveRows().any { it.action == "cancel:p" })
        val streaming =
            Conversation()
                .reduce(GatewayEvent.MessageStart("t", "a"))
                .reduce(GatewayEvent.MessageDelta("answer", "a"))
        assertEquals("answer ▏", streaming.liveRows().single { it.kind == ThreadMessageKind.Assistant }.body)
        val interrupted = streaming.beginStop().stopResult()
        assertTrue(interrupted.running)
        assertEquals("answer ▏", interrupted.liveRows().single { it.kind == ThreadMessageKind.Assistant }.body)
        val done = interrupted.reduce(GatewayEvent.Done("a"))
        assertFalse(done.running)
        assertEquals("answer", done.liveRows().single { it.kind == ThreadMessageKind.Assistant }.body)
    }

    @Test
    fun `expired clarify has no remaining selectable options`() {
        val request = GatewayEvent.ClarifyRequested("q", "q1", "Which?", listOf("A", "B"), false, emptyList(), "a")
        val pending = Conversation().reduce(request)
        assertEquals(listOf("A", "B"), pending.liveRows().filter { it.action?.startsWith("clarify:") == true }.map { it.body })
        val expired = pending.reduce(GatewayEvent.ClarifyExpired("q", false, "a"))
        assertTrue(expired.liveRows().none { it.action?.startsWith("clarify:") == true })
        assertTrue(expired.liveRows().any { it.body == "expired — answer on desktop" })
    }
}
