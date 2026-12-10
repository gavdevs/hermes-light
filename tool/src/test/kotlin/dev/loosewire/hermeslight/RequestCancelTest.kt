/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. One withdrawn prompt must not close its sibling.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.ApprovalKind
import dev.loosewire.hermeslight.net.GatewayEvent
import kotlin.test.Test
import kotlin.test.assertEquals

class RequestCancelTest {
    private fun approval(id: String): GatewayEvent.ApprovalRequested =
        GatewayEvent.ApprovalRequested(
            requestId = id,
            kind = ApprovalKind.COMMAND,
            command = "rm -rf build",
            description = "delete build",
            path = null,
            host = null,
            label = null,
            risk = null,
            choices = listOf("once", "deny"),
            sessionId = "s",
            promptId = null,
            executionGeneration = null,
        )

    @Test
    fun `request cancel expires only the matching prompt`() {
        val conversation =
            Conversation()
                .reduce(approval("req-1"))
                .reduce(approval("req-2"))
        assertEquals(2, conversation.approvals.size)

        val after = conversation.reduce(GatewayEvent.RequestCancelled("req-1", "approval", "timeout", "s"))

        assertEquals(DecisionStatus.EXPIRED, after.approvals.single { it.request.requestId == "req-1" }.status)
        assertEquals(DecisionStatus.PENDING, after.approvals.single { it.request.requestId == "req-2" }.status)
    }
}
