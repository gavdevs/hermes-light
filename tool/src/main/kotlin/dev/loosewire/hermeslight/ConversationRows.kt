package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.ui.ThreadActionUi
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi

internal fun ApprovalDecision.rowKey(): String = request.requestId ?: request.promptId ?: "pending"

internal fun ClarifyDecision.rowKey(): String = request.clarifyId ?: request.promptId ?: "pending"

/**
 * First actionable approval/clarify row, or the first disabled option of an undelivered result.
 * Attention never grants permission to answer: disabled options remain inert.
 */
internal fun List<ThreadMessageUi>.blockingDecisionFocusId(): String? {
    for (message in this) {
        if (message.action.isDecisionAction()) return message.id
        message.actions.firstOrNull { it.action.isDecisionAction() }?.let { return it.id }
        message.decisionFocusId?.let { return it }
    }
    return null
}

private fun String?.isDecisionAction(): Boolean = this != null && (startsWith("approval:") || startsWith("clarify:"))

private fun approvalChoiceLabel(choice: String): String =
    when (choice) {
        "once" -> "Yes"
        "deny" -> "No"
        else -> "Always"
    }

/** The question as the card states it; never invents detail the gateway did not send. */
private fun GatewayEvent.ApprovalRequested.displayQuestion(): String =
    listOf(label, description, command, path, host)
        .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
        ?: "Approval"

/** The requesting tool, site or path, with the server's risk line; skips the question's echo. */
private fun GatewayEvent.ApprovalRequested.displayContext(question: String): String? {
    fun part(
        label: String,
        value: String?,
    ): String? = value?.trim()?.takeIf { it.isNotEmpty() && it != question }?.let { "$label: $it" }

    return listOfNotNull(
        part("tool", toolName),
        part("site", host),
        part("path", path),
        part("command", command?.takeIf { it != toolName }),
        part("risk", risk),
    ).distinct()
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" · ")
}

/** Temporary rows never claim prompt delivery or request settlement from a button press. */
internal fun Conversation.liveRows(): List<ThreadMessageUi> =
    buildList {
        fun line(
            id: String,
            text: String,
            action: String? = null,
            kind: ThreadMessageKind = ThreadMessageKind.System,
            mediaLabel: String? = null,
        ) {
            add(ThreadMessageUi(id = id, kind = kind, body = text, action = action, mediaLabel = mediaLabel))
        }

        fun promptRow(prompt: PendingPrompt) {
            val conflict = prompt.rejectionCode == SESSION_CONFLICT_CODE
            val state =
                when (prompt.status) {
                    PromptStatus.PREPARING -> "preparing"
                    PromptStatus.PENDING -> "pending"
                    PromptStatus.ACCEPTED -> "accepted — awaiting transcript"
                    PromptStatus.QUEUED -> "queued"
                    PromptStatus.CANCELLING -> "cancelling…"
                    PromptStatus.FAILED ->
                        when {
                            conflict -> SESSION_CONFLICT_ERROR
                            prompt.error == QUEUED_START_FAILURE -> QUEUED_START_FAILURE
                            else -> "rejected"
                        }
                    PromptStatus.UNKNOWN -> "outcome unknown — reconcile before resending"
                    PromptStatus.STARTED -> ""
                }
            val attachments =
                prompt.attachments.takeIf { it.isNotEmpty() }?.joinToString(" · ") { item ->
                    "${if (item.photo) "photo" else "file"}: ${item.name}"
                }
            if (prompt.status == PromptStatus.STARTED) {
                line("prompt:${prompt.id}", prompt.text, kind = ThreadMessageKind.User, mediaLabel = attachments)
            } else {
                line("prompt:${prompt.id}", "$state: ${prompt.text}", mediaLabel = attachments)
            }
            prompt.error?.takeUnless { it == state }?.let { line("prompt:${prompt.id}:error", it, kind = ThreadMessageKind.Error) }
            if (prompt.status == PromptStatus.FAILED) {
                when {
                    prompt.recovering -> line("prompt:${prompt.id}:recovering", "creating session…")
                    conflict -> line("prompt:${prompt.id}:new-chat", "start a new chat here", "new-chat:${prompt.id}")
                    else -> line("prompt:${prompt.id}:retry", "Retry", "retry:${prompt.id}")
                }
            }
            if (prompt.status == PromptStatus.QUEUED) {
                if (prompt.admissionId != null) {
                    line("prompt:${prompt.id}:cancel", "Cancel queued prompt", "cancel:${prompt.id}")
                } else {
                    line("prompt:${prompt.id}:receipt", "Queued — cancellation receipt unavailable")
                }
            }
        }

        for (prompt in prompts) if (!prompt.queued || prompt.status == PromptStatus.STARTED) promptRow(prompt)
        stream?.let { reply ->
            liveReasoningBody(reply.reasoning, reply.streaming && running)?.let { reasoning ->
                add(ThreadMessageUi("live:reasoning", ThreadMessageKind.Reasoning, reasoning))
            }
            reply.tool?.let {
                add(ThreadMessageUi("live:tool", ThreadMessageKind.Tool, body = it, title = it, toolName = reply.toolName))
            }
            if (reply.text.isNotBlank() || reply.streaming) {
                add(
                    ThreadMessageUi(
                        id = "live:assistant",
                        kind = ThreadMessageKind.Assistant,
                        body = reply.text + if (reply.streaming) " ▏" else "",
                    ),
                )
            }
        }
        for (prompt in prompts) if (prompt.queued && prompt.status != PromptStatus.STARTED) promptRow(prompt)
        if (running) line("control:stop", if (stopping) "stopping…" else "Stop", if (stopping) null else "stop")
        stopError?.let {
            line(
                "control:error",
                it,
                kind = if (it == STOP_ALREADY_FINISHED) ThreadMessageKind.System else ThreadMessageKind.Error,
            )
        }
        error?.let { line("live:error", it, kind = ThreadMessageKind.Error) }

        for (approval in approvals) {
            val key = approval.rowKey()
            val request = approval.request
            val question = request.displayQuestion()
            val choices = if (approval.status == DecisionStatus.PENDING) approval.allowedChoices() else emptyList()
            val body =
                when (approval.status) {
                    DecisionStatus.PENDING ->
                        if (choices.isEmpty()) "$question\nDetails unavailable — answer on desktop" else question
                    DecisionStatus.SENDING ->
                        if (approval.acknowledged) "acknowledged — awaiting gateway" else "sending…"
                    DecisionStatus.SETTLED ->
                        "approval settled" + (approval.choice?.let { " — ${approvalChoiceLabel(it)}" } ?: "")
                    DecisionStatus.EXPIRED -> "expired — answer on desktop"
                }
            add(
                ThreadMessageUi(
                    id = "approval:$key",
                    kind = ThreadMessageKind.Approval,
                    body = body + (approval.error?.let { "\n$it" } ?: ""),
                    origin = request.displayContext(question),
                    actions =
                        choices.map { choice ->
                            val action = "approval:$key:$choice"
                            ThreadActionUi(action, approvalChoiceLabel(choice), action)
                        },
                ),
            )
        }
        for (clarify in clarifications) {
            val key = clarify.rowKey()
            val questions = clarify.questions()
            val pending = clarify.status == DecisionStatus.PENDING
            val body =
                when (clarify.status) {
                    DecisionStatus.PENDING -> questions.firstOrNull()?.question?.takeIf { it.isNotBlank() } ?: "Clarification"
                    DecisionStatus.SENDING -> "sending…"
                    DecisionStatus.SETTLED -> {
                        val answers = clarify.answerMap().values.joinToString("; ")
                        if (answers.isEmpty()) "clarification settled" else "clarification settled — $answers"
                    }
                    DecisionStatus.EXPIRED -> "expired — answer on desktop"
                }
            val options =
                buildList {
                    if (!pending) return@buildList
                    for ((questionIndex, question) in questions.withIndex()) {
                        val prefix = "clarify:$key:${question.id}"
                        if (questionIndex > 0) add(ThreadActionUi(prefix, question.question, null))
                        if (question.id in clarify.lockedAnswers) {
                            val answer = clarify.lockedAnswers.getValue(question.id)
                            add(ThreadActionUi("$prefix:locked", if (answer.isEmpty()) "skipped" else "answered — $answer", null))
                            continue
                        }
                        if (question.choices.isEmpty()) {
                            add(ThreadActionUi("$prefix:desktop", "No options supplied — answer on desktop", null))
                        }
                        for ((index, choice) in question.choices.withIndex()) {
                            val action = "$prefix:$index"
                            val selected = choice in clarify.selectedChoices[question.id].orEmpty()
                            add(ThreadActionUi(action, (if (selected) "selected — " else "") + choice, action))
                        }
                    }
                    if (questions.size > 1 || questions.any { it.multiSelect }) {
                        val ready =
                            questions.any { it.id !in clarify.lockedAnswers } &&
                                questions.all { it.id in clarify.lockedAnswers || !clarify.answerFor(it.id).isNullOrBlank() }
                        val action = "clarify:$key:send"
                        add(ThreadActionUi(action, "Send answers", if (ready) action else null))
                    }
                }
            val request = clarify.request
            val context =
                listOfNotNull(
                    request.toolName?.takeIf { it.isNotBlank() }?.let { "tool: $it" },
                    request.host?.takeIf { it.isNotBlank() }?.let { "site: $it" },
                ).joinToString(" · ").takeIf { it.isNotBlank() }
            add(
                ThreadMessageUi(
                    id = "clarify:$key",
                    kind = ThreadMessageKind.Clarify,
                    body = body + (clarify.error?.let { "\n$it" } ?: ""),
                    origin = context,
                    actions = options,
                ),
            )
        }
    }
