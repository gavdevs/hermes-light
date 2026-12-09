/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for the dashboard quota document and its pure text helpers.
 */
package dev.loosewire.hermeslight.net

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuotasTest {
    private val healthy =
        """
        {"fetchedAt":"2026-12-08T00:12:34Z",
         "synthetic":{"ok":true,"percentRemaining":11.9,"nextRegenAt":"2026-12-08T00:33:18Z",
                      "nextRegenPercent":2,"renewsAt":"2026-12-08T05:29:56Z",
                      "remainingCredits":null,"maxCredits":null,"fetchedAt":"2026-12-08T00:12:34Z",
                      "error":null,"extra":"ignored"},
         "opencode":{"ok":true,
                     "rolling":{"status":"ok","percent":0,"resetsAt":"2026-12-08T05:30:36Z"},
                     "weekly":{"status":"ok","percent":0,"resetsAt":"2026-12-14T00:00:00Z"},
                     "monthly":{"status":"ok","percent":59,"resetsAt":"2026-12-24T17:42:35Z"},
                     "fetchedAt":"2026-12-08T00:12:34Z","error":null}}
        """.trimIndent()

    @Test
    fun `healthy document parses both providers and all three Go meters`() {
        val document = parseQuotas(healthy)

        assertEquals(epoch("2026-12-08T00:12:34Z"), document.fetchedAt)
        val synthetic = requireNotNull(document.synthetic)
        assertTrue(synthetic.ok)
        assertEquals(11.9, synthetic.percentRemaining)
        assertEquals(epoch("2026-12-08T00:33:18Z"), synthetic.nextRegenAt)
        assertEquals(2.0, synthetic.nextRegenPercent)
        assertEquals(epoch("2026-12-08T05:29:56Z"), synthetic.renewsAt)
        assertNull(synthetic.remainingCredits)
        assertNull(synthetic.error)

        val go = requireNotNull(document.opencode)
        assertTrue(go.ok)
        assertEquals(0.0, requireNotNull(go.rolling).percentUsed)
        assertEquals(0.0, requireNotNull(go.weekly).percentUsed)
        val monthly = requireNotNull(go.monthly)
        assertEquals(59.0, monthly.percentUsed)
        assertEquals("ok", monthly.status)
        assertEquals(epoch("2026-12-24T17:42:35Z"), monthly.resetsAt)
    }

    @Test
    fun `legacy Synthetic credit strings stay credits and never become a percent`() {
        val document =
            parseQuotas(
                """
                {"fetchedAt":"2026-12-08T00:12:34Z",
                 "synthetic":{"ok":true,"percentRemaining":null,"nextRegenAt":null,
                              "nextRegenPercent":null,"renewsAt":"2026-12-08T05:29:56Z",
                              "remainingCredits":"${'$'}4.20","maxCredits":"${'$'}12.00"},
                 "opencode":{"ok":true,"rolling":{"status":"ok","percent":0}}}
                """.trimIndent(),
            )

        val synthetic = requireNotNull(document.synthetic)
        assertNull(synthetic.percentRemaining)
        assertEquals(4.2, synthetic.remainingCredits)
        assertEquals(12.0, synthetic.maxCredits)
    }

    @Test
    fun `an omitted Go meter stays absent`() {
        val document =
            parseQuotas(
                """
                {"fetchedAt":"2026-12-08T00:12:34Z",
                 "opencode":{"ok":true,
                             "rolling":{"status":"ok","percent":4,"resetsAt":"2026-12-08T05:30:36Z"},
                             "monthly":{"status":"ok","percent":59,"resetsAt":"2026-12-24T17:42:35Z"}}}
                """.trimIndent(),
            )

        val go = requireNotNull(document.opencode)
        assertEquals(4.0, go.rolling?.percentUsed)
        assertNull(go.weekly)
        assertEquals(59.0, go.monthly?.percentUsed)
    }

    @Test
    fun `one provider ok false carries its reason while the other still parses`() {
        val document =
            parseQuotas(
                """
                {"fetchedAt":"2026-12-08T00:12:34Z",
                 "synthetic":{"ok":false,"error":"HTTP 401"},
                 "opencode":{"ok":true,"monthly":{"status":"rate-limited","percent":59,"resetsAt":null}}}
                """.trimIndent(),
            )

        val synthetic = requireNotNull(document.synthetic)
        assertFalse(synthetic.ok)
        assertEquals("HTTP 401", synthetic.error)
        assertNull(synthetic.percentRemaining)
        val go = requireNotNull(document.opencode)
        assertTrue(go.ok)
        assertEquals("rate-limited", go.monthly?.status)
        assertEquals(59.0, go.monthly?.percentUsed)
    }

    @Test
    fun `an error without an ok flag is still a failure`() {
        val document = parseQuotas("""{"opencode":{"error":"no key"}}""")

        val go = requireNotNull(document.opencode)
        assertFalse(go.ok)
        assertEquals("no key", go.error)
    }

    @Test
    fun `a body that is not a quota document is a typed failure`() {
        for (body in listOf("not json", "[]", "{}", """{"other":1}""")) {
            assertFailsWith<UsagePayloadException> { parseQuotas(body) }
        }
    }

    private fun epoch(text: String): Long = Instant.parse(text).toEpochMilli()
}

class UsageTextTest {
    private val now = Instant.parse("2026-12-08T00:12:34Z").toEpochMilli()

    @Test
    fun `countdown uses the design's minute hour and day shapes`() {
        assertEquals("now", UsageText.countdown(now, now))
        assertEquals("now", UsageText.countdown(now, now - 1))
        assertEquals("<1m", UsageText.countdown(now, now + 30_000))
        assertEquals("6m", UsageText.countdown(now, now + 6 * MINUTE))
        assertEquals("2h", UsageText.countdown(now, now + 120 * MINUTE))
        assertEquals("3h 12m", UsageText.countdown(now, now + 192 * MINUTE))
        assertEquals("4d 2h", UsageText.countdown(now, now + (4 * 1440 + 120) * MINUTE))
    }

    @Test
    fun `age names how old the cached document is`() {
        assertEquals("just now", UsageText.age(now, now))
        assertEquals("just now", UsageText.age(now, now - 30_000))
        assertEquals("just now", UsageText.age(now, now + 60_000))
        assertEquals("2m ago", UsageText.age(now, now - 2 * MINUTE))
        assertEquals("3h 12m ago", UsageText.age(now, now - 192 * MINUTE))
        assertEquals("4d 2h ago", UsageText.age(now, now - (4 * 1440 + 120) * MINUTE))
    }

    @Test
    fun `freshness flips exactly at five minutes`() {
        assertFalse(UsageText.isStale(now, now))
        assertFalse(UsageText.isStale(now, now - (5 * MINUTE - 1_000)))
        assertTrue(UsageText.isStale(now, now - 5 * MINUTE))
        assertTrue(UsageText.isStale(now, now - (5 * MINUTE + 1_000)))
        // A clock rollback must not make the cache look stale forever.
        assertFalse(UsageText.isStale(now, now + 5 * MINUTE))
    }

    @Test
    fun `full regeneration uses the published 202-minute ticks only when the step is stated`() {
        val next = now + 20 * MINUTE
        val expected = next + 44 * 202 * MINUTE

        assertEquals(expected, UsageText.fullRegenAt(next, 11.9, 2.0))
        assertEquals(next, UsageText.fullRegenAt(next, 100.0, 2.0))
        assertNull(UsageText.fullRegenAt(next, 11.9, null))
        assertNull(UsageText.fullRegenAt(next, null, 2.0))
        assertNull(UsageText.fullRegenAt(null, 11.9, 2.0))
        assertNull(UsageText.fullRegenAt(next, 11.9, 0.0))
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
