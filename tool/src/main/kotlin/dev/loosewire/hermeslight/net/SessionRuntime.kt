/*
 * Copyright 2026 LooseWireDev
 *
 * Stored/runtime session identity, latest-descendant and resume contracts follow Hermes Mobile
 * (https://github.com/Hy4ri/hermes-mobile), licensed under the Apache
 * License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Foreground-scope owned; replace on profile/connection changes, never persist runtime ids. */
internal class SessionRuntime(
    private val resolve: suspend (String) -> String,
    private val resumeSession: suspend (String) -> String,
    private val request: suspend (JsonObject) -> JsonElement?,
) {
    private val currentIds = mutableMapOf<String, String>()
    private val storedIds = mutableMapOf<String, String>()
    private val resumeMutex = Mutex()

    fun runtimeId(storedId: String): String = currentIds[canonicalStored(storedId)] ?: canonicalStored(storedId)

    // Retain old aliases until reconnect: an earlier turn may still emit its final events.
    fun storedId(runtimeId: String): String = storedIds[runtimeId] ?: runtimeId

    private fun canonicalStored(id: String): String = storedIds[id] ?: id

    /** Register a verified fresh stored identity as live; never seed a provisional create id. */
    fun registerCreated(id: String) {
        require(id.isNotBlank()) { "created session id must not be blank" }
        currentIds[id] = id
        storedIds[id] = id
    }

    /** A definite missing-session rejection invalidates the live mapping, not its event aliases. */
    fun forgetRuntime(id: String) {
        currentIds.remove(canonicalStored(id))
    }

    /**
     * Makes a resolved descendant [tip] the stored identity of an open thread. The old source, the
     * tip and every runtime alias learned for the source now map to the tip, while any cached
     * runtime id follows it so submits and interrupts keep targeting the live session. The caller
     * switches its selected thread in the same synchronous step; a later [refresh] may resolve a
     * newer tip and record it as an alias, but never restores the old source as the identity.
     */
    fun adopt(
        storedId: String,
        tip: String,
    ) {
        require(storedId.isNotBlank()) { "stored session id must not be blank" }
        require(tip.isNotBlank()) { "session tip must not be blank" }
        val canonical = canonicalStored(storedId)
        if (canonical == tip) {
            storedIds[tip] = tip
            return
        }
        val cached = currentIds.remove(canonical)
        for (entry in storedIds) {
            if (entry.value == canonical) entry.setValue(tip)
        }
        storedIds[storedId] = tip
        storedIds[tip] = tip
        if (cached != null) currentIds[tip] = cached
    }

    /** Opening a thread and its first submit share one resume, even when they overlap. */
    suspend fun resume(storedId: String): String =
        resumeMutex.withLock {
            val canonical = canonicalStored(storedId)
            currentIds[canonical] ?: refresh(canonical)
        }

    suspend fun submit(
        storedId: String,
        text: String,
        queued: Boolean,
        /**
         * The canonical `prompt.submit` names the admission `input_id` (the shared client's
         * `submission_id` is translated there): the authority refuses a receipt-less admission with
         * `4001 invalid_params`, and the client's own id is what makes a retry idempotent. Fresh per
         * send, reused unchanged across this call's one 4001 re-resolve.
         *
         * Declared before [prepare] so a trailing lambda still means the text transform.
         */
        submissionId: String = "hl-" + java.util.UUID.randomUUID(),
        prepare: (suspend (String) -> String)? = null,
    ): JsonElement? {
        val current = resume(storedId)
        try {
            return submitTo(current, prepare?.invoke(current) ?: text, queued, submissionId)
        } catch (error: GatewayRpcException) {
            if (!error.isSessionNotFound()) throw error
        }
        // Only an explicit refusal is safe to retry. Unknown transport outcomes pass through.
        val refreshed =
            resumeMutex.withLock {
                val canonical = canonicalStored(storedId)
                val cached = currentIds[canonical]
                if (cached != null && cached != current) {
                    cached
                } else {
                    currentIds.remove(canonical)
                    refresh(canonical)
                }
            }
        try {
            return submitTo(refreshed, prepare?.invoke(refreshed) ?: text, queued, submissionId)
        } catch (error: GatewayRpcException) {
            if (!error.isSessionNotFound()) throw error
            resumeMutex.withLock {
                val canonical = canonicalStored(storedId)
                if (currentIds[canonical] == refreshed) currentIds.remove(canonical)
            }
            throw GatewayRpcException(
                message = "Session ${canonicalStored(storedId)} not found after resuming again — reopen from Sessions or create a new chat",
                kind = RpcFailureKind.REJECTED,
                code = 4001,
                cause = error,
            )
        }
    }

    private suspend fun refresh(storedId: String): String {
        // descendant (stored tip) → resume (runtime id) → submit; REST alone never creates a runtime.
        val tip = resolve(storedId)
        // Resume snapshots can surface prompts before the returned runtime id is bound. Re-read the
        // canonical stored identity after each suspension: an adoption may have moved it meanwhile.
        storedIds[tip] = canonicalStored(storedId)
        val current =
            try {
                resumeSession(tip)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // A resume timeout is not an unknown prompt outcome: no prompt was sent yet.
                throw IllegalStateException(
                    "Session resume failed; prompt was not sent: ${error.message ?: "dashboard unavailable"}",
                    error,
                )
            }
        val canonical = canonicalStored(storedId)
        currentIds[canonical] = current
        storedIds[current] = canonical
        storedIds[tip] = canonical
        return current
    }

    private suspend fun submitTo(
        session: String,
        text: String,
        queued: Boolean,
        submissionId: String,
    ): JsonElement? =
        request(
            buildJsonObject {
                put("session_id", session)
                put("text", text)
                put("input_id", submissionId)
                if (queued) put("queued", true)
            },
        )
}

internal fun GatewayRpcException.isSessionNotFound(): Boolean =
    kind == RpcFailureKind.REJECTED && code == 4001 && message.orEmpty().contains("session not found", ignoreCase = true)
