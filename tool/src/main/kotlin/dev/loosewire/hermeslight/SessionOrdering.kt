package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionSummary

private val sessionOrder =
    compareByDescending<SessionSummary> { it.pinned }
        .thenByDescending { it.updatedAtEpochMs }
        .thenByDescending { it.id }

internal fun List<SessionSummary>.orderedSessions(): List<SessionSummary> = sortedWith(sessionOrder)

/** Incoming rows replace overlaps before sorting, including their current activity and pin. */
internal fun mergeSessionPage(
    previous: List<SessionSummary>,
    incoming: List<SessionSummary>,
): List<SessionSummary> {
    if (previous.isEmpty()) return incoming.orderedSessions()
    return buildMap {
        for (row in previous) put(row.id, row)
        for (row in incoming) put(row.id, row)
    }.values.sortedWith(sessionOrder)
}
