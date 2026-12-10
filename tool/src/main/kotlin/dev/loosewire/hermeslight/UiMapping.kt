package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionSummary
import dev.loosewire.hermeslight.ui.ChatBotUi
import dev.loosewire.hermeslight.ui.SessionRowUi
import dev.loosewire.hermeslight.ui.StatusLineModel
import dev.loosewire.hermeslight.ui.StatusStripUi
import dev.loosewire.hermeslight.ui.StatusTone
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.ThreadNoticeKind
import dev.loosewire.hermeslight.ui.ThreadNoticeUi
import dev.loosewire.hermeslight.ui.ThreadUi
import dev.loosewire.hermeslight.ui.VoicePhase
import dev.loosewire.hermeslight.ui.detectFileResult
import dev.loosewire.hermeslight.voice.Listener
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun AppState.statusUi(): StatusLineModel =
    StatusLineModel(
        status,
        when {
            status.startsWith("error:") -> StatusTone.Error
            status == "connected" -> StatusTone.Ok
            status.startsWith("connecting") -> StatusTone.Busy
            status.startsWith("reconnecting") -> StatusTone.Warn
            status == "sign-in rejected — retrying" -> StatusTone.Warn
            else -> StatusTone.Idle
        },
    )

/** Pending approvals win over running turns, even when their session is not currently selected. */
internal fun AppState.statusStripUi(): StatusStripUi? {
    var approvals = 0
    var clarifications = 0
    var approvalSession: String? = null
    var clarificationSession: String? = null
    for ((session, notices) in desktopNotices) {
        for (notice in notices) {
            if (notice.clarification) {
                if (clarifications == 0) clarificationSession = session
                clarifications++
            } else {
                if (approvals == 0) approvalSession = session
                approvals++
            }
        }
    }
    val localAnswers = conversations[selectedSession]?.toolClarifyAnswers.orEmpty()
    var decisions = 0
    for (message in messages) {
        for (request in message.toolClarifications) {
            val state = request.effectiveStatus(localAnswers[request.key(message.rowId)])
            if (state == DecisionStatus.PENDING && request.promptId != null && request.executionGeneration != null) decisions++
        }
    }
    if (approvals == 0 && clarifications == 0 && decisions == 0 && liveSessions.isEmpty()) return null
    val summary =
        buildString {
            if (approvals > 0) {
                append(approvals).append(if (approvals == 1) " approval" else " approvals")
            }
            if (clarifications > 0) {
                if (isNotEmpty()) append(" · ")
                append(clarifications).append(if (clarifications == 1) " clarification" else " clarifications")
            }
            if (decisions > 0) {
                if (isNotEmpty()) append(" · ")
                append(decisions).append(if (decisions == 1) " decision" else " decisions")
            }
            if (liveSessions.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(liveSessions.size).append(" running")
            }
        }
    val session =
        when {
            approvals > 0 -> approvalSession
            clarifications > 0 -> clarificationSession
            decisions > 0 -> selectedSession
            else -> liveSessions.first()
        }
    return StatusStripUi(summary, session?.takeUnless { it == GLOBAL_NOTICE })
}

internal fun AppState.sessionRows(
    now: Long,
    rows: List<SessionSummary> = sessions,
): List<SessionRowUi> =
    rows.map { session ->
        SessionRowUi(
            id = session.id,
            title = session.title.ifBlank { session.id },
            source = session.source ?: "unknown",
            age = ageLabel(session.updatedAtEpochMs, now),
            live = session.id in liveSessions,
            profileId = session.profile,
            detail = sessionErrors[session.id] ?: session.preview,
        )
    }

/** Bot headers and their nested chat rows, already ordered by the phone's persisted bot order. */
internal fun AppState.chatBotsUi(now: Long): List<ChatBotUi> =
    chatBotGroups().map { group ->
        ChatBotUi(
            profile = group.profile,
            name = group.name,
            chatCount = group.chats.size,
            collapsed = group.collapsed,
            hasMore = group.hasMore,
            chats = sessionRows(now, group.chats),
        )
    }

internal fun ageLabel(
    timestamp: Long?,
    now: Long,
): String {
    if (timestamp == null) return "age unknown"
    val minutes = ((now - timestamp).coerceAtLeast(0) / 60_000)
    return when {
        minutes == 0L -> "now"
        minutes < 60 -> "${minutes}m"
        minutes < 1440 -> "${minutes / 60}h"
        else -> "${minutes / 1440}d"
    }
}

private val timeFormat = DateTimeFormatter.ofPattern("MMM d HH:mm")

/** Explicit retry for a transcript that failed to load; routed through the reader action callback. */
internal const val RETRY_TRANSCRIPT_ACTION: String = "retry-transcript"

private const val LOAD_ERROR_ROW_ID = "load:error"
private const val LOAD_RETRY_ROW_ID = "load:retry"

/**
 * A failed load is not an empty session. A failure renders the error, retry and new-chat rows
 * before the live rows, keeping any loaded history above them so a tail-refresh failure still
 * shows its retry without dropping the transcript. A load in flight offers no retry: the reader
 * shows the pending state instead.
 */
private fun AppState.loadFailureRows(selected: String?): List<ThreadMessageUi> {
    val error = selected?.let { sessionErrors[it] } ?: return emptyList()
    if (threadLoading) return emptyList()
    return listOf(
        ThreadMessageUi(
            id = LOAD_ERROR_ROW_ID,
            kind = ThreadMessageKind.Error,
            body = error,
        ),
        ThreadMessageUi(
            id = LOAD_RETRY_ROW_ID,
            kind = ThreadMessageKind.System,
            body = "Retry transcript",
            action = RETRY_TRANSCRIPT_ACTION,
        ),
        ThreadMessageUi(
            id = "load:new-chat",
            kind = ThreadMessageKind.System,
            body = "New chat",
            action = "new-chat",
        ),
    )
}

internal fun AppState.threadUi(): ThreadUi {
    val currentConversation = conversations[selectedSession] ?: Conversation()
    val conversation =
        if (!currentConversation.running && selectedSession in liveSessions) {
            currentConversation.copy(running = true)
        } else {
            currentConversation
        }
    val toolNames = buildMap { messages.forEach { putAll(it.toolCalls) } }
    val rows =
        messages.flatMap { message ->
            val id = message.rowId.toString()
            val timestamp =
                message.timestampEpochMs?.let {
                    timeFormat.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
                }
            if (message.toolClarifications.isNotEmpty()) {
                val card = message.toolClarifications
                val rendered =
                    card.map { request ->
                        request.rows(
                            message.rowId,
                            timestamp,
                            message.toolName ?: toolNames[message.toolCallId],
                            conversation.toolClarifyAnswers[request.key(message.rowId)],
                        )
                    }
                val pending =
                    card.filter {
                        it.effectiveStatus(conversation.toolClarifyAnswers[it.key(message.rowId)]) ==
                            DecisionStatus.PENDING
                    }
                return@flatMap if (pending.size > 1 && pending.all { it.promptId != null && it.executionGeneration != null }) {
                    val index = card.indexOfLast { it in pending }
                    val last = rendered[index]
                    val action = "${card[index].key(message.rowId)}:send"
                    val ready = pending.all { !it.secure && !conversation.toolClarifyAnswers[it.key(message.rowId)]?.label.isNullOrBlank() }
                    rendered.mapIndexed { rowIndex, row ->
                        if (rowIndex != index) {
                            row
                        } else {
                            last.copy(
                                actions =
                                    last.actions +
                                        dev.loosewire.hermeslight.ui
                                            .ThreadActionUi(action, "done", action.takeIf { ready }),
                            )
                        }
                    }
                } else {
                    rendered
                }
            }
            if (message.displayKind == null && message.type == "reasoning") {
                // A stored reasoning row that holds only the gateway's status line is not reasoning.
                val trace =
                    reasoningWithoutStatus(message.text).takeIf { it.isNotEmpty() }
                        ?: reasoningWithoutStatus(message.reasoning)
                return@flatMap if (trace.isEmpty()) {
                    emptyList()
                } else {
                    listOf(
                        ThreadMessageUi(
                            id = id,
                            kind = ThreadMessageKind.Reasoning,
                            body = trace,
                            timestamp = timestamp,
                            expandableText = trace,
                        ),
                    )
                }
            }
            val kind =
                when {
                    message.file != null -> ThreadMessageKind.Tool
                    message.displayKind != null -> ThreadMessageKind.System
                    message.role == "tool" || message.type == "tool" -> ThreadMessageKind.Tool
                    message.role == "user" -> ThreadMessageKind.User
                    message.role == "assistant" -> ThreadMessageKind.Assistant
                    else -> ThreadMessageKind.System
                }
            val body =
                ThreadMessageUi(
                    id = id,
                    kind = kind,
                    body = message.text,
                    timestamp = timestamp,
                    toolName = message.toolName ?: toolNames[message.toolCallId] ?: message.toolCallId,
                    toolOutcome = message.toolOutcome,
                    expandableText = message.text,
                    file = message.file ?: if (kind == ThreadMessageKind.Tool) detectFileResult(message.text) else null,
                )
            val reasoning = message.reasoning?.let(::reasoningWithoutStatus)?.takeIf { it.isNotEmpty() }
            if (reasoning == null) {
                listOf(body)
            } else {
                listOf(
                    ThreadMessageUi(
                        id = "$id:reasoning",
                        kind = ThreadMessageKind.Reasoning,
                        body = reasoning,
                        timestamp = timestamp,
                        expandableText = reasoning,
                    ),
                    body,
                )
            }
        }
    val notices =
        (
            desktopNotices[GLOBAL_NOTICE].orEmpty() +
                desktopNotices[selectedSession].orEmpty().filter { notice ->
                    if (notice.clarification) conversation.clarifications.isEmpty() else conversation.approvals.isEmpty()
                }
        ).map { notice ->
            ThreadNoticeUi(
                notice.id,
                if (notice.clarification) ThreadNoticeKind.Clarify else ThreadNoticeKind.Approval,
                notice.title,
                notice.origin,
                notice.detail,
            )
        }
    val selectedSummary =
        sessionsSearch?.sessions?.firstOrNull { it.id == selectedSession }
            ?: sessions.firstOrNull { it.id == selectedSession }
            ?: menuSessions.firstOrNull { it.id == selectedSession }
    val selected = selectedSession
    val loadError = selected?.let { sessionErrors[it] }
    val threadMessages =
        if (selected == null) {
            rows
        } else {
            // A failure follows loaded history and precedes the live rows.
            rows + loadFailureRows(selected) + conversation.liveRows()
        }
    return ThreadUi(
        sessionId = selected,
        title = selectedSummary?.title ?: "Thread",
        botName = threadBotName(selectedSummary?.profile, selectedBot, bots),
        messages = threadMessages,
        notices = notices,
        hasOlder = threadHasOlder,
        hasNewer = threadHasNewer,
        loading = threadLoading && messages.isEmpty(),
        loadingOlder = threadLoading && messages.isNotEmpty(),
        error = loadError,
        emptyText =
            when {
                selected == null -> "Use Sessions to choose a session."
                // A failed or pending load never claims the session has no messages.
                loadError != null || threadLoading -> ""
                else -> "No messages yet."
            },
        status = statusUi(),
        composer = conversation.composer,
        attachments = conversation.attachments,
        attachmentFeedback = attachmentFeedback,
        queued = conversation.prompts.any { it.status == PromptStatus.QUEUED || it.status == PromptStatus.PREPARING },
        focusComposer = selectedSession != null && selectedSession == createdSession,
        running = conversation.running,
        voiceFeedback = voiceFeedback,
        modelSelector = modelSelector,
        promptActions = promptActions,
        voicePhase =
            when (voiceState) {
                Listener.State.Listening -> VoicePhase.Listening
                Listener.State.Transcribing -> VoicePhase.Transcribing
                Listener.State.Idle, Listener.State.NoSpeech, Listener.State.TextKept, Listener.State.Error -> VoicePhase.Idle
            },
    )
}
