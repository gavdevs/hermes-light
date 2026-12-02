package dev.loosewire.hermeslight

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal const val BOT_CHAT_TITLE = "Bot Chat"
private const val PROFILE_SESSION_LIST_LIMIT = 200

/** Profile/title identity only. Caller cancellation fences navigation, not a create already sent. */
internal class BotSessions(
    private val scope: CoroutineScope,
    private val request: suspend (String, JsonObject) -> JsonElement?,
) {
    private val flights = mutableMapOf<String, Deferred<String>>()

    suspend fun resolve(profile: String): String {
        val flight =
            synchronized(flights) {
                flights[profile] ?: scope.async(start = CoroutineStart.LAZY) { resolveChat(profile) }.also { pending ->
                    flights[profile] = pending
                    pending.invokeOnCompletion {
                        synchronized(flights) {
                            if (flights[profile] === pending) flights.remove(profile)
                        }
                    }
                }
            }
        return flight.await()
    }

    /** Connection replacement must not let an old creation continue on a new socket. */
    fun clear() {
        synchronized(flights) {
            val pending = flights.values.toList()
            flights.clear()
            pending.forEach { it.cancel() }
        }
    }

    private suspend fun resolveChat(profile: String): String {
        var operation = "resolve"
        try {
            val listed =
                call(
                    "session.list",
                    buildJsonObject {
                        put("title", BOT_CHAT_TITLE)
                        put("include_hidden", true)
                        put("profile", profile)
                        put("limit", PROFILE_SESSION_LIST_LIMIT)
                    },
                )
            val rows =
                (listed as? JsonArray) ?: ((listed as? JsonObject)?.get("sessions") as? JsonArray)
                    ?: error("session.list failed: dashboard did not return sessions")
            for (index in 0 until minOf(rows.size, PROFILE_SESSION_LIST_LIMIT)) {
                val row = rows[index] as? JsonObject ?: continue
                if (row.text("title")?.trim() != BOT_CHAT_TITLE) continue
                if (row.text("profile")?.trim()?.let { it != profile } == true) continue
                row.sessionId()?.let { return it }
            }
            operation = "create"
            val created =
                call(
                    "session.create",
                    buildJsonObject {
                        put("title", BOT_CHAT_TITLE)
                        put("profile", profile)
                    },
                ) as? JsonObject ?: error("session.create failed: dashboard did not return a session")
            var id = created.sessionId() ?: error("session.create failed: dashboard did not return a session_id")
            // Title and visibility are already settled by the create above. The canonical authority
            // backend does not serve these two legacy verbs at all (`-32601 unknown method`; a title
            // or visibility change now rides `session.mutate`), so their refusal must not fail a
            // chat that exists — the bot's own row still resolves by title.
            betterEffort {
                val titled =
                    call(
                        "session.title",
                        buildJsonObject {
                            put("session_id", id)
                            put("title", BOT_CHAT_TITLE)
                            put("profile", profile)
                        },
                    )
                (titled as? JsonObject)?.storedSessionId()?.let { id = it }
            }
            betterEffort {
                val hidden =
                    call(
                        "session.set_hidden",
                        buildJsonObject {
                            put("session_id", id)
                            put("hidden", true)
                            put("profile", profile)
                        },
                    )
                (hidden as? JsonObject)?.storedSessionId()?.let { id = it }
            }
            return id
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IllegalStateException("could not $operation this bot's chat: ${error.message ?: "dashboard request failed"}", error)
        }
    }

    /**
     * Runs [block] and discards every ordinary failure. Only used for a verb whose effect the chat
     * does not depend on (a title or visibility the create already applied), so it can never turn a
     * usable session into an error; cancellation still propagates.
     */
    private inline fun betterEffort(block: () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // deliberately ignored: cosmetic follow-up
        }
    }

    private suspend fun call(
        method: String,
        params: JsonObject,
    ): JsonElement? =
        try {
            request(method, params)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw IllegalStateException("$method failed: ${error.message ?: "dashboard request failed"}", error)
        }

    private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.storedSessionId(): String? = text("stored_session_id") ?: text("session_key")

    private fun JsonObject.sessionId(): String? = storedSessionId() ?: text("session_id") ?: text("id")
}
