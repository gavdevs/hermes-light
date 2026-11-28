/*
 * Copyright 2026 LooseWireDev
 *
 * Stop orchestration: one interrupt per tap, a bounded wait for the gateway to settle the turn,
 * and an authoritative state re-read when no settle event arrives. The stop is never left showing
 * "stopping" forever, and no stop result ever fabricates a finished transcript.
 */
package dev.loosewire.hermeslight

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How long the gateway may take to settle a stopped turn before state is re-read. */
internal const val STOP_SETTLE_MILLIS: Long = 5_000L

/**
 * Drives one stop request for [conversation].
 *
 * A tap is accepted without consulting the possibly stale running flag: the stop action is only
 * offered for a turn the UI considers live, and a stale-false flag must not turn the tap into a
 * no-op. [update] is synchronous and re-reads state, so gateway events, transcript reconcile, new
 * turns and connection changes win every race. [waitForSettle] is injectable so timeout behaviour
 * is deterministic in tests without sleeping.
 */
internal class StopDelivery(
    private val conversation: () -> Conversation,
    private val update: ((Conversation) -> Conversation) -> Unit,
    private val resume: suspend (String) -> String,
    private val interrupt: suspend (String) -> JsonElement?,
    private val pollRunning: suspend () -> Boolean,
    private val clearRunning: () -> Unit = {},
    private val waitForSettle: suspend () -> Unit = { delay(STOP_SETTLE_MILLIS) },
) {
    suspend fun stop(session: String) {
        var startedRevision: Long? = null
        update { current ->
            if (current.stopping) {
                current
            } else {
                val next = current.copy(running = true).beginStop()
                startedRevision = next.stopRevision
                next
            }
        }
        val revision = startedRevision ?: return

        try {
            val runtimeId =
                try {
                    resume(session)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // A failed resume must not make stop unreachable; try the stored id directly.
                    session
                }
            if (!isThisStop(revision)) return
            val result = interrupt(runtimeId)
            when (result.stopStatus()) {
                "not_running" -> {
                    finishNotRunning(revision)
                    return
                }
                "error", "failed", "rejected" -> {
                    fail(revision, result.stopMessage() ?: "Stop failed")
                    return
                }
            }

            waitForSettle()
            // A done/error/new-turn event (or a connection reset) already cleared this stop.
            if (!isThisStop(revision)) return
            val running =
                try {
                    pollRunning()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    null
                }
            when (running) {
                false -> settle(revision)
                true -> unsettle(revision, STOP_SENT_STILL_RUNNING)
                null -> unsettle(revision, STOP_STATE_UNKNOWN)
            }
        } catch (error: CancellationException) {
            // Teardown must not strand the UI on "stopping".
            clearStopping(revision)
            throw error
        } catch (error: Exception) {
            fail(revision, error.message ?: "Stop failed")
        }
    }

    private fun isThisStop(revision: Long): Boolean = conversation().let { it.stopping && it.stopRevision == revision }

    private fun finishNotRunning(revision: Long) {
        var applied = false
        update { current ->
            if (current.stopping && current.stopRevision == revision) {
                applied = true
                current.stopNotRunning()
            } else {
                current
            }
        }
        if (applied) clearRunning()
    }

    private fun settle(revision: Long) {
        var applied = false
        update { current ->
            if (current.stopping && current.stopRevision == revision) {
                applied = true
                current.stopSettled()
            } else {
                current
            }
        }
        if (applied) clearRunning()
    }

    private fun unsettle(
        revision: Long,
        error: String,
    ) {
        update { current ->
            if (current.stopping && current.stopRevision == revision) current.stopUnsettled(error) else current
        }
    }

    private fun fail(
        revision: Long,
        error: String,
    ) {
        update { current ->
            if (current.stopping && current.stopRevision == revision) current.stopResult(error) else current
        }
    }

    private fun clearStopping(revision: Long) {
        update { current ->
            if (current.stopping && current.stopRevision == revision) current.stopResult(null) else current
        }
    }
}

/** `session.interrupt` acknowledges with a status; `not_running` is the only terminal proof. */
private fun JsonElement?.stopStatus(): String? =
    ((this as? JsonObject)?.get("status") as? JsonPrimitive)
        ?.content
        ?.trim()
        ?.lowercase()
        ?.replace('-', '_')
        ?.replace(' ', '_')

private fun JsonElement?.stopMessage(): String? =
    (this as? JsonObject)
        ?.let { it["message"] ?: it["error"] }
        ?.let { it as? JsonPrimitive }
        ?.content
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
