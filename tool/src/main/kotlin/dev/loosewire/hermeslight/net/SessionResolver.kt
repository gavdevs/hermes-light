/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Phone-created session identity follows the dashboard's stored transcript
 * rules derived from Hermes Mobile (https://github.com/Hy4ri/hermes-mobile), Apache-2.0.
 */
package dev.loosewire.hermeslight.net

import android.util.Log
import dev.loosewire.hermeslight.data.MessagePage
import dev.loosewire.hermeslight.data.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Resolves the stored transcript id of a session the app already holds.
 *
 * `session.create` returns a provisional id; the transcript lives under the descendant the dashboard
 * later reports. A registration remembers when the create call started, so a list fallback can only
 * pick a session created inside that 15 second window under the same dashboard profile. Candidates
 * are verified with one messages read before they are adopted; every alias of the held id is
 * rewritten so a caller still holding the old id lands on the same thread.
 *
 * [api] must be a raw [Api] without the recovery callback, otherwise verification would recurse.
 * [current] gates the adoption callback (foreground/connection checks); [clear] additionally bumps a
 * generation so an in-flight resolution cannot adopt across a profile switch.
 */
internal class SessionResolver(
    private val api: Api,
    private val current: () -> Boolean = { true },
    private val onAdopt: (String, String) -> Unit = { _, _ -> },
) {
    private data class Registration(
        val createdAtEpochMs: Long,
        val profile: String?,
        val storedId: String?,
    )

    private val lock = Any()
    private val resolveMutex = Mutex()
    private val registrations = mutableMapOf<String, Registration>()
    private val aliases = mutableMapOf<String, String>()
    private val verifiedPages = mutableMapOf<String, MessagePage>()
    private val botChats = mutableSetOf<String>()
    private var generation = 0L

    /**
     * Remembers a create call. [storedId] is the dashboard's authoritative hint when the create
     * result provides one; it is used as the first lookup candidate and still verified with a
     * messages read before its page is trusted.
     */
    fun register(
        provisionalId: String,
        createdAtEpochMs: Long,
        profile: String?,
        storedId: String? = null,
    ) {
        require(provisionalId.isNotBlank()) { "created session id must not be blank" }
        val hint = storedId?.takeIf { it.isNotBlank() }
        synchronized(lock) {
            val registration = Registration(createdAtEpochMs, profile, hint)
            registrations[provisionalId] = registration
            hint?.let { registrations[it] = registration }
            // An earlier adoption wins; a fresh registration only aliases an untouched create id.
            if (hint != null && canonicalLocked(provisionalId) == provisionalId) {
                aliases[provisionalId] = hint
                aliases[hint] = hint
            }
        }
    }

    /** Bot identity comes from its registry, never a creation-window or recent-session guess. */
    fun registerBotChat(id: String) {
        synchronized(lock) {
            botChats += id
            botChats += canonicalLocked(id)
        }
    }

    /**
     * Verifies and adopts the best stored id for [id], or returns [id] unchanged when nothing can be
     * proven. Never throws a 404: recovery callers retry the returned id exactly once and produce
     * the named session error only if that retry also fails. Non-404 API failures propagate.
     */
    suspend fun resolve(
        endpoint: Endpoint,
        id: String,
        profile: String? = null,
    ): String {
        require(id.isNotBlank()) { "session id must not be blank" }
        // Captured before the queue, so a clear() that happens while this call waits still wins.
        val enteredGeneration = generationSnapshot()
        return resolveMutex.withLock {
            if (!isLive(enteredGeneration)) return@withLock id
            val canonicalId = canonical(id)
            // A failed re-resolution must not leave a page from an earlier resolve available.
            synchronized(lock) { verifiedPages.remove(canonicalId) }
            val registration = registrationFor(canonicalId) ?: registrationFor(id)
            val effectiveProfile = profile ?: registration?.profile
            val baseId = canonicalId

            val descendant = descendantOrNull(endpoint, baseId, effectiveProfile)
            if (!isLive(enteredGeneration)) return@withLock id
            if (descendant != null) {
                val page = verify(endpoint, descendant, effectiveProfile) ?: return@withLock id
                if (!isLive(enteredGeneration)) return@withLock id
                return@withLock adoptVerified(id, descendant, page, enteredGeneration)
            }

            if (synchronized(lock) { id in botChats || baseId in botChats }) {
                val page = verify(endpoint, baseId, effectiveProfile) ?: return@withLock id
                if (!isLive(enteredGeneration)) return@withLock id
                return@withLock adoptVerified(id, baseId, page, enteredGeneration)
            }

            // The descendant endpoint is gone. A recent-session row can stand in only when its real
            // creation time (registered, or read from the row itself) bounds a search.
            val listed = listRecent(endpoint, effectiveProfile)
            if (!isLive(enteredGeneration)) return@withLock id
            val known = listed.firstOrNull { it.id == baseId || it.id == id || it.id == canonicalId }
            val knownTitle = if (registration == null) known?.title else null
            val createdFrom = registration?.createdAtEpochMs ?: known?.createdAtEpochMs ?: return@withLock id
            val createdTo = createdFrom + ADOPTION_WINDOW_MS
            val candidate =
                listed
                    .asSequence()
                    .filter { row -> sameProfile(row, effectiveProfile) }
                    .filter { row -> row.createdAtEpochMs?.let { it in createdFrom..createdTo } == true }
                    .filter { row -> knownTitle == null || row.title == knownTitle }
                    .maxWithOrNull(
                        compareBy<SessionSummary>(
                            { it.createdAtEpochMs ?: Long.MIN_VALUE },
                            { it.updatedAtEpochMs ?: Long.MIN_VALUE },
                        ),
                    )
                    ?: return@withLock id
            val page = verify(endpoint, candidate.id, effectiveProfile) ?: return@withLock id
            if (!isLive(enteredGeneration)) return@withLock id
            adoptVerified(id, candidate.id, page, enteredGeneration)
        }
    }

    /**
     * Initial-create contract. Resolves like [resolve], then guarantees a verified transcript page:
     * when no candidate could be adopted, the held id itself is read exactly once. A 404 on that
     * single read is the named session error; there is no second create retry.
     */
    suspend fun create(
        endpoint: Endpoint,
        id: String,
        profile: String? = null,
    ): String {
        require(id.isNotBlank()) { "session id must not be blank" }
        val enteredGeneration = generationSnapshot()
        val resolved = resolve(endpoint, id, profile)
        if (!isLive(enteredGeneration)) return id
        if (verifiedMessages(resolved) != null) return resolved
        val targetAtResolve = canonical(resolved)
        val effectiveProfile = profile ?: registrationProfile(resolved) ?: registrationProfile(id)
        val page =
            try {
                api.messages(
                    endpoint = endpoint,
                    id = id,
                    limit = Api.DEFAULT_PAGE_SIZE,
                    order = "latest",
                    profile = effectiveProfile,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: ApiException) {
                if (error.httpCode == 404) throw sessionNotFound(id, null, error)
                throw error
            }
        if (!isLive(enteredGeneration) || !current()) return id
        synchronized(lock) {
            if (generation == enteredGeneration && canonicalLocked(id) == targetAtResolve) {
                verifiedPages[targetAtResolve] = page
            }
        }
        return id
    }

    /** The adopted tip for every alias of [id]; unrelated and unadopted ids map to themselves. */
    fun canonical(id: String): String = synchronized(lock) { canonicalLocked(id) }

    /**
     * The latest page verified while resolving [id]. It is never consumed: callers may read it more
     * than once, and a later verification replaces it for that identity.
     */
    fun verifiedMessages(id: String): MessagePage? =
        synchronized(lock) {
            verifiedPages[canonicalLocked(id)]
        }

    /** Forget every alias and verified page, and invalidate any resolution already in flight. */
    fun clear() {
        synchronized(lock) {
            generation++
            registrations.clear()
            aliases.clear()
            verifiedPages.clear()
            botChats.clear()
        }
    }

    private suspend fun descendantOrNull(
        endpoint: Endpoint,
        id: String,
        profile: String?,
    ): String? =
        try {
            api.latestDescendant(endpoint, id, profile)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            when {
                error.httpCode == 404 -> null
                error.kind == ApiErrorKind.INVALID_RESPONSE -> null
                else -> throw error
            }
        }

    /**
     * One messages read proves a candidate is addressable. A 404 or malformed transcript rejects the
     * candidate without a second attempt; other failures stay honest and propagate.
     */
    private suspend fun verify(
        endpoint: Endpoint,
        id: String,
        profile: String?,
    ): MessagePage? =
        try {
            api.messages(
                endpoint = endpoint,
                id = id,
                limit = Api.DEFAULT_PAGE_SIZE,
                order = "latest",
                profile = profile,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            when {
                error.httpCode == 404 -> null
                error.kind == ApiErrorKind.INVALID_RESPONSE -> null
                else -> throw error
            }
        }

    /**
     * No source filter and no message floor: a phone-created chat can settle under a different source
     * than the provisional row, and its first message may not be persisted yet, so only the profile
     * and creation window may narrow the page.
     */
    private suspend fun listRecent(
        endpoint: Endpoint,
        profile: String?,
    ): List<SessionSummary> =
        try {
            api
                .sessions(
                    endpoint = endpoint,
                    limit = Api.SESSION_LIST_MAX,
                    offset = 0,
                    order = "recent",
                    source = null,
                    excludeSources = null,
                    profile = profile,
                    minMessages = 0,
                ).sessions
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            when {
                error.httpCode == 404 -> emptyList()
                error.kind == ApiErrorKind.INVALID_RESPONSE -> emptyList()
                else -> throw error
            }
        }

    private fun sameProfile(
        row: SessionSummary,
        profile: String?,
    ): Boolean =
        if (profile == null) {
            // The default-profile bucket is its own identity; explicit other profiles are not it.
            row.profile == null
        } else {
            row.profile == null || row.profile == profile
        }

    private fun adoptVerified(
        sourceId: String,
        tipId: String,
        page: MessagePage,
        enteredGeneration: Long,
    ): String {
        // A connection/profile change may make the verified candidate irrelevant; adopt nothing.
        if (!current()) return sourceId
        val tip =
            synchronized(lock) {
                // clear() wins even if it raced the verification: no alias or page may survive it.
                if (generation != enteredGeneration) return sourceId
                val sourceCanonical = canonicalLocked(sourceId)
                val target = canonicalLocked(tipId)
                if (sourceId in botChats || sourceCanonical in botChats) botChats += target
                val registration =
                    registrations[sourceId]
                        ?: registrations[sourceCanonical]
                        ?: registrations[target]
                if (sourceCanonical != target) {
                    val affected =
                        aliases.keys
                            .filter { canonicalLocked(it) == sourceCanonical }
                            .toMutableSet()
                            .apply {
                                add(sourceId)
                                add(sourceCanonical)
                            }
                    affected.forEach { aliases[it] = target }
                    registration?.let { known -> affected.forEach { registrations[it] = known } }
                    verifiedPages.remove(sourceCanonical)
                }
                aliases[target] = target
                registration?.let { registrations[target] = it }
                verifiedPages[target] = page
                target
            }
        if (tip != sourceId) {
            // Switch metadata only: never a title, preview or prompt.
            runCatching { Log.d(LOG_TAG, "session $sourceId -> $tip") }
            onAdopt(sourceId, tip)
        }
        return tip
    }

    private fun canonicalLocked(id: String): String {
        // Aliases are flattened on adoption, so this walk is normally one hop; the bound only
        // stops a corrupt cycle and allocates nothing per lookup.
        var current = id
        repeat(aliases.size + 1) {
            val next = aliases[current] ?: return current
            if (next == current) return current
            current = next
        }
        return current
    }

    private fun registrationFor(id: String): Registration? = synchronized(lock) { registrations[id] }

    private fun registrationProfile(id: String): String? =
        synchronized(lock) {
            registrations[canonicalLocked(id)]?.profile ?: registrations[id]?.profile
        }

    private fun generationSnapshot(): Long = synchronized(lock) { generation }

    /** A clear() invalidates even a still-foreground resolution made for the previous profile. */
    private fun isLive(enteredGeneration: Long): Boolean = synchronized(lock) { generation == enteredGeneration }

    private companion object {
        const val ADOPTION_WINDOW_MS: Long = 15_000L
        const val LOG_TAG: String = "HermesLightSession"
    }
}
