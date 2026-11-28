package dev.loosewire.hermeslight

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticsSenderTest {
    @Test
    fun `whole report is one turn in a titled session reused on explicit sends`() =
        runBlocking {
            val titles = mutableListOf<String>()
            val turns = mutableListOf<Pair<String, String>>()
            val sender =
                DiagnosticsSender(
                    find = { null },
                    create = { title ->
                        titles.add(title)
                        "diagnostics-session"
                    },
                    submit = { session, text ->
                        turns.add(session to text)
                        true
                    },
                )
            val report =
                "Hermes Light diagnostics\nversion: 0.3.0\nendpoint: localhost\nevents: 200\n" +
                    (1..200).joinToString("\n") { "event $it" }
            assertTrue(sender.send(report))
            assertEquals(listOf(DIAGNOSTICS_SESSION_TITLE), titles)
            assertEquals(listOf("diagnostics-session" to report), turns)
            assertTrue(sender.send("second report"))
            assertEquals(1, titles.size)
            assertEquals(listOf("diagnostics-session" to report, "diagnostics-session" to "second report"), turns)
        }

    @Test
    fun `existing diagnostics session is reused and refusal is not reported sent or retried`() =
        runBlocking {
            var calls = 0
            val sender =
                DiagnosticsSender(
                    find = { "existing" },
                    create = { error("Must reuse existing diagnostics session") },
                    submit = { session, _ ->
                        assertEquals("existing", session)
                        calls++
                        false
                    },
                )
            assertFalse(sender.send("report"))
            assertEquals(1, calls)
        }
}
