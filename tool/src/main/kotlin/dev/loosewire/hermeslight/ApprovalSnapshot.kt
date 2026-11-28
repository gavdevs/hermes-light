package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.GatewayEventParser
import dev.loosewire.hermeslight.net.ParsedFrame
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Validate the whole snapshot before allowing absence to settle any request. */
internal fun pendingApprovals(
    session: String,
    result: JsonElement?,
): List<GatewayEvent.ApprovalRequested> {
    val entries = (result as? JsonObject)?.get("approvals") as? JsonArray
    checkNotNull(entries) { "Dashboard returned no pending-approval snapshot" }
    return entries.map { entry ->
        val payload = entry as? JsonObject ?: error("Dashboard returned an invalid pending approval")
        val frame =
            buildJsonObject {
                put("method", "event")
                put(
                    "params",
                    buildJsonObject {
                        put("type", "approval.request")
                        put("session_id", session)
                        put("payload", payload)
                    },
                )
            }
        val event = (GatewayEventParser.parse(frame.toString()) as? ParsedFrame.Event)?.event
        check(event is GatewayEvent.ApprovalRequested && !event.requestId.isNullOrBlank()) {
            "Dashboard returned an incomplete pending approval"
        }
        event
    }
}

internal fun AppState.reconcileApprovals(
    session: String,
    events: List<GatewayEvent.ApprovalRequested>,
): AppState {
    var next = this
    val present = events.mapNotNull { it.requestId }.toSet()
    val known =
        desktopNotices[session].orEmpty().filterNot { it.clarification }.map { it.id } +
            conversations[session]?.approvals.orEmpty().mapNotNull { it.request.requestId }
    for (id in known.distinct()) if (id !in present) next = next.settleApproval(session, id)
    for (event in events) next = reduceGatewayEvent(next, event, session)
    return next
}
