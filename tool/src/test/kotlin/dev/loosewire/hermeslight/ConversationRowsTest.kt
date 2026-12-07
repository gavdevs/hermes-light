package dev.loosewire.hermeslight

import androidx.compose.foundation.lazy.LazyListState
import dev.loosewire.hermeslight.net.ApprovalKind
import dev.loosewire.hermeslight.net.ClarifyQuestion
import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.GatewayEventParser
import dev.loosewire.hermeslight.net.ParsedFrame
import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.ui.ThreadMessageKind
import dev.loosewire.hermeslight.ui.ThreadMessageUi
import dev.loosewire.hermeslight.ui.common.ThreadReader
import dev.loosewire.hermeslight.ui.common.threadRestoreTarget
import dev.loosewire.hermeslight.ui.readerRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationRowsTest {
    private fun approval(
        choices: List<String>,
        toolName: String? = null,
        label: String? = null,
        description: String? = null,
        host: String? = null,
        path: String? = null,
        risk: String? = null,
        allowAll: Boolean = false,
    ) = GatewayEvent.ApprovalRequested(
        requestId = "request:with:colons",
        kind = if (host != null) ApprovalKind.NETWORK else ApprovalKind.COMMAND,
        command = "write report",
        description = description,
        path = path,
        host = host,
        label = label,
        risk = risk,
        choices = choices,
        sessionId = "a",
        allowAll = allowAll,
        toolName = toolName,
    )

    @Test
    fun `approval keeps one request message through sending acknowledgement and settlement`() {
        val conversation = Conversation().reduce(approval(listOf("once", "deny")))
        val message = conversation.liveRows().single()
        assertEquals(listOf("Yes", "No"), message.actions.map { it.label })
        assertEquals("approval:request:with:colons:once", message.actions.first().action)
        val sending = conversation.markApprovalSending("request:with:colons", "once")
        assertTrue(
            sending
                .liveRows()
                .single()
                .actions
                .isEmpty(),
        )
        assertEquals("sending…", sending.liveRows().single().body)
        val acknowledged = sending.reduce(GatewayEvent.ApprovalReceived("request:with:colons", "a"))
        val acknowledgedMessage = acknowledged.liveRows().single()
        assertEquals("acknowledged — awaiting gateway", acknowledgedMessage.body)
        assertTrue(acknowledgedMessage.actions.isEmpty())
        assertNull(acknowledged.liveRows().blockingDecisionFocusId())
        val settled = acknowledged.settleApprovalResponse("request:with:colons").liveRows().single()
        assertEquals(message.id, settled.id)
        assertEquals("approval settled — Yes", settled.body)
        assertTrue(settled.actions.isEmpty())
        val expired =
            acknowledged.reduce(
                GatewayEvent.ApprovalCancelled("a", requestIds = listOf("request:with:colons")),
            )
        assertEquals("expired — answer on desktop", expired.liveRows().single().body)
    }

    @Test
    fun `approval rows pair the question with the requesting tool and permitted choices`() {
        val allowed =
            Conversation()
                .reduce(
                    approval(
                        listOf("once", "session", "always", "deny"),
                        toolName = "terminal",
                        label = "Run formatter?",
                        path = "/work",
                        risk = "writes files",
                        allowAll = true,
                    ),
                ).liveRows()
                .single()
        assertEquals("Run formatter?", allowed.body)
        assertEquals("tool: terminal · path: /work · command: write report · risk: writes files", allowed.origin)
        assertEquals(listOf("Yes", "No", "Always"), allowed.actions.map { it.label })

        val unpermitted =
            Conversation()
                .reduce(
                    approval(
                        listOf("once", "always", "deny"),
                        toolName = "terminal",
                        host = "example.com",
                    ),
                ).liveRows()
                .single()
        assertEquals(listOf("Yes", "No"), unpermitted.actions.map { it.label })
        assertTrue(unpermitted.origin.orEmpty().contains("site: example.com"))
    }

    @Test
    fun `clarify request and replay produce one message with every option action`() {
        val request = clarifyRequest()
        val state = reduceGatewayEvent(reduceGatewayEvent(AppState(selectedSession = "a"), request), request)
        val message = state.threadUi().messages.single()
        assertEquals("clarify:c1", message.id)
        assertEquals("Which?", message.body)
        assertEquals(listOf("Alpha", "Beta", "Gamma"), message.actions.map { it.label })
        assertEquals(
            listOf("clarify:c1:q1:0", "clarify:c1:q1:1", "clarify:c1:q1:2"),
            message.actions.map { it.action },
        )
        assertEquals("tool: clarify · site: example.com", message.origin)
        val refreshed = reduceGatewayEvent(state, request.copy(options = listOf("Delta", "Epsilon")))
        assertEquals(
            listOf("Delta", "Epsilon"),
            refreshed
                .threadUi()
                .messages
                .single()
                .actions
                .map { it.label },
        )
    }

    @Test
    fun `late clarify arrival takes wheel selection and click answers the focused option`() {
        var conversation = Conversation()
        val earlier = ThreadMessageUi("earlier", ThreadMessageKind.Assistant, body = "previous reply")
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = listOf(earlier)
        reader.focusOn(earlier.id)
        var action: String? = null
        reader.onAction = { action = it }
        conversation = conversation.reduce(clarifyRequest())
        val messages = listOf(earlier) + conversation.liveRows()
        val target = messages.blockingDecisionFocusId()!!
        reader.messages = messages.readerRows()
        assertEquals(1, reader.focusDecision(target))
        assertEquals("Alpha", reader.focusedMessage()?.body)
        assertNull(action) // Arrival and focus never auto-answer.
        assertTrue(reader.activate())
        assertEquals("clarify:c1:q1:0", action)
        val selected = conversation.clarifications.single().toggleChoice("q1", reader.focusedMessage()!!.body)
        val call = selected.responseCalls().single()
        assertEquals("clarify.respond", call.method)
        assertEquals("p1", call.params["prompt_id"]?.toString()?.trim('"'))
        assertEquals("Alpha", call.params["answer"]?.toString()?.trim('"'))
        val sending = conversation.copy(clarifications = listOf(selected)).markClarifySending("c1")
        reader.messages = sending.liveRows().readerRows()
        assertNull(reader.focusDecision(target))
        assertEquals("sending…", reader.focusedMessage()?.body)
        assertNull(sending.liveRows().blockingDecisionFocusId())
        val settled = sending.reduce(GatewayEvent.ClarifyExpired("c1", true, "a")).liveRows().single()
        assertEquals("clarification settled — Alpha", settled.body)
        assertTrue(settled.actions.isEmpty())
    }

    @Test
    fun `legacy clarify without canonical fences is read only and offers no focus`() {
        val request =
            GatewayEvent.ClarifyRequested(
                clarifyId = "q",
                questionId = "q1",
                text = "Which?",
                options = listOf("A", "B"),
                multiSelect = false,
                questions = emptyList(),
                sessionId = "a",
            )
        val rows = Conversation().reduce(request).liveRows()
        assertTrue(rows.single().actions.isEmpty())
        assertTrue(rows.single().body.contains("answer on desktop"))
        assertNull(rows.blockingDecisionFocusId())
    }

    @Test
    fun `clarify renders every question in order with chosen labels and one done action`() {
        val request =
            GatewayEvent.ClarifyRequested(
                clarifyId = "c1",
                questionId = "q1",
                text = "Three",
                options = emptyList(),
                multiSelect = false,
                questions =
                    listOf(
                        ClarifyQuestion("q1", "First?", listOf("A", "B"), multiSelect = false),
                        ClarifyQuestion("q2", "Second?", listOf("C", "D"), multiSelect = true),
                        ClarifyQuestion("q3", "Third?", emptyList(), multiSelect = false),
                    ),
                sessionId = "a",
                promptId = "p1",
                executionGeneration = 1,
            )
        val decision =
            ClarifyDecision(request = request)
                .toggleChoice("q1", "B")
                .toggleChoice("q2", "C")
        val message = Conversation(clarifications = listOf(decision)).liveRows().single()
        assertTrue(message.body.startsWith("First?"))
        assertTrue(message.body.contains("B"))
        assertEquals(
            listOf("A", "selected — B", "Second? — C", "selected — C", "D", "Third?", "type answer", "done"),
            message.actions.map { it.label },
        )
        assertEquals(
            listOf("clarify:c1:q1:0", "clarify:c1:q1:1", null, "clarify:c1:q2:0", "clarify:c1:q2:1", null, "clarify:c1:q3:type", null),
            message.actions.map { it.action },
        )

        val ready =
            Conversation(clarifications = listOf(decision.withAnswer("q3", "custom")))
                .liveRows()
                .single()
        assertEquals("clarify:c1:send", ready.actions.last().action)
        assertEquals("done", ready.actions.last().label)
    }

    @Test
    fun `secure clarify offers enter and cancel without rendering the value`() {
        val request =
            GatewayEvent.ClarifyRequested(
                clarifyId = "c1",
                questionId = "q1",
                text = "Password?",
                options = emptyList(),
                multiSelect = false,
                questions = listOf(ClarifyQuestion("q1", "Password?", emptyList(), multiSelect = false, secure = true)),
                sessionId = "a",
                promptId = "p1",
                executionGeneration = 1,
                secure = true,
            )
        val pending = Conversation().reduce(request)
        val message = pending.liveRows().single()
        assertEquals(listOf("enter", "cancel"), message.actions.map { it.label })
        assertEquals(
            listOf("clarify:c1:q1:enter", "clarify:c1:q1:cancel"),
            message.actions.map { it.action },
        )
        assertTrue(message.origin.orEmpty().contains("secure entry"))
        assertFalse(message.body.contains("hunter2"))

        val typed = pending.clarifications.single().withAnswer("q1", "hunter2")
        assertTrue(typed.freeText.isEmpty())
        assertFalse(
            Conversation(clarifications = listOf(typed))
                .liveRows()
                .single()
                .body
                .contains("hunter2"),
        )
    }

    @Test
    fun `settled secure clarify shows only the mask`() {
        val request =
            GatewayEvent.ClarifyRequested(
                clarifyId = "c1",
                questionId = "q1",
                text = "Token?",
                options = emptyList(),
                multiSelect = false,
                questions = listOf(ClarifyQuestion("q1", "Token?", emptyList(), multiSelect = false, secure = true)),
                sessionId = "a",
                promptId = "p1",
                executionGeneration = 1,
                secure = true,
            )
        val settled =
            ClarifyDecision(request = request).copy(
                status = DecisionStatus.SETTLED,
                settledAnswers = mapOf("q1" to "hunter2"),
            )
        val message = Conversation(clarifications = listOf(settled)).liveRows().single()
        assertTrue(message.body.contains("•••• sent"))
        assertFalse(message.body.contains("hunter2"))
        assertTrue(message.actions.isEmpty())
        assertNull(Conversation(clarifications = listOf(settled)).liveRows().blockingDecisionFocusId())
    }

    @Test
    fun `settled clarify displays parent answers after clearing the selection`() {
        val request = clarifyRequest()
        val settled =
            ClarifyDecision(request = request).copy(
                status = DecisionStatus.SETTLED,
                settledAnswers = mapOf("q1" to "Alpha"),
            )
        assertEquals(
            "clarification settled — Alpha",
            Conversation(clarifications = listOf(settled)).liveRows().single().body,
        )
    }

    @Test
    fun `approval arrival selects Yes without sending until the wheel click`() {
        val messages = Conversation().reduce(approval(listOf("once", "always", "deny"))).liveRows()
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = messages.readerRows()
        var action: String? = null
        reader.onAction = { action = it }
        val target = messages.blockingDecisionFocusId()!!
        assertEquals(0, reader.focusDecision(target))
        assertEquals("Yes", reader.focusedMessage()?.body)
        assertNull(action)
        assertTrue(reader.activate())
        assertEquals("approval:request:with:colons:once", action)
        assertEquals(listOf("Yes", "No"), reader.messages.filter { it.action != null }.map { it.body })
    }

    private fun clarifyRequest(): GatewayEvent.ClarifyRequested {
        val raw =
            """{"method":"clarify.request","params":{"session_id":"a","request_id":"c1",
                "prompt_id":"p1","execution_generation":1,"qid":"q1",
                "question":"Which?","options":["Alpha","Beta","Gamma"],"tool_name":"clarify","host":"example.com"}}"""
        return (GatewayEventParser.parse(raw) as ParsedFrame.Event).event as GatewayEvent.ClarifyRequested
    }

    @Test
    fun `cold resume recovers each supported clarify snapshot without duplicate messages`() {
        val payloads =
            listOf(
                """{"pending_clarify":{"request_id":"c1","prompt_id":"c1","execution_generation":1,"question":"Which?","options":["Alpha","Beta"]}}""",
                """{"open_requests":[{"id":"c1","method":"clarify","params":{"session_id":"runtime",
                    "prompt_id":"c1","execution_generation":1,
                    "questions":[{"qid":"q1","question":"Which?","choices":["Alpha","Beta"]}]}}]}""",
                """{"prompts":[{"kind":"clarify","prompt_id":"c1","execution_generation":7,
                    "question":"Which?","choices":["Alpha","Beta"]}]}""",
            )
        for (payload in payloads) {
            val requests =
                GatewayEventParser.recoveredClarifications(
                    hermesJson.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject,
                    "runtime",
                )
            val request = requests.single()
            var state = AppState(selectedSession = "stored")
            repeat(2) { state = reduceGatewayEvent(state, request, "stored") }
            val message = state.threadUi().messages.single()
            assertEquals("Which?", message.body)
            assertEquals(listOf("Alpha", "Beta"), message.actions.map { it.label })
            assertEquals("stored", state.statusStripUi()?.sessionId)
        }
    }

    @Test
    fun `replayed skipped and locked questions never offer answers again`() {
        fun replay(answers: String): GatewayEvent.ClarifyRequested {
            val raw =
                """{"method":"clarify.request","params":{"session_id":"a","request_id":"c1",
                    "prompt_id":"p1","execution_generation":1,
                    "questions":[{"qid":"q1","question":"First?","choices":["Alpha"]},
                    {"qid":"q2","question":"Second?","choices":["Beta"]}],"answers":$answers}}"""
            return (GatewayEventParser.parse(raw) as ParsedFrame.Event).event as GatewayEvent.ClarifyRequested
        }
        val pending = reduceGatewayEvent(AppState(selectedSession = "a"), replay("""{"q1":null}"""))
        val message = pending.threadUi().messages.single()
        assertEquals(listOf("Beta"), message.actions.filter { it.action != null }.map { it.label })
        assertTrue(message.body.contains("skipped"))
        val answered = reduceGatewayEvent(pending, replay("""{"q1":null,"q2":"Beta"}"""))
        val settled =
            answered.conversations
                .getValue("a")
                .clarifications
                .single()
        assertEquals(DecisionStatus.SETTLED, settled.status)
        val settledMessage = answered.threadUi().messages.single()
        assertTrue(settledMessage.actions.isEmpty())
        assertNull(answered.statusStripUi())
    }

    @Test
    fun `session info carries a waiting clarify through the recovery projection`() {
        val raw =
            """{"method":"event","params":{"type":"session.info","session_id":"a","payload":{
                "pending_clarify":{"request_id":"c1","prompt_id":"c1","execution_generation":1,"question":"Which?","choices":["Alpha","Beta"]}}}}"""
        val info = (GatewayEventParser.parse(raw) as ParsedFrame.Event).event as GatewayEvent.SessionInfo
        val state = reduceGatewayEvent(AppState(selectedSession = "a"), info.clarifications.single())
        val message = state.threadUi().messages.single()
        assertEquals(listOf("Alpha", "Beta"), message.actions.map { it.label })
    }

    @Test
    fun `an approval without offered choices is a desktop placeholder with no focus target`() {
        val rows = Conversation().reduce(approval(emptyList(), toolName = "terminal")).liveRows()
        assertTrue(rows.single().body.contains("Details unavailable — answer on desktop"))
        assertTrue(rows.single().actions.isEmpty())
        assertNull(rows.blockingDecisionFocusId())
    }

    @Test
    fun `thread entry starts at latest even when an earlier decision is blocking`() {
        val earlier =
            listOf(
                ThreadMessageUi("1", ThreadMessageKind.User, body = "earlier"),
                ThreadMessageUi("2", ThreadMessageKind.Assistant, body = "reply"),
            )
        val rows = (earlier + Conversation().reduce(approval(listOf("once", "deny"))).liveRows()).readerRows()
        val focusId = rows.blockingDecisionFocusId()
        assertEquals("approval:request:with:colons:once", focusId)
        val newest = threadRestoreTarget(rows)
        assertEquals(rows.lastIndex, newest?.index)
        assertEquals(rows.last().id, newest?.id)
        assertTrue(newest?.alignBottom == true)
    }

    @Test
    fun `pending and rejected prompts are not rendered as delivered users`() {
        val pending = Conversation(composer = "hello").submit("p", "hello", 10)
        assertTrue(pending.liveRows().any { it.body.contains("pending: hello") })
        assertTrue(pending.liveRows().none { it.kind == ThreadMessageKind.User })
        val rejected = pending.submitResult("p", null, "Not allowed")
        assertEquals("hello", rejected.composer)
        assertTrue(rejected.liveRows().any { it.action == "retry:p" })
        assertTrue(rejected.liveRows().any { it.kind == ThreadMessageKind.Error && it.body == "Not allowed" })
        assertTrue(rejected.liveRows().none { it.kind == ThreadMessageKind.User })
    }

    @Test
    fun `conflict row offers a new chat instead of retry and hides it while recovering`() {
        val text = "  keep\n\nthis exact text  "
        val failed =
            Conversation()
                .submit("p", text)
                .submitResult("p", null, "rejected (4090)", rejectionCode = SESSION_CONFLICT_CODE)

        val rows = failed.liveRows()
        assertTrue(rows.any { it.body == "$SESSION_CONFLICT_ERROR: $text" })
        assertTrue(rows.none { it.action == "retry:p" })
        val action = rows.single { it.action?.startsWith("new-chat:") == true }
        assertEquals("start a new chat here", action.body)
        assertEquals("new-chat:p", action.action)

        val recovering =
            failed.copy(
                prompts = failed.prompts.map { it.copy(recovering = true) },
            )
        val recoveringRows = recovering.liveRows()
        assertTrue(recoveringRows.any { it.body == "$SESSION_CONFLICT_ERROR: $text" })
        assertTrue(recoveringRows.any { it.body == "creating session…" })
        assertTrue(recoveringRows.none { it.action?.startsWith("new-chat:") == true })
        assertTrue(recoveringRows.none { it.action == "retry:p" })
    }

    @Test
    fun `a queued row shows its attachment chip until the resend completes`() {
        val photo =
            ComposerAttachment(
                id = "photo",
                name = "photo.png",
                mimeType = "image/png",
                photo = true,
                open = { byteArrayOf(1, 2, 3).inputStream() },
                path = "/srv/images/photo.png",
                uploading = false,
            )
        val queued =
            Conversation(running = true)
                .attach(photo)
                .submit("p", "look")
                .submitResult(
                    "p",
                    buildJsonObject {
                        put("status", "queued")
                        put("admission_id", "a1")
                    },
                )

        val row = queued.liveRows().single { it.id == "prompt:p" }
        assertEquals("queued: look", row.body)
        assertEquals("photo: photo.png", row.mediaLabel)

        val uploading = queued.attachmentsUploading("p", setOf("photo"))
        assertEquals("photo: photo.png uploading", uploading.liveRows().single { it.id == "prompt:p" }.mediaLabel)

        val started = queued.copy(prompts = queued.prompts.map { it.copy(status = PromptStatus.STARTED) })
        assertEquals("photo: photo.png", started.liveRows().single { it.id == "prompt:p" }.mediaLabel)
    }

    @Test
    fun `a bind failure names the attachment and never claims a text-only send`() {
        val photo =
            ComposerAttachment(
                id = "photo",
                name = "photo.png",
                mimeType = "image/png",
                photo = true,
                open = { byteArrayOf(1, 2, 3).inputStream() },
                path = null,
                uploading = false,
            )
        // A restored row owns the item while its path is gone, which is exactly what a restart leaves.
        val conversation =
            Conversation(running = true)
                .attach(photo)
                .submit("p", "look")
                .copy(
                    prompts =
                        listOf(
                            PendingPrompt(
                                id = "p",
                                text = "look",
                                queued = true,
                                status = PromptStatus.QUEUED,
                                attachments = listOf(photo),
                            ),
                        ),
                )

        val failed = conversation.bindFailed("p", "$ATTACHMENT_FAILURE_PREFIX: photo.png: Dashboard unreachable")
        val rows = failed.liveRows()
        assertTrue(rows.any { it.body == "$ATTACHMENT_FAILURE_PREFIX: look" })
        assertTrue(
            rows.any {
                it.kind == ThreadMessageKind.Error &&
                    it.body == "$ATTACHMENT_FAILURE_PREFIX: photo.png: Dashboard unreachable"
            },
        )
        assertTrue(rows.any { it.action == "retry:p" })
        assertTrue(rows.none { it.kind == ThreadMessageKind.User })
    }

    @Test
    fun `queue cancellation needs a receipt and streamed caret waits for gateway completion`() {
        val queued =
            Conversation(running = true)
                .submit("p", "next")
                .submitResult("p", buildJsonObject { put("status", "queued") })
        assertTrue(queued.liveRows().none { it.action == "cancel:p" })
        val receipted =
            queued.submitResult(
                "p",
                buildJsonObject {
                    put("status", "queued")
                    put("admission_id", "a1")
                },
            )
        assertTrue(receipted.liveRows().any { it.action == "cancel:p" })
        val streaming =
            Conversation()
                .reduce(GatewayEvent.MessageStart("t", "a"))
                .reduce(GatewayEvent.MessageDelta("answer", "a"))
        assertEquals("answer ▏", streaming.liveRows().single { it.kind == ThreadMessageKind.Assistant }.body)
        val interrupted = streaming.beginStop().stopResult()
        assertTrue(interrupted.running)
        assertEquals("answer ▏", interrupted.liveRows().single { it.kind == ThreadMessageKind.Assistant }.body)
        val done = interrupted.reduce(GatewayEvent.Done("a"))
        assertFalse(done.running)
        assertEquals("answer", done.liveRows().single { it.kind == ThreadMessageKind.Assistant }.body)
    }

    @Test
    fun `stop terminal rows distinguish finished from still running`() {
        val base =
            Conversation()
                .reduce(GatewayEvent.MessageStart("t", "a"))
                .reduce(GatewayEvent.MessageDelta("answer", "a"))

        val finished = base.beginStop().stopNotRunning()
        val finishedRows = finished.liveRows()
        assertTrue(finishedRows.none { it.action == "stop" })
        val finishedLine = finishedRows.single { it.id == "control:error" }
        assertEquals(STOP_ALREADY_FINISHED, finishedLine.body)
        assertEquals(ThreadMessageKind.System, finishedLine.kind)
        assertFalse(finishedRows.single { it.kind == ThreadMessageKind.Assistant }.body.endsWith("▏"))

        val still = base.beginStop().stopUnsettled(STOP_SENT_STILL_RUNNING)
        val stillRows = still.liveRows()
        assertEquals("stop", stillRows.single { it.id == "control:stop" }.action)
        val stillLine = stillRows.single { it.id == "control:error" }
        assertEquals(STOP_SENT_STILL_RUNNING, stillLine.body)
        assertEquals(ThreadMessageKind.Error, stillLine.kind)
    }

    @Test
    fun `expired clarify has no remaining selectable options`() {
        val request =
            GatewayEvent.ClarifyRequested(
                clarifyId = "q",
                questionId = "q1",
                text = "Which?",
                options = listOf("A", "B"),
                multiSelect = false,
                questions = emptyList(),
                sessionId = "a",
                promptId = "p1",
                executionGeneration = 1,
            )
        val pending = Conversation().reduce(request)
        val message = pending.liveRows().single()
        assertEquals(listOf("A", "B"), message.actions.map { it.label })
        val expired = pending.reduce(GatewayEvent.ClarifyExpired("q", false, "a"))
        val expiredMessage = expired.liveRows().single()
        assertTrue(expiredMessage.actions.isEmpty())
        assertNull(expired.liveRows().blockingDecisionFocusId())
        assertTrue(expired.liveRows().any { it.body == "expired — answer on desktop" })
    }

    // ── Failed prompt dismissal ──────────────────────────────────────────

    /** The exact row shape QueuedPromptDelivery.markFailed leaves behind. */
    private fun startFailure(id: String = "p1"): Conversation =
        Conversation(running = true)
            .submit(id, "hello")
            .submitResult(
                id,
                buildJsonObject {
                    put("status", "queued")
                    put("admission_id", "a1")
                },
            ).let { base -> base.copy(prompts = prompts(id, PromptStatus.FAILED, error = QUEUED_START_FAILURE)) }

    private fun prompts(
        id: String,
        status: PromptStatus,
        error: String? = null,
        outcomeUnknown: Boolean = false,
        rejectionCode: Int? = null,
    ) = listOf(
        PendingPrompt(
            id = id,
            text = "hello",
            // markFailed clears the queued flag before failing the row; a queued+FAILED row
            // is skipped by liveRows() and would render nothing.
            queued = false,
            status = status,
            error = error,
            outcomeUnknown = outcomeUnknown,
            rejectionCode = rejectionCode,
        ),
    )

    @Test
    fun `a failed row proven never to have started offers delete through its long-press`() {
        val conversation = startFailure()
        val row = conversation.liveRows().single { it.id == "prompt:p1" }
        assertTrue(row.promptLongPress)
        assertTrue(row.promptDeletable)
        assertTrue(conversation.prompts.single().deletable)
        assertNull(conversation.prompts.single().dismissalWithheldReason())

        // An attachment bind failure renders a different state prefix but is the same gate
        // verdict: deletable, so its long-press announces the delete, not "Message options".
        val bindFailed =
            Conversation(running = true).submit("p1", "hello").let { base ->
                base.copy(prompts = prompts("p1", PromptStatus.FAILED, error = "$ATTACHMENT_FAILURE_PREFIX: photo"))
            }
        val bindRow = bindFailed.liveRows().single { it.id == "prompt:p1" }
        assertTrue(bindRow.promptLongPress)
        assertTrue(bindRow.promptDeletable)
        assertTrue(bindFailed.prompts.single().deletable)
    }

    @Test
    fun `unknown queued started and conflict rows withhold delete with a reason`() {
        val unknown = startFailure().copy(prompts = prompts("p1", PromptStatus.UNKNOWN, error = "lost", outcomeUnknown = true))
        assertTrue(unknown.liveRows().single { it.id == "prompt:p1" }.promptLongPress)
        assertFalse(unknown.prompts.single().deletable)
        assertEquals("outcome unknown — reconcile before deleting", unknown.prompts.single().dismissalWithheldReason())
        // The gate, not the surface, decides: even a FAILED-shaped unknown row is never deletable.
        assertTrue(
            unknown
                .deleteFailedPrompt("p1")
                .prompts
                .single()
                .outcomeUnknown,
        )

        val queued =
            Conversation(running = true).submit("p1", "hello").copy(
                prompts = prompts("p1", PromptStatus.QUEUED),
            )
        val queuedPrompt = queued.prompts.single()
        assertFalse(queuedPrompt.deletable)
        assertEquals("this message may still reach the chat", queuedPrompt.dismissalWithheldReason())
        assertFalse(queued.liveRows().single { it.id == "prompt:p1" }.promptLongPress)

        val started = queued.copy(prompts = prompts("p1", PromptStatus.STARTED))
        assertFalse(started.prompts.single().deletable)
        assertFalse(started.liveRows().single { it.id == "prompt:p1" }.promptLongPress)

        val conflict =
            Conversation()
                .submit("p1", "hello")
                .submitResult("p1", null, "rejected (4090)", rejectionCode = SESSION_CONFLICT_CODE)
        val conflictPrompt = conflict.prompts.single()
        assertFalse(conflictPrompt.deletable)
        assertEquals(
            "refused while the chat is open in another window — start a new chat to resend",
            conflictPrompt.dismissalWithheldReason(),
        )
        // A conflict row still opens the sheet (its gate reason must be reachable) but the sheet
        // offers no delete and no retry: the row's own new-chat action stays the only recovery.
        val conflictRow = conflict.liveRows().single { it.id == "prompt:p1" }
        assertTrue(conflictRow.promptLongPress)
        assertFalse(conflictRow.promptDeletable)
        val queuedConflict = queued.copy(prompts = prompts("p1", PromptStatus.FAILED, rejectionCode = SESSION_CONFLICT_CODE))
        val conflictLive = queuedConflict.liveRows().single { it.id == "prompt:p1" }
        assertTrue(conflictLive.promptLongPress)
        assertFalse(conflictLive.promptDeletable)
    }

    @Test
    fun `deleting one failed row leaves a second failed row intact and retryable`() {
        val two =
            startFailure("p1").let { first ->
                first.copy(prompts = first.prompts + prompts("p2", PromptStatus.FAILED, error = QUEUED_START_FAILURE))
            }
        val deleted = two.deleteFailedPrompt("p1")
        assertEquals(listOf("p2"), deleted.prompts.map { it.id })
        val rows = deleted.liveRows()
        assertTrue(rows.any { it.id == "prompt:p2" && it.promptLongPress })
        assertTrue(rows.any { it.action == "retry:p2" })
        assertTrue(rows.none { it.id.startsWith("prompt:p1") })
        assertTrue(rows.none { it.action == "retry:p1" })
    }

    @Test
    fun `delete removes the whole failed group and a withheld row is never removed`() {
        val photo =
            ComposerAttachment(
                id = "photo",
                name = "photo.png",
                mimeType = "image/png",
                photo = true,
                open = { byteArrayOf(1).inputStream() },
                path = "/srv/images/photo.png",
                uploading = false,
            )
        val failed =
            Conversation(running = true)
                .submit("p1", "hello", attachments = listOf(photo))
                .let { base ->
                    base.copy(prompts = base.prompts.map { it.copy(status = PromptStatus.FAILED, error = QUEUED_START_FAILURE) })
                }
        val rows = failed.liveRows()
        assertTrue(rows.any { it.id == "prompt:p1" && it.mediaLabel == "photo: photo.png" })
        assertTrue(rows.any { it.action == "retry:p1" })

        val deleted = failed.deleteFailedPrompt("p1")
        assertTrue(deleted.liveRows().none { it.id.startsWith("prompt:p1") })
        assertTrue(deleted.liveRows().none { it.body.contains("hello") })

        val unknown = failed.copy(prompts = failed.prompts.map { it.copy(status = PromptStatus.UNKNOWN, outcomeUnknown = true) })
        assertEquals(unknown, unknown.deleteFailedPrompt("p1"))
        assertEquals(failed, failed.copy().deleteFailedPrompt("missing"))
    }

    @Test
    fun `delete takes the conversation error line when it belonged to the row`() {
        // A rejected submit sets both prompt.error and conversation.error; deleting the row
        // must not leave the stale live:error line at the bottom of the thread.
        val rejected =
            Conversation()
                .submit("p1", "hello")
                .submitResult("p1", null, "Not allowed")
        assertTrue(rejected.liveRows().any { it.id == "live:error" })
        val deleted = rejected.deleteFailedPrompt("p1")
        assertNull(deleted.error)
        assertTrue(deleted.liveRows().none { it.id == "live:error" })

        // An error that belongs to something else (a stop, a different row) stays.
        val other = rejected.copy(error = STOP_ALREADY_FINISHED)
        assertEquals(STOP_ALREADY_FINISHED, other.deleteFailedPrompt("p1").error)
    }

    @Test
    fun `wheel click on a focused failed row opens the actions sheet not the transcript action`() {
        val failed = startFailure()
        val earlier = ThreadMessageUi("earlier", ThreadMessageKind.Assistant, body = "older reply")
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = listOf(earlier)
        reader.focusOn(earlier.id)
        var sheetFor: ThreadMessageUi? = null
        var transcriptAction: String? = null
        reader.onAction = { transcriptAction = it }
        reader.onLongPress = { message -> sheetFor = message }

        reader.messages = (listOf(earlier) + failed.liveRows()).readerRows()
        // One turn down lands on the failed state line; the wheel click opens the sheet.
        assertTrue(reader.moveFocus(forward = true))
        assertEquals("prompt:p1", reader.focusedMessage()?.id)
        assertTrue(reader.activate())
        assertEquals("prompt:p1", sheetFor?.id)
        assertTrue(sheetFor!!.promptLongPress)
        assertNull(transcriptAction)
    }

    @Test
    fun `a touch tap on a failed row keeps the default activation instead of the sheet`() {
        val failed = startFailure()
        val earlier = ThreadMessageUi("earlier", ThreadMessageKind.Assistant, body = "older reply")
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        reader.messages = listOf(earlier)
        reader.focusOn(earlier.id)
        var sheetFor: ThreadMessageUi? = null
        var openedThread: String? = null
        reader.onAction = {}
        reader.onLongPress = { message -> sheetFor = message }
        reader.onActivate = { message -> openedThread = message.id }

        reader.messages = (listOf(earlier) + failed.liveRows()).readerRows()
        assertTrue(reader.moveFocus(forward = true))
        assertEquals("prompt:p1", reader.focusedMessage()?.id)
        // The row's tap path skips the prompt-actions branch: the transcript's default
        // activation runs (Home wraps onActivate in open-thread), no sheet.
        reader.activate(includePromptActions = false)
        assertNull(sheetFor)
        assertEquals("prompt:p1", openedThread)
    }

    @Test
    fun `wheel click on an unknown row also opens the sheet and its gate stays closed`() {
        val unknown = startFailure().copy(prompts = prompts("p1", PromptStatus.UNKNOWN, outcomeUnknown = true))
        val reader = ThreadReader(LazyListState(), CoroutineScope(EmptyCoroutineContext), mutableMapOf())
        var sheetFor: ThreadMessageUi? = null
        reader.onLongPress = { message -> sheetFor = message }

        val rows = unknown.liveRows().readerRows()
        reader.messages = rows
        reader.focusOn("prompt:p1")
        assertEquals("prompt:p1", reader.focusedMessage()?.id)
        assertTrue(reader.activate())
        assertEquals("prompt:p1", sheetFor?.id)
        // The state machine still withholds delete; the sheet only explains the reconcile.
        assertFalse(unknown.prompts.single().deletable)
        assertEquals("outcome unknown — reconcile before deleting", unknown.prompts.single().dismissalWithheldReason())
    }
}
