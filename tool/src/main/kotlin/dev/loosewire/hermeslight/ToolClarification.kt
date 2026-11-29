package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.asStringOrNull
import dev.loosewire.hermeslight.net.booleanOrNull
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.intOrNull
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

/** One ordered entry in a tool-result question card. */
data class ToolClarification(
    val index: Int,
    val question: String,
    val choices: List<String>,
    val status: DecisionStatus,
    val answer: String?,
    val questionId: String?,
    /** Canonical owner prompt fence; both fences are required to answer from the phone. */
    val promptId: String? = null,
    /** Canonical prompt fence; null on results that only carry the tool's own answer text. */
    val executionGeneration: Int? = null,
    val multiSelect: Boolean = false,
    /** A credential request: render masked entry and never retain the submitted value. */
    val secure: Boolean = false,
)

data class ToolClarifyAnswer(
    val status: DecisionStatus,
    val label: String,
    val error: String? = null,
    val selected: List<String> = emptyList(),
)

internal fun toolClarifications(content: JsonElement?): List<ToolClarification> {
    val root =
        content as? JsonObject
            ?: content.asStringOrNull()?.let { text ->
                if (!text.trimStart().startsWith("{")) return emptyList()
                runCatching { hermesJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            } ?: return emptyList()
    val responses = root["responses"] as? JsonArray ?: return emptyList()
    val rootPromptId = root.stringOrNull("prompt_id")?.takeIf { it.isNotBlank() }
    val rootGeneration = root.intOrNull("execution_generation")
    val rootMultiSelect = root.booleanOrNull("multi_select") ?: false
    val rootQuestionId = if (responses.size == 1) root.stringOrNull("qid") ?: root.stringOrNull("question_id") else null
    return responses.mapIndexedNotNull { index, element ->
        val response = element as? JsonObject ?: return@mapIndexedNotNull null
        val question = response.stringOrNull("question") ?: "Clarification"
        val choices =
            (response["choices_offered"] as? JsonArray)
                ?.mapNotNull { it.asStringOrNull() }
                .orEmpty()
        val status = response.stringOrNull("status")?.lowercase()
        val outcome = root.stringOrNull("outcome")?.lowercase()
        val secure = secureQuestion(question, response) || secureQuestion(question, root)
        val expired =
            (status != null && status in EXPIRED_STATUSES) ||
                (outcome != null && outcome in EXPIRED_OUTCOMES)
        val responseStatus =
            when {
                status == "answered" -> DecisionStatus.SETTLED
                expired -> DecisionStatus.EXPIRED
                status != null && status in SETTLED_STATUSES -> DecisionStatus.SETTLED
                else -> DecisionStatus.PENDING
            }
        val rawAnswer = response["user_response"].responseText()
        val answer =
            if (responseStatus == DecisionStatus.SETTLED) {
                rawAnswer?.let { if (secure) SECURE_ANSWER_MASK else it }
            } else {
                null
            }
        ToolClarification(
            index = index,
            question = question,
            choices = choices,
            status = responseStatus,
            answer = answer,
            questionId =
                response.stringOrNull("qid")
                    ?: response.stringOrNull("question_id")
                    ?: rootQuestionId,
            promptId = response.stringOrNull("prompt_id")?.takeIf { it.isNotBlank() } ?: rootPromptId,
            executionGeneration = response.intOrNull("execution_generation") ?: rootGeneration,
            multiSelect = response.booleanOrNull("multi_select") ?: rootMultiSelect,
            secure = secure,
        )
    }
}

private val EXPIRED_STATUSES = setOf("expired", "timed_out", "cancelled")
private val EXPIRED_OUTCOMES = setOf("timed_out", "undelivered", "expired", "cancelled")
private val SETTLED_STATUSES = setOf("skipped", "submitted")

private fun JsonElement?.responseText(): String? =
    when (this) {
        is JsonArray ->
            mapNotNull { it.asStringOrNull()?.takeIf(String::isNotBlank) }
                .takeIf { it.isNotEmpty() }
                ?.joinToString(", ")
        else -> asStringOrNull()
    }

internal fun ToolClarification.key(rowId: Int): String = "clarify:tool:$rowId:$index"

/** Both canonical fences must be present before the phone may answer a tool question. */
internal val ToolClarification.hasCanonicalFences: Boolean
    get() = !promptId.isNullOrBlank() && executionGeneration != null

/** Authoritative terminal results win over an in-flight phone answer. */
internal fun ToolClarification.effectiveStatus(local: ToolClarifyAnswer?): DecisionStatus =
    if (status == DecisionStatus.PENDING) local?.status ?: status else status

/** Joins selected labels in the order the question offered them. */
internal fun ToolClarification.selectedAnswer(selected: List<String>): String = choices.filter { it in selected }.joinToString(", ")

internal fun ToolClarification.rows(
    rowId: Int,
    timestamp: String?,
    toolName: String?,
    local: ToolClarifyAnswer?,
): ThreadMessageUi {
    val key = key(rowId)
    val state = effectiveStatus(local)
    val actionable = state == DecisionStatus.PENDING && hasCanonicalFences
    val answer =
        when {
            secure -> SECURE_ANSWER_MASK
            status == DecisionStatus.SETTLED -> answer
            else -> local?.label
        }
    val pendingLabel =
        if (!secure && state == DecisionStatus.PENDING) {
            local?.label?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    val detail =
        when (state) {
            DecisionStatus.PENDING -> if (hasCanonicalFences) local?.error else "answer on desktop"
            DecisionStatus.SENDING -> "sending…"
            DecisionStatus.SETTLED -> "answered" + (answer?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
            DecisionStatus.EXPIRED -> "expired — answer on desktop"
        }
    val heading = questionId?.takeIf { it.isNotBlank() }?.let { "$it: $question" } ?: question
    val body = heading + (pendingLabel?.let { " — $it" } ?: "") + (detail?.let { "\n$it" } ?: "")
    val actions =
        buildList {
            if (!actionable) return@buildList
            if (secure) {
                add(ThreadActionUi("$key:enter", "enter", "$key:enter"))
                add(ThreadActionUi("$key:cancel", "cancel", "$key:cancel"))
            } else {
                if (choices.isEmpty()) {
                    add(ThreadActionUi("$key:type", "type answer", "$key:type"))
                } else {
                    val selected = local?.selected.orEmpty()
                    choices.forEachIndexed { index, label ->
                        val action = "$key:$index"
                        val prefix = if (label in selected) "selected — " else ""
                        add(ThreadActionUi(action, prefix + label, action))
                    }
                    if (multiSelect) add(ThreadActionUi("$key:done", "done", "$key:done"))
                }
            }
        }
    return ThreadMessageUi(
        id = key,
        kind = ThreadMessageKind.Clarify,
        body = body,
        timestamp = timestamp,
        toolName = toolName ?: "clarify",
        title = "CLARIFY ${index + 1}",
        origin = if (secure) "secure entry" else "tool: ${toolName ?: "clarify"}",
        decisionFocusId = actions.firstOrNull { it.action != null }?.id,
        actions = actions,
        wheelFocusable = state != DecisionStatus.EXPIRED,
    )
}

/** Canonical `clarify.respond` params: no legacy response/question ids and no invented fields. */
internal fun ToolClarification.responseParams(
    session: String,
    label: String,
): JsonObject? {
    if (status != DecisionStatus.PENDING || !hasCanonicalFences) return null
    if (session.isBlank() || label.isBlank()) return null
    val prompt = promptId ?: return null
    val generation = executionGeneration ?: return null
    return buildJsonObject {
        put("session_id", session)
        put("prompt_id", prompt)
        put("execution_generation", generation)
        put("answer", label)
    }
}

private data class CardAnswer(
    val request: ToolClarification,
    val value: String,
    val selected: List<String>,
)

/**
 * Answers one tool card with a single `clarify.respond`. Every unanswered entry must carry an
 * answer; all entries are claimed [DecisionStatus.SENDING] before the suspension, and one RPC
 * joins their answers with `"; "` in response order. A failed RPC restores every entry to
 * [DecisionStatus.PENDING] for an explicit retry. Secure entries only ever update with
 * [SECURE_ANSWER_MASK], never the submitted value.
 */
internal suspend fun answerToolCard(
    requests: List<ToolClarification>,
    answers: Map<Int, String>,
    session: String,
    current: (Int) -> ToolClarifyAnswer?,
    update: (Int, ToolClarifyAnswer) -> Unit,
    send: suspend (JsonObject) -> JsonElement?,
) {
    val pending = requests.filter { it.status == DecisionStatus.PENDING }
    if (pending.isEmpty()) return
    if (!pending.all { it.hasCanonicalFences }) return
    val fence = pending.first()
    if (pending.any { it.promptId != fence.promptId || it.executionGeneration != fence.executionGeneration }) return
    val card =
        pending.map { request ->
            val value = answers[request.index]
            if (value.isNullOrBlank()) return
            val known = current(request.index)
            if (known != null && known.status != DecisionStatus.PENDING) return
            CardAnswer(
                request = request,
                value = value,
                selected = if (request.secure) emptyList() else known?.selected.orEmpty(),
            )
        }
    val combined = card.joinToString("; ") { it.value }
    val params = card.first().request.responseParams(session, combined) ?: return
    val anySecure = card.any { it.request.secure }
    val failure = if (anySecure) "Answer failed" else null
    for (entry in card) {
        update(
            entry.request.index,
            ToolClarifyAnswer(
                status = DecisionStatus.SENDING,
                label = entry.label,
                selected = entry.selected,
            ),
        )
    }
    try {
        val result = send(params) as? JsonObject
        val status =
            result?.stringOrNull("status")?.lowercase()
                ?: result?.stringOrNull("outcome")?.lowercase()
        when (status) {
            "expired", "undelivered", "timed_out", "cancelled" ->
                card.forEach { entry ->
                    update(
                        entry.request.index,
                        ToolClarifyAnswer(DecisionStatus.EXPIRED, entry.label, selected = entry.selected),
                    )
                }
            "error", "failed", "rejected" ->
                card.forEach { entry ->
                    update(
                        entry.request.index,
                        ToolClarifyAnswer(
                            DecisionStatus.PENDING,
                            entry.label,
                            error = failure ?: "Answer was not accepted",
                            selected = entry.selected,
                        ),
                    )
                }
            else ->
                card.forEach { entry ->
                    update(
                        entry.request.index,
                        ToolClarifyAnswer(DecisionStatus.SETTLED, entry.label, selected = entry.selected),
                    )
                }
        }
    } catch (cancelled: CancellationException) {
        card.forEach { entry ->
            runCatching {
                update(
                    entry.request.index,
                    ToolClarifyAnswer(DecisionStatus.PENDING, entry.label, selected = entry.selected),
                )
            }
        }
        throw cancelled
    } catch (error: Exception) {
        val message = failure ?: error.message ?: "Answer failed"
        card.forEach { entry ->
            update(
                entry.request.index,
                ToolClarifyAnswer(
                    DecisionStatus.PENDING,
                    entry.label,
                    error = message,
                    selected = entry.selected,
                ),
            )
        }
    }
}

private val CardAnswer.label: String
    get() = if (request.secure) SECURE_ANSWER_MASK else value
