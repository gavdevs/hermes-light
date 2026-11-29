package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.MessageWindow
import dev.loosewire.hermeslight.data.TranscriptMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** REST windows are authoritative inside their bounds; loaded history outside them stays intact. */
internal class ThreadTranscript(
    private val state: () -> AppState,
    private val update: ((AppState) -> AppState) -> Unit,
    private val latest: suspend (String) -> MessageWindow,
    private val around: suspend (String, Int) -> MessageWindow,
    private val current: () -> Boolean = { true },
    private val resolve: suspend (String) -> String = { it },
    private val onAdopt: (String, String) -> Unit = { _, _ -> },
    private val canonical: (String) -> String = { it },
    private val resolvedWindow: (String) -> MessageWindow? = { null },
) {
    suspend fun open(
        session: String,
        row: Int?,
    ): String {
        var target = session
        try {
            val revision = state().conversations[session]?.streamRevision ?: 0L
            var window = if (row == null) snapshot(session) else checkedWindow { around(session, row) }
            target = canonical(session)
            if (!current() || state().selectedSession != target) return target
            if (window.messages.all { it.displayKind == "missing" }) {
                val tip = resolve(target)
                target = canonical(session)
                if (!current() || state().selectedSession != target) return target
                window = resolvedWindow(tip) ?: checkedWindow { latest(tip) }
                target = canonical(session)
                if (!current() || state().selectedSession != target) return target
                if (tip != target) {
                    update { it.adoptThreadSession(target, tip) }
                    onAdopt(target, tip)
                    target = tip
                }
            }
            update { existing ->
                if (existing.selectedSession != target) {
                    existing
                } else {
                    val next = existing.withSessionError(target, null).reconcileTranscript(window)
                    val conversation = next.conversations[target]
                    if (conversation == null || window.hasNewer) {
                        next
                    } else {
                        next.copy(conversations = next.conversations + (target to conversation.reconcile(window.messages, revision)))
                    }
                }
            }
            return target
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            target = canonical(session)
            if (current()) {
                update {
                    if (it.selectedSession == target) {
                        it.withSessionError(target, error.message ?: "Unable to load transcript")
                    } else {
                        it
                    }
                }
            }
            throw error
        }
    }

    suspend fun snapshot(session: String): MessageWindow {
        var window = checkedWindow { latest(session) }
        if (window.messages.isEmpty() || window.messages.any { it.rowId <= 0 }) return window
        var first = window.messages.minOf { it.rowId }
        val boundary =
            state()
                .takeIf { it.selectedSession == session }
                ?.messages
                ?.asSequence()
                ?.map { it.rowId }
                ?.filter { it in 1 until first }
                ?.maxOrNull() ?: return window
        // A disjoint latest snapshot must not strand the interval between it and loaded history.
        while (window.hasOlder && first.toLong() - boundary > 1) {
            if (!current() || state().selectedSession != canonical(session)) return window
            val previous = checkedWindow { around(session, first) }
            val rows = previous.messages.distinctBy { it.rowId }.sortedBy { it.rowId }
            check(rows.isNotEmpty() && rows.first().rowId in 1 until first && rows.last().rowId >= first) {
                "Dashboard did not advance across transcript gap — reopen the thread to retry"
            }
            val last = rows.last().rowId
            window =
                window.copy(
                    messages = rows + window.messages.filter { it.rowId > last },
                    hasOlder = previous.hasOlder,
                )
            first = rows.first().rowId
        }
        return window
    }

    suspend fun page(older: Boolean) {
        val initial = state()
        val session = initial.selectedSession ?: return
        if (initial.threadLoading || !(if (older) initial.threadHasOlder else initial.threadHasNewer)) return
        val anchor = (if (older) initial.messages.firstOrNull() else initial.messages.lastOrNull())?.rowId ?: return
        update { it.withSessionError(session, null).copy(threadLoading = true) }
        try {
            val window = checkedWindow { around(session, anchor) }
            val target = canonical(session)
            val resolved = if (target == session) window else checkedWindow { latest(target) }
            if (current()) {
                update { if (it.selectedSession == target) it.withSessionError(target, null).reconcileTranscript(resolved) else it }
            }
        } finally {
            if (current() && currentCoroutineContext().isActive) {
                update { if (it.selectedSession == canonical(session)) it.copy(threadLoading = false) else it }
            }
        }
    }
}

/** A descendant owns a different row-id space; only local conversation state crosses identities. */
internal fun AppState.adoptThreadSession(
    source: String,
    tip: String,
): AppState {
    if (selectedSession != source) return this
    val conversation = conversations[source] ?: conversations[tip]
    val notices = desktopNotices[source].orEmpty() + desktopNotices[tip].orEmpty()
    return copy(
        selectedSession = tip,
        createdSession = if (createdSession == source) tip else createdSession,
        messages = emptyList(),
        positionRow = null,
        positionOffset = 0,
        threadHasOlder = false,
        threadHasNewer = false,
        conversations = (conversations - source).let { if (conversation == null) it else it + (tip to conversation) },
        desktopNotices =
            (desktopNotices - source).let {
                if (notices.isEmpty()) it else it + (tip to notices.distinctBy { notice -> notice.id })
            },
        liveSessions = (liveSessions - source).let { if (source in liveSessions) it + tip else it },
        sessionErrors = sessionErrors - source - tip,
    )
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
