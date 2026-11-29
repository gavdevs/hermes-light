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
    fun `main is the newest non-empty session across profile-filtered pages`() =
        runBlocking {
            val fixture = Fixture()
            fixture.pages =
                listOf(
                    listOf(row("empty", 100, 0), row("old", 10), row("other-profile", 200, profile = "other")),
                    listOf(row("main", 80), row("middle", 30)),
                )
            fixture.open()
            assertEquals(listOf("main"), fixture.opened)
            assertEquals(listOf("chef" to 0, "chef" to 3), fixture.requests)
            assertEquals(0, fixture.created)
        }

    @Test
    fun `absent timestamps preserve server recent order and unknown counts use nonblank preview`() =
        runBlocking {
            val fixture = Fixture()
            fixture.pages =
                listOf(
                    listOf(
                        row("blank", null, null, "  "),
                        row("main", null, null, "hello"),
                        row("older", null),
                    ),
                )
            fixture.open()
            assertEquals(listOf("main"), fixture.opened)
        }

    @Test
    fun `no sessions or only empty sessions creates and opens exactly one session`() =
        runBlocking {
            for (rows in listOf(emptyList(), listOf(row("empty", 50, 0, "stale preview")))) {
                val fixture = Fixture()
                fixture.pages = listOf(rows)
                fixture.open()
                assertEquals(1, fixture.created)
                assertEquals(listOf("created"), fixture.opened)
            }
        }

    @Test
    fun `empty terminal page stops pagination without losing the main session`() =
        runBlocking {
            val fixture = Fixture()
            fixture.pages = listOf(listOf(row("main", 10)), emptyList(), listOf(row("unreachable", 100)))
            fixture.open()
            assertEquals(listOf("main"), fixture.opened)
            assertEquals(2, fixture.requests.size)
        }

    @Test
    fun `failed or cancelled resolution never creates a replacement session`() =
        runBlocking {
            for (failure in listOf(IllegalStateException("offline"), CancellationException("left Bots"))) {
                var created = false
                var opened = false
                assertFailsWith<Exception> {
                    openMainBotSession(
                        profile = "chef",
                        sessions = { _, _ -> throw failure },
                        open = { opened = true },
                        create = { created = true },
                    )
                }
                assertTrue(!created && !opened)
            }
        }

    private class Fixture {
        var pages: List<List<SessionSummary>> = emptyList()
        val requests = mutableListOf<Pair<String, Int>>()
        val opened = mutableListOf<String>()
        var created = 0

        suspend fun open() {
            openMainBotSession(
                profile = "chef",
                sessions = { profile, offset ->
                    val index = requests.size
                    requests += profile to offset
                    SessionPage(pages[index], pages.sumOf { it.size }, 3, offset, index < pages.lastIndex)
                },
                open = { opened += it.id },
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
    updated: Long?,
    count: Int? = 1,
    preview: String? = null,
    profile: String = "chef",
): SessionSummary =
    SessionSummary(
        id = id,
        title = id,
        source = "cli",
        profile = profile,
        preview = preview,
        displayName = null,
        model = null,
        messageCount = count,
        status = null,
        updatedAtEpochMs = updated,
        unread = null,
        pinned = false,
        archived = false,
    )
