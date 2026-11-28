package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.MessageWindow
import dev.loosewire.hermeslight.data.TranscriptMessage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** REST windows are authoritative inside their bounds; loaded history outside them stays intact. */
internal class ThreadTranscript(
    private val state: () -> AppState,
    private val update: ((AppState) -> AppState) -> Unit,
    private val latest: suspend (String) -> MessageWindow,
    private val around: suspend (String, Int) -> MessageWindow,
    private val current: () -> Boolean = { true },
) {
    suspend fun open(
        session: String,
        row: Int?,
    ) {
        val revision = state().conversations[session]?.streamRevision ?: 0L
        val window = if (row == null) snapshot(session) else checkedWindow { around(session, row) }
        if (!current()) return
        update { existing ->
            if (existing.selectedSession != session) {
                existing
            } else {
                val next = existing.reconcileTranscript(window)
                val conversation = next.conversations[session]
                if (conversation == null || window.hasNewer) {
                    next
                } else {
                    next.copy(conversations = next.conversations + (session to conversation.reconcile(window.messages, revision)))
                }
            }
        }
    }

    suspend fun snapshot(session: String): MessageWindow = checkedWindow { latest(session) }

    suspend fun page(older: Boolean) {
        val initial = state()
        val session = initial.selectedSession ?: return
        if (initial.threadLoading || !(if (older) initial.threadHasOlder else initial.threadHasNewer)) return
        val anchor = (if (older) initial.messages.firstOrNull() else initial.messages.lastOrNull())?.rowId ?: return
        update { it.copy(threadLoading = true, operationError = null) }
        try {
            val window = checkedWindow { around(session, anchor) }
            if (current()) {
                update { if (it.selectedSession == session) it.reconcileTranscript(window) else it }
            }
        } finally {
            if (current() && currentCoroutineContext().isActive) {
                update { if (it.selectedSession == session) it.copy(threadLoading = false) else it }
            }
        }
    }
}

/** Retry precisely the same requested window once, never recurse on a persistent server gap. */
private suspend fun checkedWindow(fetch: suspend () -> MessageWindow): MessageWindow {
    val first = fetch()
    return if (first.messages.hasRowGap()) fetch() else first
}

private fun List<TranscriptMessage>.hasRowGap(): Boolean {
    val ids =
        asSequence()
            .map { it.rowId }
            .filter { it > 0 }
            .distinct()
            .sorted()
            .iterator()
    if (!ids.hasNext()) return false
    var previous = ids.next()
    while (ids.hasNext()) {
        val next = ids.next()
        if (next.toLong() - previous > 1) return true
        previous = next
    }
    return false
}

internal fun AppState.reconcileTranscript(window: MessageWindow): AppState {
    val unique = window.messages.distinctBy { it.rowId }
    val durable = unique.all { it.rowId > 0 }
    val rows = if (durable) unique.sortedBy { it.rowId } else unique
    if (rows.isEmpty()) {
        return if (!window.hasOlder && !window.hasNewer) {
            copy(messages = emptyList(), threadHasOlder = false, threadHasNewer = false)
        } else {
            copy(threadHasOlder = window.hasOlder, threadHasNewer = window.hasNewer)
        }
    }
    val first = rows.first().rowId
    val last = rows.last().rowId
    // Synthetic ids are display-only and cannot locate an authoritative interval.
    val prefix = if (durable && window.hasOlder) messages.filter { it.rowId in 1 until first } else emptyList()
    val suffix = if (durable && window.hasNewer) messages.filter { it.rowId > last } else emptyList()
    return copy(
        messages = if (durable) (prefix + rows + suffix).distinctBy { it.rowId }.sortedBy { it.rowId } else rows,
        threadHasOlder = if (prefix.isEmpty()) window.hasOlder else threadHasOlder,
        threadHasNewer = if (suffix.isEmpty()) window.hasNewer else threadHasNewer,
    )
}
