package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.SessionPage
import dev.loosewire.hermeslight.data.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BotSessionsTest {
    @Test
    fun `canonical session opens directly without listing or creating`() =
        runBlocking {
            val fixture = Fixture()
            fixture.canonicalSession = "canonical-bot"
            fixture.filtered = listOf(row("registry-bot"))
            fixture.open()
            assertEquals(listOf("canonical-bot"), fixture.opened)
            assertTrue(fixture.requests.isEmpty())
            assertEquals(0, fixture.created)
        }

    @Test
    fun `blank canonical session falls back to the registry`() =
        runBlocking {
            val fixture = Fixture()
            fixture.canonicalSession = "   "
            fixture.filtered = listOf(row("bot"))
            fixture.open()
            assertEquals(listOf("bot"), fixture.opened)
            assertEquals(0, fixture.created)
        }

    @Test
    fun `filtered title resolves trimmed titles empty chats and trimmed profiles`() =
        runBlocking {
            val fixture = Fixture()
            fixture.filtered =
                listOf(
                    row("wrong-profile", title = BOT_CHAT_TITLE, profile = "other"),
                    row("display-name-only").copy(rawTitle = null),
                    row("blank-id", title = BOT_CHAT_TITLE, profile = null).copy(id = " "),
                    row("bot", title = "  $BOT_CHAT_TITLE  ", profile = " chef ", count = 0, archived = true),
                )
            fixture.open()
            assertEquals(listOf("bot"), fixture.opened)
            assertEquals(listOf<Triple<String, String?, Int>>(Triple("chef", BOT_CHAT_TITLE, 0)), fixture.requests)
            assertEquals(0, fixture.created)
        }

    @Test
    fun `paged fallback finds the canonical chat`() =
        runBlocking {
            val fixture = Fixture()
            fixture.filtered = emptyList()
            fixture.pages =
                listOf(
                    listOf(row("side", title = "Another chat")),
                    listOf(row("bot")),
                )
            fixture.open()
            assertEquals(listOf("bot"), fixture.opened)
            assertEquals(
                listOf(
                    Triple("chef", BOT_CHAT_TITLE, 0),
                    Triple("chef", null, 0),
                    Triple("chef", null, 1),
                ),
                fixture.requests,
            )
            assertEquals(0, fixture.created)
        }

    @Test
    fun `fallback stops after three pages`() =
        runBlocking {
            val fixture = Fixture()
            fixture.filtered = emptyList()
            fixture.pages =
                listOf(
                    listOf(row("a", title = "A")),
                    listOf(row("b", title = "B")),
                    listOf(row("c", title = "C")),
                    listOf(row("bot")),
                )
            fixture.open()
            assertEquals(listOf("created"), fixture.opened)
            assertEquals(1, fixture.created)
            assertEquals(
                listOf(
                    Triple("chef", BOT_CHAT_TITLE, 0),
                    Triple("chef", null, 0),
                    Triple("chef", null, 1),
                    Triple("chef", null, 2),
                ),
                fixture.requests,
            )
            assertTrue("bot" !in fixture.opened)
        }

    @Test
    fun `fallback never selects a side chat by recency`() =
        runBlocking {
            val fixture = Fixture()
            fixture.filtered = emptyList()
            fixture.pages =
                listOf(
                    listOf(
                        row("side-new", title = "Planning", updated = 9_000, count = 3),
                        row("side-empty", title = "Notes", updated = 8_000, count = 0),
                        row("bot", updated = 1),
                        row("side-archived", title = "Old", updated = 10_000, archived = true),
                    ),
                )
            fixture.open()
            assertEquals(listOf("bot"), fixture.opened)
            assertTrue("side-new" !in fixture.opened)
            assertTrue("side-empty" !in fixture.opened)
            assertTrue("side-archived" !in fixture.opened)
            assertEquals(0, fixture.created)
        }

    @Test
    fun `no match creates exactly one session`() =
        runBlocking {
            val fixture = Fixture()
            fixture.filtered = listOf(row("side", title = "Not Bot Chat"))
            fixture.pages = emptyList()
            fixture.open()
            assertEquals(listOf("created"), fixture.opened)
            assertEquals(1, fixture.created)
            assertEquals(
                listOf(
                    Triple("chef", BOT_CHAT_TITLE, 0),
                    Triple("chef", null, 0),
                ),
                fixture.requests,
            )
        }

    @Test
    fun `failures and cancellation propagate without creating`() =
        runBlocking {
            for (failure in listOf(IllegalStateException("offline"), CancellationException("left Bots"))) {
                var created = false
                var opened: String? = null
                assertFailsWith<Exception> {
                    openCanonicalBotSession(
                        profile = "chef",
                        canonicalSession = null,
                        sessions = { _, _, _ -> throw failure },
                        open = { opened = it },
                        create = { created = true },
                    )
                }
                assertTrue(!created && opened == null)
            }
        }

    @Test
    fun `fallback failure propagates without creating`() =
        runBlocking {
            for (failure in listOf(IllegalStateException("offline"), CancellationException("left Bots"))) {
                var created = false
                var opened: String? = null
                assertFailsWith<Exception> {
                    openCanonicalBotSession(
                        profile = "chef",
                        canonicalSession = null,
                        sessions = { _, title, _ ->
                            if (title != null) {
                                SessionPage(emptyList(), 0, 100, 0, false)
                            } else {
                                throw failure
                            }
                        },
                        open = { opened = it },
                        create = { created = true },
                    )
                }
                assertTrue(!created && opened == null)
            }
        }

    @Test
    fun `reopen follows the changed canonical registry instead of pinning`() =
        runBlocking {
            val fixture = Fixture()
            fixture.filtered = listOf(row("old-bot"))
            fixture.canonicalSession = "canonical-one"
            fixture.open()
            assertEquals(listOf("canonical-one"), fixture.opened)

            fixture.opened.clear()
            fixture.canonicalSession = "canonical-two"
            fixture.open()
            assertEquals(listOf("canonical-two"), fixture.opened)
            assertTrue(fixture.requests.isEmpty())
        }

    private class Fixture {
        var canonicalSession: String? = null
        var filtered: List<SessionSummary> = emptyList()
        var pages: List<List<SessionSummary>> = emptyList()
        val requests = mutableListOf<Triple<String, String?, Int>>()
        val opened = mutableListOf<String>()
        var created = 0
        private var fallbackPage = 0

        suspend fun open() {
            openCanonicalBotSession(
                profile = "chef",
                canonicalSession = canonicalSession,
                sessions = { profile, title, offset ->
                    requests += Triple(profile, title, offset)
                    if (title != null) {
                        SessionPage(filtered, filtered.size, 100, offset, false)
                    } else {
                        val rows = pages.getOrElse(fallbackPage) { emptyList() }
                        val hasMore = fallbackPage < pages.lastIndex
                        fallbackPage++
                        SessionPage(rows, pages.sumOf { it.size }, 100, offset, hasMore)
                    }
                },
                open = { opened += it },
                create = {
                    created++
                    opened += "created"
                },
            )
        }
    }
}

private fun row(
    id: String,
    title: String = BOT_CHAT_TITLE,
    profile: String? = "chef",
    count: Int? = 1,
    updated: Long? = 0,
    archived: Boolean = false,
): SessionSummary =
    SessionSummary(
        id = id,
        title = title,
        source = "cli",
        profile = profile,
        preview = null,
        displayName = null,
        model = null,
        messageCount = count,
        status = null,
        updatedAtEpochMs = updated,
        unread = null,
        pinned = false,
        archived = archived,
    )
