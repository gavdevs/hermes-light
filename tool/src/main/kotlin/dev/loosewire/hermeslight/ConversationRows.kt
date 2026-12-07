package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.ClarifyQuestion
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
            longPress: Boolean = false,
            promptDeletable: Boolean = false,
        ) {
            add(
                ThreadMessageUi(
                    id = id,
                    kind = kind,
                    body = text,
                    action = action,
                    mediaLabel = mediaLabel,
                    promptLongPress = longPress,
                    promptDeletable = promptDeletable,
                ),
            )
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
                            prompt.error?.startsWith(ATTACHMENT_FAILURE_PREFIX) == true -> ATTACHMENT_FAILURE_PREFIX
                            else -> "rejected"
                        }
                    PromptStatus.UNKNOWN -> "outcome unknown — reconcile before resending"
                    PromptStatus.STARTED -> ""
                }
            val attachments =
                prompt.attachments.takeIf { it.isNotEmpty() }?.joinToString(" · ") { item ->
                    val upload = if (item.uploading) " uploading" else ""
                    "${if (item.photo) "photo" else "file"}: ${item.name}$upload"
                }
            if (prompt.status == PromptStatus.STARTED) {
                line("prompt:${prompt.id}", prompt.text, kind = ThreadMessageKind.User, mediaLabel = attachments)
            } else {
                line(
                    "prompt:${prompt.id}",
                    "$state: ${prompt.text}",
                    mediaLabel = attachments,
                    // A failed row explains or offers delete; FAILED also covers a 4090 conflict
                    // row, whose withheld reason would otherwise be unreachable copy. Live rows
                    // keep their existing tap-only behavior.
                    longPress = prompt.status == PromptStatus.FAILED || prompt.status == PromptStatus.UNKNOWN,
                    promptDeletable = prompt.deletable,
                )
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
            val first = questions.firstOrNull()
            val firstAnswer = first?.let { clarify.answerLabel(it) }
            val body =
                when (clarify.status) {
                    DecisionStatus.PENDING ->
                        buildString {
                            if (clarify.hasCanonicalFences()) {
                                append(first?.question?.takeIf { it.isNotBlank() } ?: "Clarification")
                                firstAnswer?.let { append(" — ").append(it) }
                            } else {
                                append(
                                    questions.joinToString("\n\n") { question ->
                                        question.question + (clarify.answerLabel(question)?.let { " — $it" } ?: "")
                                    },
                                )
                                append("\nanswer on desktop")
                            }
                        }
                    DecisionStatus.SENDING -> "sending…"
                    DecisionStatus.SETTLED -> {
                        val answers = clarify.settledAnswerText()
                        if (answers == null) "clarification settled" else "clarification settled — $answers"
                    }
                    DecisionStatus.EXPIRED -> "expired — answer on desktop"
                }
            val options =
                buildList {
                    if (!pending || !clarify.hasCanonicalFences()) return@buildList
                    for ((questionIndex, question) in questions.withIndex()) {
                        val prefix = "clarify:$key:${question.id}"
                        val chosen = clarify.answerLabel(question)
                        if (questionIndex > 0) {
                            val label = if (chosen == null) question.question else "${question.question} — $chosen"
                            add(ThreadActionUi(prefix, label, null))
                        }
                        if (question.id in clarify.lockedAnswers || question.id in clarify.settledAnswers) continue
                        if (question.secure) {
                            val enter = "$prefix:enter"
                            val cancel = "$prefix:cancel"
                            add(ThreadActionUi(enter, "enter", enter))
                            add(ThreadActionUi(cancel, "cancel", cancel))
                            continue
                        }
                        if (question.choices.isEmpty()) {
                            val type = "$prefix:type"
                            add(ThreadActionUi(type, "type answer", type))
                            continue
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
                                questions.all { it.id in clarify.lockedAnswers || clarify.answerLabel(it) != null }
                        val action = "clarify:$key:send"
                        add(ThreadActionUi(action, "done", if (ready) action else null))
                    }
                }
            val request = clarify.request
            val context =
                buildList {
                    if (request.secure || questions.any { it.secure }) add("secure entry")
                    request.toolName?.takeIf { it.isNotBlank() }?.let { add("tool: $it") }
                    request.host?.takeIf { it.isNotBlank() }?.let { add("site: $it") }
                }.joinToString(" · ").takeIf { it.isNotBlank() }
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

/** Canonical clarify responses require both owner fences; a missing one is read-only. */
private fun ClarifyDecision.hasCanonicalFences(): Boolean =
    !request.promptId.isNullOrBlank() && (executionGeneration ?: request.executionGeneration) != null

/** Chosen label for display, or null when this question still needs an answer. */
private fun ClarifyDecision.answerLabel(question: ClarifyQuestion): String? {
    val recorded =
        when {
            question.id in settledAnswers -> settledAnswers.getValue(question.id)
            question.id in lockedAnswers -> lockedAnswers.getValue(question.id)
            else -> answerFor(question.id) ?: return null
        }
    val value = if (question.secure && recorded.isNotEmpty()) SECURE_ANSWER_MASK else recorded
    return value.ifEmpty { "skipped" }
}

/** Settled rows prefer the parent's displayed answers, then any retained choice/locked answer. */
private fun ClarifyDecision.settledAnswerText(): String? {
    val recorded =
        buildMap {
            questions().forEach { question ->
                answerFor(question.id)?.let { put(question.id, it) }
                lockedAnswers[question.id]?.let { put(question.id, it) }
            }
            putAll(settledAnswers)
        }
    val parts =
        questions().mapNotNull { question ->
            val answer = recorded[question.id] ?: return@mapNotNull null
            if (question.secure && answer.isNotEmpty()) SECURE_ANSWER_MASK else answer.ifEmpty { "skipped" }
        }
    return parts.takeIf { it.isNotEmpty() }?.joinToString("; ")
}
