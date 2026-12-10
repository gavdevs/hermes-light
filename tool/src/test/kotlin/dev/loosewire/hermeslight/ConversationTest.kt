/*
 * Copyright 2026 LooseWireDev
 *
 * Tests for the pure conversation state machine; no Android or socket dependencies.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.net.ApprovalKind
import dev.loosewire.hermeslight.net.ClarifyQuestion
import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.GatewayEvent.ClarifyRequested
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationTest {
    // ── Submit ───────────────────────────────────────────────────────────

    @Test
    fun `submit clears composer and keeps running gateway driven`() {
        val sent = Conversation(composer = "hello").submit("p1", "hello", afterRowId = 7)
        assertEquals("", sent.composer)
        assertFalse(sent.running)
        assertEquals(1, sent.prompts.size)
        assertEquals(PromptStatus.PENDING, sent.prompts.single().status)
        assertFalse(sent.prompts.single().queued)
        assertEquals(7, sent.prompts.single().baselineRowId)
    }

    @Test
    fun `submit while running records a queued row`() {
        val sent = Conversation(composer = "next", running = true).submit("p2", "next")
        val prompt = sent.prompts.single()
        assertTrue(prompt.queued)
        assertEquals(PromptStatus.QUEUED, prompt.status)
        assertTrue(sent.running)
    }

    @Test
    fun `rejected submit restores composer and shows an error`() {
        val sent = Conversation().submit("p1", "first").copy(composer = "later draft")
        val rejected = sent.submitResult("p1", result = null, error = "not connected")
        assertEquals("first\nlater draft", rejected.composer)
        assertEquals(PromptStatus.FAILED, rejected.prompts.single().status)
        assertEquals("not connected", rejected.prompts.single().error)
        assertEquals("not connected", rejected.error)
    }

    @Test
    fun `result status rejection restores composer`() {
        val sent = Conversation().submit("p1", "first")
        val result =
            buildJsonObject {
                put("status", "rejected")
                put("message", "denied")
            }
        val rejected = sent.submitResult("p1", result)
        assertEquals("first", rejected.composer)
        assertEquals("denied", rejected.prompts.single().error)
        assertNull(rejected.prompts.single().rejectionCode)
    }

    @Test
    fun `session conflict restores the exact multiline text without losing the composer`() {
        val text = "  first line\n\tsecond  line\n\nlast line "
        val draft = "  current draft\nwith whitespace  "
        val sent = Conversation().submit("p1", text).copy(composer = draft)

        val conflicted =
            sent.submitResult(
                "p1",
                result = null,
                error = "Dashboard rejected prompt.submit (code 4090): open elsewhere",
                rejectionCode = SESSION_CONFLICT_CODE,
            )

        assertEquals("$text\n$draft", conflicted.composer)
        val prompt = conflicted.prompts.single()
        assertEquals(text, prompt.text)
        assertEquals(PromptStatus.FAILED, prompt.status)
        assertEquals(SESSION_CONFLICT_ERROR, prompt.error)
        assertEquals(SESSION_CONFLICT_CODE, prompt.rejectionCode)
        assertEquals(SESSION_CONFLICT_ERROR, conflicted.error)
    }

    @Test
    fun `conflict code from a rejection body is stored without touching accepted outcomes`() {
        val sent = Conversation().submit("p1", "first")
        val conflict =
            sent.submitResult(
                "p1",
                buildJsonObject {
                    put("status", "rejected")
                    put("code", SESSION_CONFLICT_CODE)
                    put("message", "open elsewhere")
                },
            )
        assertEquals(SESSION_CONFLICT_ERROR, conflict.prompts.single().error)
        assertEquals(SESSION_CONFLICT_CODE, conflict.prompts.single().rejectionCode)

        val accepted =
            Conversation()
                .submit("p2", "second")
                .submitResult(
                    "p2",
                    buildJsonObject {
                        put("status", "accepted")
                        put("code", SESSION_CONFLICT_CODE)
                    },
                    rejectionCode = SESSION_CONFLICT_CODE,
                )
        assertEquals(PromptStatus.ACCEPTED, accepted.prompts.single().status)
        assertNull(accepted.prompts.single().error)
        assertNull(accepted.prompts.single().rejectionCode)
        assertEquals("", accepted.composer)
    }

    @Test
    fun `accepted submit records admission without delivery and keeps running false`() {
        val sent = Conversation().submit("p1", "hello")
        val result =
            buildJsonObject {
                put("status", "accepted")
                put("admission_id", "adm-9")
            }
        val accepted = sent.submitResult("p1", result)
        val prompt = accepted.prompts.single()
        assertEquals(PromptStatus.ACCEPTED, prompt.status)
        assertEquals("adm-9", prompt.admissionId)
        assertFalse(accepted.running)
        assertNull(accepted.stream)
        assertEquals("", accepted.composer)
    }

    @Test
    fun `queued acceptance stays queued with an admission id`() {
        val sent = Conversation(running = true).submit("p1", "next")
        val result =
            buildJsonObject {
                put("status", "queued")
                put("admission_id", 12)
            }
        val queued = sent.submitResult("p1", result)
        assertEquals(PromptStatus.QUEUED, queued.prompts.single().status)
        assertEquals("12", queued.prompts.single().admissionId)
        assertTrue(queued.running)
    }

    @Test
    fun `late submit result does not demote a started prompt`() {
        val started =
            Conversation(
                prompts = listOf(PendingPrompt("p1", "hello", false, PromptStatus.PENDING)),
                running = true,
            ).reduce(GatewayEvent.MessageStart("t1", "s1"))
        val accepted = started.submitResult("p1", buildJsonObject { put("status", "accepted") })
        assertEquals(PromptStatus.STARTED, accepted.prompts.single().status)
    }

    @Test
    fun `unknown submit outcome does not restore or retry`() {
        val sent = Conversation().submit("p1", "hello")
        val unknown = sent.submitUnknown("p1", "receipt timeout")
        val prompt = unknown.prompts.single()
        assertEquals(PromptStatus.UNKNOWN, prompt.status)
        assertTrue(prompt.outcomeUnknown)
        assertEquals("", unknown.composer)
        assertEquals("receipt timeout", prompt.error)
    }

    @Test
    fun `cancel queued needs admission and only explicit success removes the row`() {
        val accepted =
            Conversation(running = true)
                .submit("p1", "next")
                .submitResult("p1", buildJsonObject { put("admission_id", "adm-1") })
        val prompt = accepted.prompts.single()
        assertEquals(
            buildJsonObject {
                put("session_id", "s1")
                put("admission_id", "adm-1")
            },
            prompt.cancelParams("s1"),
        )
        assertNull(prompt.cancelParams(null))
        assertNull(prompt.copy(admissionId = null).cancelParams("s1"))

        val cancelling = accepted.cancelQueued("p1")
        assertEquals(PromptStatus.CANCELLING, cancelling.prompts.single().status)
        val failed = cancelling.cancelQueuedResult("p1", "cancel refused")
        assertEquals(PromptStatus.QUEUED, failed.prompts.single().status)
        assertEquals("cancel refused", failed.prompts.single().error)
        assertTrue(cancelling.cancelQueuedResult("p1").prompts.isEmpty())

        val race =
            cancelling
                .reduce(GatewayEvent.MessageStart("turn-1", "s1"))
                .cancelQueuedResult("p1", "cancel refused late")
        assertEquals(PromptStatus.STARTED, race.prompts.single().status)
        assertNull(race.prompts.single().error)
    }

    // ── Stop ─────────────────────────────────────────────────────────────

    @Test
    fun `stop acknowledgement never fabricates done`() {
        val streaming =
            Conversation()
                .reduce(GatewayEvent.MessageStart("t1", "s1"))
                .reduce(GatewayEvent.MessageDelta("half", "s1"))
        val stopping = streaming.beginStop()
        assertTrue(stopping.stopping)
        assertTrue(stopping.running)
        assertEquals("half", stopping.stream?.text)

        val ack = stopping.stopResult()
        assertFalse(ack.stopping)
        assertNull(ack.stopError)
        assertTrue(ack.running)
        assertEquals("half", ack.stream?.text)
        assertTrue(ack.stream?.streaming == true)
    }

    @Test
    fun `stop failure is shown without ending the turn`() {
        val failed = Conversation(running = true).beginStop().stopResult("interrupt failed")
        assertFalse(failed.stopping)
        assertEquals("interrupt failed", failed.stopError)
        assertTrue(failed.running)
    }

    @Test
    fun `not running stop clears stale run state and says already finished`() {
        val finished =
            Conversation(running = true, stream = LiveReply(text = "partial"))
                .beginStop()
                .stopNotRunning()
        assertFalse(finished.running)
        assertFalse(finished.stopping)
        assertEquals(STOP_ALREADY_FINISHED, finished.stopError)
        assertFalse(finished.stream?.streaming ?: true)
        assertTrue(finished.liveRows().none { it.action == "stop" })
        assertTrue(finished.liveRows().any { it.body == STOP_ALREADY_FINISHED })
    }

    @Test
    fun `unsettled stop clears stopping and keeps the turn retryable`() {
        val still =
            Conversation(running = true)
                .beginStop()
                .stopUnsettled(STOP_SENT_STILL_RUNNING)
        assertFalse(still.stopping)
        assertTrue(still.running)
        assertEquals(STOP_SENT_STILL_RUNNING, still.stopError)
        assertEquals("stop", still.liveRows().single { it.id == "control:stop" }.action)

        val settled = still.stopUnsettled(STOP_SENT_STILL_RUNNING).stopSettled()
        assertFalse(settled.running)
        assertFalse(settled.stopping)
        assertNull(settled.stopError)
    }

    @Test
    fun `a second tap during a stop does not start another stop`() {
        val first = Conversation(running = true).beginStop()
        val second = first.beginStop()
        assertTrue(second.stopping)
        assertEquals(first.stopRevision, second.stopRevision)
        assertEquals(1L, second.stopRevision)
    }

    @Test
    fun `gateway terminal events clear a pending stop`() {
        val stopping =
            Conversation()
                .reduce(GatewayEvent.MessageStart("t", "s"))
                .beginStop()
        val done = stopping.reduce(GatewayEvent.Done("s"))
        assertFalse(done.running)
        assertFalse(done.stopping)
        assertNull(done.stopError)

        val failed = stopping.reduce(GatewayEvent.Failure("gateway error", "s"))
        assertFalse(failed.running)
        assertFalse(failed.stopping)
        assertNull(failed.stopError)

        val idle = stopping.reduce(GatewayEvent.SessionStatus("idle", false, "s"))
        assertFalse(idle.running)
        assertFalse(idle.stopping)
        assertNull(idle.stopError)

        val restarted = stopping.reduce(GatewayEvent.MessageStart("next", "s"))
        assertTrue(restarted.running)
        assertFalse(restarted.stopping)
        assertNull(restarted.stopError)
    }

    // ── Streaming ────────────────────────────────────────────────────────

    @Test
    fun `streaming folds message families and reasoning`() {
        val started = Conversation().reduce(GatewayEvent.MessageStart("t1", "s1"))
        assertTrue(started.running)
        assertEquals("", started.stream?.text)

        val streamed =
            started
                .reduce(GatewayEvent.MessageDelta("Hel", "s1"))
                .reduce(GatewayEvent.MessageDelta("lo", "s1"))
                .reduce(GatewayEvent.MessageInterim("s1", text = "Hello interim"))
                .reduce(GatewayEvent.MessageInterim("s1"))
                .reduce(GatewayEvent.ReasoningDelta("think ", "s1"))
                .reduce(GatewayEvent.ReasoningDelta("more", "s1"))
                .reduce(GatewayEvent.Tool(dev.loosewire.hermeslight.net.ToolPhase.START, "terminal", "run", "s1"))
                .reduce(GatewayEvent.Process("process.start", buildJsonObject { put("text", "indexing") }, "s1"))
        assertEquals("Hello interim", streamed.stream?.text)
        assertEquals("think more", streamed.stream?.reasoning)
        assertEquals("indexing", streamed.stream?.tool)
        assertTrue(streamed.stream?.streaming == true)

        val complete =
            streamed.reduce(
                GatewayEvent.MessageComplete("Hello final", "because", false, "s1"),
            )
        assertEquals("Hello final", complete.stream?.text)
        assertEquals("because", complete.stream?.reasoning)
        assertFalse(complete.running)
        assertFalse(complete.stream?.streaming ?: true)

        val messageDone = complete.reduce(GatewayEvent.MessageDone("s1"))
        assertFalse(messageDone.running)
        assertFalse(messageDone.stream?.streaming ?: true)
        assertEquals("Hello final", messageDone.stream.text)

        val turnDone = messageDone.reduce(GatewayEvent.Done("s1"))
        assertFalse(turnDone.running)
    }

    @Test
    fun `reasoning available and tool activity fill the live reply`() {
        val available =
            Conversation().reduce(GatewayEvent.ReasoningAvailable("full reasoning", "s1"))
        assertEquals("full reasoning", available.stream?.reasoning)

        val tool =
            Conversation().reduce(
                GatewayEvent.Tool(dev.loosewire.hermeslight.net.ToolPhase.COMPLETE, "terminal", "ok", "s1"),
            )
        assertEquals("terminal — ok", tool.stream?.tool)
    }

    @Test
    fun `gateway error shows a message and stops the caret`() {
        val failed =
            Conversation()
                .reduce(GatewayEvent.MessageStart("t1", "s1"))
                .reduce(GatewayEvent.MessageDelta("partial", "s1"))
                .reduce(GatewayEvent.Failure("boom", "s1"))
        assertEquals("boom", failed.error)
        assertFalse(failed.running)
        assertFalse(failed.stream?.streaming ?: true)
        assertEquals("partial", failed.stream.text)
    }

    @Test
    fun `unknown events are ignored`() {
        val before =
            Conversation(
                stream = LiveReply("Hello", streaming = false),
                running = true,
                streamRevision = 3,
            )
        val after = before.reduce(GatewayEvent.Unknown("future.thing", "{}"))
        assertEquals(before, after)
    }

    @Test
    fun `session status drives running and stops the caret only from false`() {
        val started = Conversation().reduce(GatewayEvent.MessageStart("t1", "s1"))
        val idle = started.reduce(GatewayEvent.SessionStatus("idle", false, "s1"))
        assertFalse(idle.running)
        assertFalse(idle.stream?.streaming ?: true)
        val live = idle.reduce(GatewayEvent.SessionStatus("working", true, "s1"))
        assertTrue(live.running)
    }

    // ── Prompt promotion ─────────────────────────────────────────────────

    @Test
    fun `message start promotes accepted original ahead of queued row`() {
        val conversation =
            Conversation(
                prompts =
                    listOf(
                        PendingPrompt("queued", "next", queued = true, status = PromptStatus.QUEUED),
                        PendingPrompt("original", "first", queued = false, status = PromptStatus.ACCEPTED),
                    ),
                running = true,
                turnId = "t0",
            )
        val started = conversation.reduce(GatewayEvent.MessageStart("t1", "s1"))
        assertEquals(PromptStatus.QUEUED, started.prompts.first { it.id == "queued" }.status)
        assertEquals(PromptStatus.STARTED, started.prompts.first { it.id == "original" }.status)

        val sameSegment = started.reduce(GatewayEvent.MessageStart("t1", "s1"))
        assertEquals(PromptStatus.STARTED, sameSegment.prompts.first { it.id == "original" }.status)
        assertEquals(PromptStatus.QUEUED, sameSegment.prompts.first { it.id == "queued" }.status)

        val newTurn = sameSegment.reduce(GatewayEvent.MessageStart("t2", "s1"))
        assertEquals(PromptStatus.STARTED, newTurn.prompts.first { it.id == "queued" }.status)
    }

    @Test
    fun `queued row is not promoted during the same running turn`() {
        val conversation =
            Conversation(
                prompts = listOf(PendingPrompt("queued", "next", true, PromptStatus.QUEUED)),
                running = true,
                turnId = "t1",
            )
        val sameTurn = conversation.reduce(GatewayEvent.MessageStart("t1", "s1"))
        assertEquals(PromptStatus.QUEUED, sameTurn.prompts.single().status)
    }

    @Test
    fun `preparing preflight row is never promoted or reconciled`() {
        val conversation =
            Conversation(
                prompts = listOf(PendingPrompt("prep", "next", false, PromptStatus.PREPARING)),
                running = true,
                turnId = "t0",
            )
        val started = conversation.reduce(GatewayEvent.MessageStart("t1", "s1"))
        assertEquals(PromptStatus.PREPARING, started.prompts.single().status)

        val reconciled =
            started.reconcile(
                listOf(user(Int.MAX_VALUE, "next")),
            )
        assertEquals(PromptStatus.PREPARING, reconciled.prompts.single().status)
    }

    // ── Reconcile ────────────────────────────────────────────────────────

    @Test
    fun `reconcile prunes started and accepted rows only with newer REST evidence`() {
        val conversation =
            Conversation(
                prompts =
                    listOf(
                        PendingPrompt("started", "hello", false, PromptStatus.STARTED, baselineRowId = 10),
                        PendingPrompt("accepted", "next", false, PromptStatus.ACCEPTED, baselineRowId = 10),
                    ),
            )
        val old = conversation.reconcile(listOf(user(10, "hello"), user(10, "next")))
        assertEquals(2, old.prompts.size)

        val fresh = conversation.reconcile(listOf(user(11, "next")))
        assertEquals(listOf("started"), fresh.prompts.map { it.id })
    }

    @Test
    fun `reconcile consumes distinct rows for repeated identical text`() {
        val conversation =
            Conversation(
                prompts =
                    listOf(
                        PendingPrompt("one", "same", false, PromptStatus.ACCEPTED, baselineRowId = 0),
                        PendingPrompt("two", "same", false, PromptStatus.ACCEPTED, baselineRowId = 0),
                    ),
            )
        val oneRow = conversation.reconcile(listOf(user(1, "same")))
        assertEquals(listOf("two"), oneRow.prompts.map { it.id })
        val twoRows = conversation.reconcile(listOf(user(1, "same"), user(2, "same")))
        assertTrue(twoRows.prompts.isEmpty())
    }

    @Test
    fun `reconcile keeps queued rows without a durable baseline`() {
        val queued =
            Conversation(
                prompts = listOf(PendingPrompt("q", "next", true, PromptStatus.QUEUED)),
                running = true,
            )
        val reconciled = queued.reconcile(listOf(user(1, "next")))
        assertEquals(1, reconciled.prompts.size)
    }

    // ── Failed prompt dismissal ──────────────────────────────────────────

    @Test
    fun `delete removes a failed proven-never-started row and survives reconcile`() {
        val failed =
            Conversation(
                prompts =
                    listOf(
                        PendingPrompt("failed", "hello", true, PromptStatus.FAILED, error = QUEUED_START_FAILURE),
                        PendingPrompt("live", "next", false, PromptStatus.ACCEPTED, baselineRowId = 10),
                    ),
            )
        val deleted = failed.deleteFailedPrompt("failed")
        assertEquals(listOf("live"), deleted.prompts.map { it.id })

        // A deleted row cannot be resurrected by REST reconcile: it no longer exists to match.
        // (The live accepted row still matches newer evidence and prunes, as before.)
        val reconciled = deleted.reconcile(listOf(user(11, "next")))
        assertTrue(reconciled.prompts.isEmpty())
        assertTrue(reconciled.prompts.none { it.id == "failed" })
    }

    @Test
    fun `delete refuses unknown live and conflict rows`() {
        val unknown = Conversation(prompts = listOf(PendingPrompt("u", "next", false, PromptStatus.UNKNOWN, outcomeUnknown = true)))
        assertEquals(unknown, unknown.deleteFailedPrompt("u"))

        val started = Conversation(prompts = listOf(PendingPrompt("s", "next", false, PromptStatus.STARTED)))
        assertEquals(started, started.deleteFailedPrompt("s"))

        val conflict =
            Conversation(
                prompts =
                    listOf(PendingPrompt("c", "next", false, PromptStatus.FAILED, rejectionCode = SESSION_CONFLICT_CODE)),
            )
        assertEquals(conflict, conflict.deleteFailedPrompt("c"))

        // Deleting an absent id leaves every row untouched.
        val failed = Conversation(prompts = listOf(PendingPrompt("f", "next", false, PromptStatus.FAILED)))
        assertEquals(failed, failed.deleteFailedPrompt("absent"))
    }

    @Test
    fun `reconcile prunes queued and unknown only with newer rows`() {
        val conversation =
            Conversation(
                prompts =
                    listOf(
                        PendingPrompt("q", "next", true, PromptStatus.QUEUED, baselineRowId = 5),
                        PendingPrompt("u", "later", false, PromptStatus.UNKNOWN, baselineRowId = 5),
                    ),
            )
        val older = conversation.reconcile(listOf(user(5, "next"), user(5, "later")))
        assertEquals(2, older.prompts.size)
        val fresh = conversation.reconcile(listOf(user(6, "next"), user(6, "later")))
        assertTrue(fresh.prompts.isEmpty())
    }

    @Test
    fun `negative synthetic baseline never proves delivery`() {
        val conversation =
            Conversation(
                prompts =
                    listOf(
                        PendingPrompt("q", "next", true, PromptStatus.QUEUED, baselineRowId = -3),
                    ),
            )
        val reconciled = conversation.reconcile(listOf(user(9, "next")))
        assertEquals(1, reconciled.prompts.size)
    }

    @Test
    fun `reconcile keeps a live stream and clears a finished one`() {
        val live =
            Conversation(
                running = true,
                stream = LiveReply("partial", streaming = true),
                streamRevision = 4,
            )
        val kept = live.reconcile(emptyList(), expectedStreamRevision = 4)
        assertEquals("partial", kept.stream?.text)

        val finished = live.copy(stream = LiveReply("final", streaming = false))
        val cleared = finished.reconcile(emptyList(), expectedStreamRevision = 4)
        assertNull(cleared.stream)
        assertEquals(5, cleared.streamRevision)
    }

    @Test
    fun `reconcile revision guard keeps a newer stream`() {
        val conversation =
            Conversation(
                running = false,
                stream = LiveReply("final", streaming = false),
                streamRevision = 5,
            )
        val newer = conversation.reconcile(emptyList(), expectedStreamRevision = 4)
        assertEquals("final", newer.stream?.text)
        assertEquals(5, newer.streamRevision)
    }

    // ── Approvals ────────────────────────────────────────────────────────

    @Test
    fun `approval choices expose only once deny and permitted always`() {
        val legacy = ApprovalDecision(approval(choices = listOf("once", "session", "deny")))
        assertEquals(listOf("once", "deny"), legacy.allowedChoices())

        val permitted =
            ApprovalDecision(
                approval(choices = listOf("once", "session", "always", "deny"), allowAll = true),
            )
        assertEquals(listOf("once", "deny", "always"), permitted.allowedChoices())

        val refused = ApprovalDecision(approval(choices = listOf("once", "always", "deny")))
        assertEquals(listOf("once", "deny"), refused.allowedChoices())
    }

    @Test
    fun `approval respond params always gate all and permission`() {
        val permitted =
            ApprovalDecision(
                approval(
                    requestId = "req-1",
                    choices = listOf("once", "always", "deny"),
                    allowAll = true,
                    promptId = "p-1",
                    executionGeneration = 4,
                ),
            )
        val always = permitted.respondParams("always")
        assertNotNull(always)
        assertEquals("s1", always["session_id"]?.jsonPrimitive?.content)
        assertEquals("always", always["choice"]?.jsonPrimitive?.content)
        // The authority dispatcher refuses any key outside the canonical contract with 4001.
        assertFalse("request_id" in always)
        assertFalse("all" in always)

        assertNull(permitted.respondParams("always", all = true))
        assertNull(permitted.respondParams("session"))
        assertNull(permitted.respondParams("once", sessionId = null))
        assertNull(permitted.copy(status = DecisionStatus.SENDING).respondParams("once"))
        assertNull(permitted.copy(status = DecisionStatus.SETTLED).respondParams("deny"))
    }

    @Test
    fun `approval respond carries exactly the canonical fence keys`() {
        val decision = ApprovalDecision(approval(promptId = "p-1", executionGeneration = 4))
        val params = decision.respondParams("once")
        assertNotNull(params)
        assertEquals(setOf("session_id", "execution_generation", "prompt_id", "choice"), params.keys)
        assertEquals("4", params["execution_generation"]?.jsonPrimitive?.content)
        assertEquals("p-1", params["prompt_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun `approval without permission cannot respond always or invent an id`() {
        val decision =
            ApprovalDecision(
                approval(
                    requestId = null,
                    choices = listOf("once", "deny"),
                    promptId = "p-1",
                    executionGeneration = 4,
                ),
            )
        assertNull(decision.respondParams("always"))
        val params = decision.respondParams("deny")
        assertNotNull(params)
        assertNull(params["request_id"])
        assertFalse("all" in params)

        // A decision holding no fences cannot be answered at all: the authority refuses a
        // fence-less frame, so the press must not send one.
        assertNull(ApprovalDecision(approval(requestId = "a1", choices = listOf("once", "deny"))).respondParams("once"))

        val placeholder = ApprovalDecision(approval(choices = emptyList()))
        assertTrue(placeholder.allowedChoices().isEmpty())
        assertNull(placeholder.respondParams("once"))

        val noContext =
            ApprovalDecision(
                approval(choices = listOf("once", "deny")).copy(
                    command = null,
                    description = null,
                    label = null,
                ),
            )
        assertTrue(noContext.allowedChoices().isEmpty())
        assertNull(noContext.respondParams("once"))
    }

    @Test
    fun `a sparse replay keeps the approval fences it omits`() {
        val fenced =
            approval(
                requestId = "a1",
                choices = listOf("once", "deny"),
                promptId = "p-1",
                executionGeneration = 4,
            )
        val sparse = approval(requestId = "a1", choices = listOf("once", "deny"))

        val once = Conversation().reduce(fenced)
        val replayed = once.reduce(sparse)
        val decision = replayed.approvals.single()
        assertEquals("p-1", decision.request.promptId)
        assertEquals(4, decision.request.executionGeneration)
        assertNotNull(decision.respondParams("once"))

        // A lower generation never replaces a newer prompt, and the newer one still answers.
        val newer = once.reduce(fenced.copy(executionGeneration = 6, promptId = "p-2"))
        val rolled = newer.reduce(sparse.copy(executionGeneration = 3))
        val rolledDecision = rolled.approvals.single()
        assertEquals(6, rolledDecision.request.executionGeneration)
        assertEquals("p-2", rolledDecision.request.promptId)
    }

    @Test
    fun `approval sending needs explicit settlement and cancellation expires`() {
        val conversation = Conversation().reduce(approval())
        val sending = conversation.markApprovalSending("a1", "once")
        assertEquals(DecisionStatus.SENDING, sending.approvals.single().status)
        assertEquals("once", sending.approvals.single().choice)
        assertEquals(
            DecisionStatus.SENDING,
            sending
                .markApprovalSending("a1", "once")
                .approvals
                .single()
                .status,
        )

        val failed = sending.markApprovalError("a1", "socket gone")
        assertEquals(DecisionStatus.PENDING, failed.approvals.single().status)
        assertEquals("socket gone", failed.approvals.single().error)

        val acknowledged = sending.reduce(GatewayEvent.ApprovalReceived("a1", "s1"))
        assertEquals(DecisionStatus.SENDING, acknowledged.approvals.single().status)
        assertTrue(acknowledged.approvals.single().acknowledged)

        val settled = acknowledged.settleApprovalResponse("a1")
        assertEquals(DecisionStatus.SETTLED, settled.approvals.single().status)

        val expired =
            sending.reduce(
                GatewayEvent.ApprovalCancelled(
                    sessionId = "s1",
                    reason = "interrupted",
                    requestIds = listOf("a1"),
                ),
            )
        assertEquals(DecisionStatus.EXPIRED, expired.approvals.single().status)
    }

    @Test
    fun `replayed approval request refreshes the payload in place`() {
        val pending = Conversation().reduce(approval())
        val refreshed = pending.reduce(approval().copy(command = "ls -la", description = "list all"))
        assertEquals(1, refreshed.approvals.size)
        assertEquals(DecisionStatus.PENDING, refreshed.approvals.single().status)
        val refreshedRequest = refreshed.approvals.single().request
        assertEquals("ls -la", refreshedRequest.command)
        assertEquals("list all", refreshedRequest.description)

        val sending = refreshed.markApprovalSending("a1", "once")
        val acknowledged = sending.reduce(GatewayEvent.ApprovalReceived("a1", "s1"))
        val replay =
            acknowledged.reduce(
                approval().copy(command = "ls -lh", description = "list longer", risk = "high"),
            )
        assertEquals(1, replay.approvals.size)
        val decision = replay.approvals.single()
        assertEquals(DecisionStatus.SENDING, decision.status)
        assertEquals("once", decision.choice)
        assertTrue(decision.acknowledged)
        assertEquals("ls -lh", decision.request.command)
        assertEquals("high", decision.request.risk)
    }

    @Test
    fun `approval cancelled without ids expires every live approval`() {
        val conversation =
            Conversation()
                .reduce(approval())
                .reduce(
                    GatewayEvent.ApprovalCancelled(sessionId = "s1", reason = "teardown"),
                )
        assertEquals(DecisionStatus.EXPIRED, conversation.approvals.single().status)
    }

    @Test
    fun `replayed approval request does not resurrect a settled or expired one`() {
        val conversation = Conversation().reduce(approval())
        val settled = conversation.settleApprovalResponse("a1")
        val settledReplay = settled.reduce(approval().copy(command = "rm -rf", description = "reopened"))
        assertEquals(1, settledReplay.approvals.size)
        assertEquals(DecisionStatus.SETTLED, settledReplay.approvals.single().status)
        val settledRequest = settledReplay.approvals.single().request
        assertEquals("ls", settledRequest.command)

        val expired =
            conversation.reduce(
                GatewayEvent.ApprovalCancelled(sessionId = "s1", reason = "teardown"),
            )
        val expiredReplay = expired.reduce(approval().copy(command = "rm -rf", description = "reopened"))
        assertEquals(1, expiredReplay.approvals.size)
        assertEquals(DecisionStatus.EXPIRED, expiredReplay.approvals.single().status)
        val expiredRequest = expiredReplay.approvals.single().request
        assertEquals("ls", expiredRequest.command)
    }

    @Test
    fun `canonical approval keeps its fences and sends no legacy keys`() {
        val decision =
            ApprovalDecision(
                approval(
                    requestId = "legacy-1",
                    choices = listOf("once", "deny"),
                    promptId = "prompt-1",
                    executionGeneration = 4,
                ),
            )
        val params = decision.respondParams("deny")
        assertNotNull(params)
        assertEquals(
            setOf("session_id", "execution_generation", "prompt_id", "choice"),
            params.keys,
        )
        assertEquals("s1", params["session_id"]?.jsonPrimitive?.content)
        assertEquals("4", params["execution_generation"]?.jsonPrimitive?.content)
        assertEquals("prompt-1", params["prompt_id"]?.jsonPrimitive?.content)
        assertEquals("deny", params["choice"]?.jsonPrimitive?.content)
        assertNull(decision.respondParams("deny", all = true))

        val withoutRequestId =
            ApprovalDecision(
                approval(
                    requestId = null,
                    choices = listOf("once", "deny"),
                    promptId = "prompt-1",
                    executionGeneration = 4,
                ),
            )
        val fenced = withoutRequestId.respondParams("once")
        assertNotNull(fenced)
        assertEquals(
            setOf("session_id", "execution_generation", "prompt_id", "choice"),
            fenced.keys,
        )
        assertNull(fenced["request_id"])
    }

    // ── Clarify ──────────────────────────────────────────────────────────

    @Test
    fun `legacy single clarify without canonical fences is read only`() {
        val decision = ClarifyDecision(legacyClarify())
        assertTrue(decision.responseCalls(answers = mapOf("q1" to "A")).isEmpty())
    }

    @Test
    fun `legacy batch clarify without canonical fences is read only`() {
        val request =
            ClarifyRequested(
                clarifyId = "c1",
                questionId = "q1",
                text = "Two",
                options = emptyList(),
                multiSelect = false,
                questions =
                    listOf(
                        ClarifyQuestion("q1", "First?", listOf("A", "B"), multiSelect = false),
                        ClarifyQuestion("q2", "Second?", listOf("C", "D"), multiSelect = true),
                    ),
                sessionId = "s1",
            )
        assertTrue(
            ClarifyDecision(request = request)
                .responseCalls(answers = mapOf("q1" to "A", "q2" to "C, D"))
                .isEmpty(),
        )
    }

    @Test
    fun `canonical single clarify carries its fences without a request id`() {
        val request =
            legacyClarify().copy(
                promptId = "prompt-1",
                executionGeneration = 7,
            )
        val decision = ClarifyDecision(request = request)
        val call = decision.responseCalls(answers = mapOf("q1" to "A")).single()
        assertEquals("clarify.respond", call.method)
        assertEquals(
            setOf("session_id", "execution_generation", "prompt_id", "answer"),
            call.params.keys,
        )
        assertEquals("7", call.params["execution_generation"]?.jsonPrimitive?.content)
        assertEquals("prompt-1", call.params["prompt_id"]?.jsonPrimitive?.content)
        assertNull(call.params["request_id"])
        assertEquals("A", call.params["answer"]?.jsonPrimitive?.content)
    }

    @Test
    fun `canonical single clarify never falls back to the clarify id`() {
        val request =
            legacyClarify().copy(
                clarifyId = "request-id",
                promptId = null,
                executionGeneration = 7,
            )
        assertTrue(
            ClarifyDecision(request = request)
                .responseCalls(answers = mapOf("q1" to "A"))
                .isEmpty(),
        )
    }

    @Test
    fun `canonical clarify without an execution generation is read only`() {
        val request = legacyClarify().copy(promptId = "prompt-1", executionGeneration = null)
        assertTrue(
            ClarifyDecision(request = request)
                .responseCalls(answers = mapOf("q1" to "A"))
                .isEmpty(),
        )
    }

    @Test
    fun `canonical batch clarify sends one respond joining unanswered answers in order`() {
        val request =
            ClarifyRequested(
                clarifyId = "c1",
                questionId = "q1",
                text = "Two",
                options = emptyList(),
                multiSelect = false,
                questions =
                    listOf(
                        ClarifyQuestion("q1", "First?", listOf("A", "B"), multiSelect = false),
                        ClarifyQuestion("q2", "Second?", listOf("C", "D"), multiSelect = true),
                        ClarifyQuestion("q3", "Third?", emptyList(), multiSelect = false),
                    ),
                sessionId = "s1",
                promptId = "prompt-1",
                executionGeneration = 7,
                lockedAnswers = mapOf("q1" to "A"),
            )
        val calls =
            ClarifyDecision(request = request)
                .responseCalls(answers = mapOf("q1" to "A", "q2" to "C, D", "q3" to "typed"))
        assertEquals(1, calls.size)
        val call = calls.single()
        assertEquals("clarify.respond", call.method)
        assertEquals(
            setOf("session_id", "execution_generation", "prompt_id", "answer"),
            call.params.keys,
        )
        assertEquals("C, D; typed", call.params["answer"]?.jsonPrimitive?.content)
    }

    @Test
    fun `clarify selection supports single and multi without sending`() {
        val request =
            ClarifyRequested(
                clarifyId = "c1",
                questionId = "q1",
                text = "Pick",
                options = emptyList(),
                multiSelect = false,
                questions =
                    listOf(
                        ClarifyQuestion("q1", "Single?", listOf("A", "B"), multiSelect = false),
                        ClarifyQuestion("q2", "Multi?", listOf("C", "D"), multiSelect = true),
                    ),
                sessionId = "s1",
            )
        val decision =
            ClarifyDecision(request = request)
                .toggleChoice("q1", "A")
                .toggleChoice("q1", "B")
                .toggleChoice("q2", "D")
                .toggleChoice("q2", "C")
                .withAnswer("q2", "custom")
        assertEquals("B", decision.answerFor("q1"))
        assertEquals("C, D, custom", decision.answerFor("q2"))
        assertEquals(DecisionStatus.PENDING, decision.status)
    }

    @Test
    fun `clarify never resends locked or settled answers`() {
        val locked =
            ClarifyDecision(
                request =
                    legacyClarify().copy(
                        promptId = "prompt-1",
                        executionGeneration = 7,
                        lockedAnswers = mapOf("q1" to "A"),
                    ),
            )
        assertNull(locked.answerFor("q1"))
        assertTrue(locked.responseCalls(answers = mapOf("q1" to "A")).isEmpty())

        val settled = ClarifyDecision(request = legacyClarify()).copy(status = DecisionStatus.SETTLED)
        assertTrue(settled.responseCalls(answers = mapOf("q1" to "A")).isEmpty())
    }

    @Test
    fun `secure clarify never stores a typed answer and excludes it from the model`() {
        val request =
            legacyClarify().copy(
                promptId = "prompt-1",
                executionGeneration = 7,
                secure = true,
                text = "Password?",
            )
        val decision = ClarifyDecision(request = request).withAnswer("q1", "hunter2")
        assertTrue(decision.freeText.isEmpty())
        assertNull(decision.answerFor("q1"))
        assertTrue(decision.answerMap().isEmpty())
        val call = decision.responseCalls(answers = mapOf("q1" to "hunter2")).single()
        assertEquals("hunter2", call.params["answer"]?.jsonPrimitive?.content)
    }

    @Test
    fun `secure locked answers are masked in reduced state`() {
        val request =
            legacyClarify().copy(
                promptId = "prompt-1",
                executionGeneration = 7,
                secure = true,
                lockedAnswers = mapOf("q1" to "hunter2"),
            )
        val decision = Conversation().reduce(request).clarifications.single()
        assertEquals(mapOf("q1" to "•••• sent"), decision.lockedAnswers)
        assertEquals(mapOf("q1" to "•••• sent"), decision.request.lockedAnswers)
        assertEquals(DecisionStatus.SETTLED, decision.status)
    }

    @Test
    fun `clarify send failure restores pending and expire stops input`() {
        val conversation = Conversation().reduce(legacyClarify())
        val sending = conversation.markClarifySending("c1")
        assertEquals(DecisionStatus.SENDING, sending.clarifications.single().status)
        val failed = sending.markClarifyError("c1", "socket gone")
        assertEquals(DecisionStatus.PENDING, failed.clarifications.single().status)
        assertEquals("socket gone", failed.clarifications.single().error)

        val expired = failed.reduce(GatewayEvent.ClarifyExpired("c1", false, "s1"))
        assertEquals(DecisionStatus.EXPIRED, expired.clarifications.single().status)
        val replay =
            expired.reduce(legacyClarify())
        assertEquals(DecisionStatus.EXPIRED, replay.clarifications.single().status)

        val settled = failed.reduce(GatewayEvent.ClarifyExpired("c1", true, "s1"))
        assertEquals(DecisionStatus.SETTLED, settled.clarifications.single().status)
    }

    @Test
    fun `clarify replay merges locked answers and resets only for a new generation`() {
        val request =
            legacyClarify().copy(
                questions =
                    listOf(
                        ClarifyQuestion("q1", "First?", listOf("A", "B"), false),
                        ClarifyQuestion("q2", "Second?", listOf("A", "B"), false),
                    ),
            )
        val first = Conversation().reduce(request)
        val selected =
            first.copy(
                clarifications =
                    first.clarifications.map { it.toggleChoice("q1", "A") },
            )
        val replay =
            selected.reduce(
                request.copy(lockedAnswers = mapOf("q1" to "server")),
            )
        assertEquals(listOf("A"), replay.clarifications.single().selectedChoices["q1"])
        assertEquals("server", replay.clarifications.single().lockedAnswers["q1"])

        val nextGeneration =
            replay.reduce(
                request.copy(
                    promptId = "prompt-2",
                    executionGeneration = 2,
                    lockedAnswers = mapOf("q1" to "fresh"),
                ),
            )
        assertTrue(
            nextGeneration.clarifications
                .single()
                .selectedChoices
                .isEmpty(),
        )
        assertEquals("fresh", nextGeneration.clarifications.single().lockedAnswers["q1"])
        assertEquals(DecisionStatus.PENDING, nextGeneration.clarifications.single().status)
    }

    @Test
    fun `clarify replay refreshes the payload and ignores a stale generation`() {
        val request =
            legacyClarify().copy(
                promptId = "prompt-2",
                executionGeneration = 3,
                lockedAnswers = mapOf("q1" to "server"),
                questions =
                    listOf(
                        ClarifyQuestion("q1", "First?", listOf("A", "B"), false),
                        ClarifyQuestion("q2", "Second?", listOf("A", "B"), false),
                    ),
            )
        val first = Conversation().reduce(request)
        val selected =
            first.copy(
                clarifications =
                    first.clarifications.map { it.toggleChoice("q2", "B") },
            )
        val refreshed = selected.reduce(request.copy(text = "Pick again", questionId = "q1"))
        assertEquals(1, refreshed.clarifications.size)
        val refreshedDecision = refreshed.clarifications.single()
        assertEquals("Pick again", refreshedDecision.request.text)
        assertEquals(listOf("B"), refreshedDecision.selectedChoices["q2"])
        assertEquals(3, refreshed.clarifications.single().executionGeneration)
        assertEquals("server", refreshed.clarifications.single().lockedAnswers["q1"])

        val stale =
            refreshed.reduce(
                request.copy(
                    executionGeneration = 2,
                    text = "stale",
                    lockedAnswers = mapOf("q1" to "old"),
                ),
            )
        assertEquals(1, stale.clarifications.size)
        val staleDecision = stale.clarifications.single()
        assertEquals("Pick again", staleDecision.request.text)
        assertEquals(listOf("B"), staleDecision.selectedChoices["q2"])
        assertEquals("server", staleDecision.lockedAnswers["q1"])
        assertEquals(3, stale.clarifications.single().executionGeneration)
    }

    @Test
    fun `clarify replay without a generation refreshes the live decision`() {
        val canonical =
            legacyClarify().copy(
                promptId = "prompt-2",
                executionGeneration = 3,
            )
        val selected =
            Conversation()
                .reduce(canonical)
                .let { conversation ->
                    conversation.copy(
                        clarifications =
                            conversation.clarifications.map { it.toggleChoice("q1", "A") },
                    )
                }
        val replay = selected.reduce(legacyClarify().copy(text = "Pick again"))
        assertEquals(1, replay.clarifications.size)
        val replayRequest = replay.clarifications.single().request
        assertEquals("Pick again", replayRequest.text)
        assertEquals(listOf("A"), replay.clarifications.single().selectedChoices["q1"])
        assertEquals(3, replay.clarifications.single().executionGeneration)

        // The canonical fence survives a sparse replay, so the reply stays canonical.
        val call =
            replay.clarifications
                .single()
                .responseCalls(answers = mapOf("q1" to "A"))
                .single()
        assertEquals("clarify.respond", call.method)
        assertEquals(
            setOf("session_id", "execution_generation", "prompt_id", "answer"),
            call.params.keys,
        )
        assertEquals("3", call.params["execution_generation"]?.jsonPrimitive?.content)
        assertEquals("prompt-2", call.params["prompt_id"]?.jsonPrimitive?.content)
        assertNull(call.params["request_id"])
    }

    @Test
    fun `placeholder clarify has no invented choices`() {
        val placeholder =
            ClarifyRequested(
                clarifyId = "c2",
                questionId = null,
                text = "Waiting",
                options = emptyList(),
                multiSelect = false,
                questions = emptyList(),
                sessionId = "s1",
            )
        val decision = ClarifyDecision(request = placeholder)
        assertEquals(1, decision.questions().size)
        assertTrue(
            decision
                .questions()
                .single()
                .choices
                .isEmpty(),
        )
        assertTrue(decision.responseCalls().isEmpty())
    }

    private fun legacyClarify(): GatewayEvent.ClarifyRequested =
        GatewayEvent.ClarifyRequested(
            clarifyId = "c1",
            questionId = "q1",
            text = "Pick one",
            options = listOf("A", "B"),
            multiSelect = false,
            questions = emptyList(),
            sessionId = "s1",
        )

    private fun approval(
        requestId: String? = "a1",
        choices: List<String> = listOf("once", "deny"),
        allowAll: Boolean = false,
        promptId: String? = null,
        executionGeneration: Int? = null,
    ): GatewayEvent.ApprovalRequested =
        GatewayEvent.ApprovalRequested(
            requestId = requestId,
            kind = ApprovalKind.COMMAND,
            command = "ls",
            description = "list",
            path = null,
            host = null,
            label = null,
            risk = null,
            choices = choices,
            sessionId = "s1",
            allowAll = allowAll,
            executionGeneration = executionGeneration,
            promptId = promptId,
        )

    private fun user(
        rowId: Int,
        text: String,
    ): TranscriptMessage =
        TranscriptMessage(
            rowId = rowId,
            role = "user",
            text = text,
            reasoning = null,
            type = null,
            toolCallId = null,
            timestampEpochMs = null,
            displayKind = null,
        )
}
