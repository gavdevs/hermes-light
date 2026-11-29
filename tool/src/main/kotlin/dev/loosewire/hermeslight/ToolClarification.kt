package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.asStringOrNull
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.stringOrNull
import dev.loosewire.hermeslight.ui.ThreadActionUi
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A tool-result question, distinct from the gateway's event/lock clarification protocol. */
data class ToolClarification(
    val index: Int,
    val question: String,
    val choices: List<String>,
    val status: DecisionStatus,
    val answer: String?,
    val clarifyId: String?,
    val requestId: String?,
    val questionId: String?,
)

data class ToolClarifyAnswer(
    val status: DecisionStatus,
    val label: String,
    val error: String? = null,
)

internal fun toolClarifications(content: JsonElement?): List<ToolClarification> {
    val root =
        content as? JsonObject
            ?: content.asStringOrNull()?.let { text ->
                if (!text.trimStart().startsWith("{")) return emptyList()
                runCatching { hermesJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            } ?: return emptyList()
    val responses = root["responses"] as? JsonArray ?: return emptyList()
    return responses.mapIndexedNotNull { index, element ->
        val response = element as? JsonObject ?: return@mapIndexedNotNull null
        val offered = response["choices_offered"] as? JsonArray ?: return@mapIndexedNotNull null
        val choices = offered.mapNotNull { it.asStringOrNull() }
        val status = response.stringOrNull("status")?.lowercase()
        val outcome = root.stringOrNull("outcome")?.lowercase()
        val expired = outcome == "undelivered" || outcome == "expired" || status == "expired"
        ToolClarification(
            index = index,
            question = response.stringOrNull("question") ?: "Clarification",
            choices = choices,
            status =
                when {
                    status == "answered" -> DecisionStatus.SETTLED
                    expired -> DecisionStatus.EXPIRED
                    else -> DecisionStatus.PENDING
                },
            answer = response.stringOrNull("user_response"),
            clarifyId = response.stringOrNull("clarify_id") ?: root.stringOrNull("clarify_id"),
            requestId = response.stringOrNull("request_id") ?: root.stringOrNull("request_id"),
            questionId = response.stringOrNull("question_id") ?: root.stringOrNull("question_id"),
        )
    }
}

internal fun ToolClarification.key(rowId: Int): String = "clarify:tool:$rowId:$index"

/** Authoritative terminal results win over an in-flight phone answer. */
internal fun ToolClarification.effectiveStatus(local: ToolClarifyAnswer?): DecisionStatus =
    if (status == DecisionStatus.PENDING) local?.status ?: status else status

internal fun ToolClarification.rows(
    rowId: Int,
    timestamp: String?,
    toolName: String?,
    local: ToolClarifyAnswer?,
): ThreadMessageUi {
    val key = key(rowId)
    val state = effectiveStatus(local)
    val answer = if (status == DecisionStatus.SETTLED) answer else local?.label
    val detail =
        when (state) {
            DecisionStatus.PENDING -> local?.error
            DecisionStatus.SENDING -> "sending…"
            DecisionStatus.SETTLED -> "answered" + (answer?.let { " — $it" } ?: "")
            DecisionStatus.EXPIRED -> "expired — answer on desktop"
        }
    return ThreadMessageUi(
        id = key,
        kind = ThreadMessageKind.Clarify,
        body = question + (detail?.let { "\n$it" } ?: ""),
        timestamp = timestamp,
        origin = "tool: ${toolName ?: "clarify"}",
        decisionFocusId =
            if (choices.isNotEmpty() && (state == DecisionStatus.PENDING || state == DecisionStatus.EXPIRED)) "$key:0" else null,
        actions =
            if (state == DecisionStatus.SETTLED) {
                emptyList()
            } else {
                choices.mapIndexed { index, label ->
                    val action = "$key:$index"
                    ThreadActionUi(action, label, action.takeIf { state == DecisionStatus.PENDING })
                }
            },
    )
}

internal fun ToolClarification.responseParams(
    session: String,
    label: String,
): JsonObject =
    buildJsonObject {
        put("session_id", session)
        put("response", label)
        put("answer", label)
        clarifyId?.let { put("clarify_id", it) }
        requestId?.let { put("request_id", it) }
        questionId?.let { put("question_id", it) }
    }

/** Claims the choice before suspending; duplicate taps cannot send a second response. */
internal suspend fun answerToolClarification(
    request: ToolClarification,
    label: String,
    session: String,
    current: () -> ToolClarifyAnswer?,
    update: (ToolClarifyAnswer) -> Unit,
    send: suspend (JsonObject) -> JsonElement?,
) {
    if (request.status != DecisionStatus.PENDING || label !in request.choices) return
    if (current()?.status?.let { it != DecisionStatus.PENDING } == true) return
    update(ToolClarifyAnswer(DecisionStatus.SENDING, label))
    try {
        val result = send(request.responseParams(session, label)) as? JsonObject
        val status = result?.stringOrNull("status")?.lowercase()
        when (status) {
            "expired", "undelivered" -> update(ToolClarifyAnswer(DecisionStatus.EXPIRED, label))
            "error", "failed", "rejected" -> error("Answer was not accepted")
            else -> update(ToolClarifyAnswer(DecisionStatus.SETTLED, label))
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        update(ToolClarifyAnswer(DecisionStatus.PENDING, label, error.message ?: "Answer failed"))
    }
}
