/*
 * Copyright 2026 LooseWireDev
 *
 * Long-take acceptance for the BrightHermes DictationTake port. The synthetic take is
 * sample-exact: words every 0.5 s, 28 s decode windows, 24 s stride, required seam anchors.
 * Text-only dashboard windows are covered separately; they carry no word timestamps.
 */
package dev.loosewire.hermeslight.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val RATE = 16_000
private const val CHUNK = RATE / 10
private const val WORD_STEP = RATE / 2
private const val PREVIEW_SAMPLES = RATE * 11 / 10

class DictationTakeTest {
    @Test
    fun `three minute take stitches overlapping windows into one continuous transcript`() {
        val harness = Harness(RATE * 180)
        harness.run()
        assertTrue(harness.take.isRecording)

        harness.finish()

        val expected = (0 until 360).map { "w%04d".format(it) }
        val final = harness.results.last()
        assertTrue(final.send)
        assertEquals(1, harness.results.count { it.send })
        assertTrue(harness.results.count { !it.send } > 0)
        assertEquals(expected.joinToString(" "), final.text)
        assertEquals(expected, final.text.split(' '))
        assertTrue(harness.take.isFinished)
        assertEquals(0, harness.take.retainedSamples)
    }

    @Test
    fun `ten minute take remains recording until release and commits once`() {
        val harness = TextHarness(RATE * 600)
        harness.run()
        assertTrue(harness.take.isRecording)
        assertTrue(harness.take.remaining > 0)

        harness.finish()

        val expected = (0 until 1200).map { "w%04d".format(it) }
        val final = harness.results.last()
        assertTrue(final.send)
        assertEquals(1, harness.results.count { it.send })
        assertEquals(expected.joinToString(" "), final.text)
        assertEquals(0, harness.take.retainedSamples)
    }

    @Test
    fun `wheel-turn cancel discards committed text and sends nothing`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val window = assertNotNull(take.next())
        val tokens = arrayOf("▁w0000")
        val timestamps = floatArrayOf(0f)
        assertEquals("w0000", take.complete(window, tokens, timestamps)?.text)

        take.cancel()

        assertTrue(take.isFinished)
        assertFalse(take.isRecording)
        assertEquals(0, take.retainedSamples)
        assertEquals(0, take.remaining)
        assertNull(take.next())
        assertNull(take.complete(window, tokens, timestamps))
        take.append(FloatArray(1), 1)
        assertEquals(0, take.retainedSamples)
    }

    @Test
    fun `release without commit discards the take`() {
        val take = DictationTake(RATE)
        take.append(FloatArray(RATE * 2), RATE * 2)

        take.release()
        take.endCapture()

        assertNull(take.next())
        assertTrue(take.isFinished)
        assertEquals(0, take.retainedSamples)
    }

    @Test
    fun `retained audio is bounded and a stalled decoder cannot overrun the take`() {
        val take = DictationTake(RATE).apply { commit() }
        val oneSecond = FloatArray(RATE)
        repeat(56) { take.append(oneSecond, RATE) }
        assertEquals(RATE * 56, take.retainedSamples)
        assertEquals(0, take.remaining)
        assertFailsWith<IllegalStateException> { take.append(oneSecond, 1) }

        val window = take.next()
        assertNotNull(window)
        assertEquals(RATE * 28, window.audio.size)
        assertEquals(RATE * 32, take.retainedSamples)
        assertEquals(RATE * 24, take.remaining)

        take.cancel()
        assertEquals(0, take.retainedSamples)
    }

    @Test
    fun `required seam mismatch aborts instead of guessing`() {
        val harness =
            Harness(RATE * 52) { window, tokens ->
                if (window.required && window.start == RATE * 24L) {
                    tokens.indices.forEach {
                        if (tokens[it] == "▁w0051" || tokens[it] == "▁w0052") tokens[it] = "▁changed$it"
                    }
                }
                tokens
            }

        val error = assertFailsWith<IllegalStateException> { harness.run() }

        assertTrue(error.message?.contains("reconcile") == true)
        assertNull(harness.take.next())
    }

    @Test
    fun `ambiguous repeated speech at a required seam aborts`() {
        val harness =
            Harness(RATE * 52) { window, tokens ->
                if (window.required && window.start == RATE * 24L) {
                    val withheld = tokens.indexOf("▁w0052")
                    if (withheld >= 0) tokens[withheld] = "▁w0051"
                }
                tokens
            }

        val error = assertFailsWith<IllegalStateException> { harness.run() }

        assertTrue(error.message?.contains("Ambiguous") == true)
    }

    @Test
    fun `ambiguous final anchor falls back to the ownership boundary`() {
        val harness =
            Harness(RATE * 52) { window, tokens ->
                if (window.final) {
                    // Second anchor match at the boundary itself (50 s, within the 0.6 s window).
                    val duplicate = tokens.indexOf("▁w0100")
                    if (duplicate >= 0) tokens[duplicate] = "▁w0099"
                }
                tokens
            }

        harness.run()
        harness.finish()

        val final = harness.results.last()
        assertTrue(final.send)
        assertEquals(1, harness.results.count { it.send })
        val expected = (0 until 100).map { "w%04d".format(it) } + listOf("w0099", "w0101", "w0102", "w0103")
        assertEquals(expected.joinToString(" "), final.text)
        assertTrue(harness.take.isFinished)
    }

    @Test
    fun `text only three window dashboard transcript stitches once`() {
        val harness = TextHarness(RATE * 60)
        harness.run()
        harness.finish()

        assertEquals(
            listOf(0L, RATE * 24L, RATE * 48L),
            harness.requiredWindows.map { it.start },
        )
        val expected = (0 until 120).map { "w%04d".format(it) }
        val final = harness.results.last()
        assertTrue(final.send)
        assertEquals(1, harness.results.count { it.send })
        assertTrue(harness.results.count { !it.send } > 0)
        assertEquals(expected.joinToString(" "), final.text)
        assertEquals(expected, final.text.split(' '))
        assertTrue(harness.take.isFinished)
        assertEquals(0, harness.take.retainedSamples)
    }

    @Test
    fun `text stitching keeps repeated words inside a window and preserves punctuation`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("no no, that is that.", take.complete(first, "no no, that is that.")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        val second = assertNotNull(take.next())
        assertEquals(
            "no no, that is that. And that is that!",
            take.complete(second, "that. And that is that!")?.text,
        )
    }

    @Test
    fun `text seam mismatch aborts instead of guessing`() {
        val harness =
            TextHarness(RATE * 52) { window, text ->
                if (window.required && window.start == RATE * 24L) "unrelated words" else text
            }

        val error = assertFailsWith<IllegalStateException> { harness.run() }

        assertTrue(error.message?.contains("reconcile") == true)
        assertNull(harness.take.next())
    }

    @Test
    fun `ambiguous repeated words across a text seam abort`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("a a", take.complete(first, "a a")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        val second = assertNotNull(take.next())
        val error = assertFailsWith<IllegalStateException> { take.complete(second, "a a a") }

        assertTrue(error.message?.contains("Ambiguous") == true)
    }

    @Test
    fun `silent text windows resume without a word anchor and still send once`() {
        val take = DictationTake(RATE).apply { commit() }

        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("a b", take.complete(first, "a b")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        val silent = assertNotNull(take.next())
        assertEquals("a b", take.complete(silent, "")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        val resumed = assertNotNull(take.next())
        assertEquals("a b c d", take.complete(resumed, "c d")?.text)

        take.release()
        take.endCapture()
        val tail = assertNotNull(take.next())
        val final = assertNotNull(take.complete(tail, ""))

        assertTrue(tail.final)
        assertTrue(final.send)
        assertEquals("a b c d", final.text)
        assertTrue(take.isFinished)
    }

    @Test
    fun `unreconcilable final tail appends its whole text`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("first words", take.complete(first, "first words")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        take.release()
        take.endCapture()
        val tail = assertNotNull(take.next())
        assertTrue(tail.final)
        val final = assertNotNull(take.complete(tail, "unrelated tail"))
        assertTrue(final.send)
        assertEquals("first words unrelated tail", final.text)
        assertTrue(take.isFinished)
    }

    @Test
    fun `ambiguous final seam takes the longest match and appends the rest`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("a b b", take.complete(first, "a b b")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        take.release()
        take.endCapture()
        val tail = assertNotNull(take.next())
        assertTrue(tail.final)
        assertEquals("a b b c", take.complete(tail, "b b c")?.text)
    }

    @Test
    fun `final seam with no overlap appends the whole tail including in-tail repeats`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("a b", take.complete(first, "a b")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        take.release()
        take.endCapture()
        val tail = assertNotNull(take.next())
        assertTrue(tail.final)
        // No anchor match ("c" shares nothing with "a b"), so the whole tail is appended. The
        // repeated "c c" is spoken inside the tail itself and is never collapsed; the stitch
        // duplicates no word because the committed seam word is "b".
        assertEquals("a b c c", take.complete(tail, "c c")?.text)
    }

    @Test
    fun `required window after a silent window keeps a leading repeat of the seam word`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("a b", take.complete(first, "a b")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        val silent = assertNotNull(take.next())
        assertEquals("a b", take.complete(silent, "")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        val resumed = assertNotNull(take.next())
        assertFalse(resumed.final)
        // The silent window cleared the anchor, so the seam word cannot be reconciled; the
        // resumed window's opening "b" is new speech after the silence and must be kept.
        assertEquals("a b b c d", take.complete(resumed, "b c d")?.text)

        take.release()
        take.endCapture()
        val tail = assertNotNull(take.next())
        assertTrue(tail.final)
        val final = assertNotNull(take.complete(tail, ""))
        assertTrue(final.send)
        assertEquals("a b b c d", final.text)
        assertTrue(take.isFinished)
    }

    @Test
    fun `final seam after a silent window collapses a repeated seam-word run`() {
        val take = DictationTake(RATE).apply { commit() }
        take.append(FloatArray(RATE * 28), RATE * 28)
        val first = assertNotNull(take.next())
        assertEquals("a b", take.complete(first, "a b")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        val silent = assertNotNull(take.next())
        assertEquals("a b", take.complete(silent, "")?.text)

        take.append(FloatArray(RATE * 24), RATE * 24)
        take.release()
        take.endCapture()
        val tail = assertNotNull(take.next())
        assertTrue(tail.final)
        // The silent window cleared the anchor, so the tail's opening repeat of the committed
        // seam word ("b") cannot be reconciled; the whole tail appends with that run collapsed.
        assertEquals("a b c", take.complete(tail, "b b c")?.text)
    }

    @Test
    fun `entirely silent take finishes without sending`() {
        val take = DictationTake(RATE).apply { commit() }
        val silence = FloatArray(RATE)
        repeat(52) { take.append(silence, RATE) }
        take.release()
        take.endCapture()

        var result: DictationTake.Result? = null
        var window = take.next()
        while (window != null) {
            result = take.complete(window, "")
            window = take.next()
        }

        val final = assertNotNull(result)
        assertFalse(final.send)
        assertEquals("", final.text)
        assertTrue(take.isFinished)
        assertEquals(0, take.retainedSamples)
    }
}

/**
 * Feeds a take the way Listener's record loop does: 100 ms chunks, a preview at most every
 * 1.1 s, one decode at a time, and the decode tail's extra `next()`.
 */
private class Harness(
    private val total: Int,
    private val transform: (DictationTake.Window, Array<String>) -> Array<String> = { _, tokens -> tokens },
) {
    val take = DictationTake(RATE).apply { commit() }
    val results = mutableListOf<DictationTake.Result>()
    private val chunk = FloatArray(CHUNK)
    private var fed = 0
    private var sinceWindow = 0

    fun run() {
        while (fed < total) {
            val size = minOf(chunk.size, total - fed)
            for (i in 0 until size) chunk[i] = ((fed + i) % 97) / 970f
            take.append(chunk, size)
            fed += size
            sinceWindow += size
            var window = take.next(preview = sinceWindow >= PREVIEW_SAMPLES)
            while (window != null) {
                complete(window)
                window = take.next()
            }
            check(take.retainedSamples <= RATE * 56)
        }
    }

    fun finish() {
        take.release()
        take.endCapture()
        var window = take.next()
        while (window != null) {
            complete(window)
            window = take.next()
        }
    }

    private fun complete(window: DictationTake.Window) {
        val (tokens, timestamps) = windowTokens(window, fed)
        take.complete(window, transform(window, tokens), timestamps)?.let { results += it }
        sinceWindow = 0
    }
}

/**
 * Feeds a take the way a dashboard Listener does: 100 ms chunks, previews, and one text-only
 * transcript per window. Dashboard responses carry no word timestamps.
 */
private class TextHarness(
    private val total: Int,
    private val transform: (DictationTake.Window, String) -> String = { _, text -> text },
) {
    val take = DictationTake(RATE).apply { commit() }
    val results = mutableListOf<DictationTake.Result>()
    val requiredWindows = mutableListOf<DictationTake.Window>()
    private val chunk = FloatArray(CHUNK)
    private var fed = 0
    private var sinceWindow = 0

    fun run() {
        while (fed < total) {
            val size = minOf(chunk.size, total - fed)
            for (i in 0 until size) chunk[i] = ((fed + i) % 97) / 970f
            take.append(chunk, size)
            fed += size
            sinceWindow += size
            var window = take.next(preview = sinceWindow >= PREVIEW_SAMPLES)
            while (window != null) {
                complete(window)
                window = take.next()
            }
            check(take.retainedSamples <= RATE * 56)
        }
    }

    fun finish() {
        take.release()
        take.endCapture()
        var window = take.next()
        while (window != null) {
            complete(window)
            window = take.next()
        }
    }

    private fun complete(window: DictationTake.Window) {
        if (window.required) requiredWindows += window
        take.complete(window, transform(window, windowText(window, fed)))?.let { results += it }
        sinceWindow = 0
    }
}

/** Plain text for the words actually audible in [window], on the take's global 0.5 s grid. */
private fun windowText(
    window: DictationTake.Window,
    available: Int,
): String {
    val (tokens, _) = windowTokens(window, available)
    return tokens.joinToString(" ") { it.removePrefix("▁") }
}

/** The words actually audible in [window], on the take's global 0.5 s grid. */
private fun windowTokens(
    window: DictationTake.Window,
    available: Int,
): Pair<Array<String>, FloatArray> {
    val end = minOf(available.toLong(), window.start + window.audio.size)
    var index = (window.start + WORD_STEP - 1) / WORD_STEP
    val tokens = ArrayList<String>()
    val timestamps = ArrayList<Float>()
    while (index * WORD_STEP < end) {
        tokens += "▁w%04d".format(index)
        timestamps += (index * WORD_STEP - window.start).toFloat() / RATE
        index++
    }
    return tokens.toTypedArray() to timestamps.toFloatArray()
}
