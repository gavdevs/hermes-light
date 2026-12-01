package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.net.GatewayRpcException
import dev.loosewire.hermeslight.net.RpcFailureKind
import dev.loosewire.hermeslight.net.SessionRuntime
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ComposerAttachmentTest {
    private fun photo(id: String = "photo") =
        ComposerAttachment(id, "photo.png", "image/png", true, open = { byteArrayOf(1, 2, 3).inputStream() })

    @Test
    fun `attach remove and late upload completion never resurrect an item`() {
        val attached = Conversation(composer = "look").attach(photo())
        assertEquals("look", attached.composer)
        assertTrue(attached.attachments.single().uploading)
        assertFalse(attached.attachments.single().ready)
        val removed = attached.removeAttachment("photo").uploadResult("photo", path = "/images/photo.png")
        assertTrue(removed.attachments.isEmpty())
        assertEquals("look", removed.composer)
    }

    @Test
    fun `upload failure keeps source and reports failure without making item sendable`() {
        val failed = Conversation().attach(photo()).uploadResult("photo", error = "HTTP 413")
        val item = failed.attachments.single()
        assertEquals("HTTP 413", item.error)
        assertFalse(item.uploading)
        assertFalse(item.ready)
        assertEquals(listOf<Byte>(1, 2, 3), item.open().use { it.readBytes().toList() })
    }

    @Test
    fun `uploading and failed picks cannot clear a draft or create a pending send`() {
        val uploading = Conversation(composer = "keep").attach(photo())
        val refused = uploading.submit("p", "keep")
        assertEquals("keep", refused.composer)
        assertTrue(refused.prompts.isEmpty())
        assertEquals(listOf("photo"), refused.attachments.map { it.id })
        val failed = uploading.uploadResult("photo", error = "HTTP 500").submit("p", "keep")
        assertEquals("keep", failed.composer)
        assertTrue(failed.prompts.isEmpty())
        assertEquals("HTTP 500", failed.attachments.single().error)
    }

    @Test
    fun `file references reconcile against actual submitted text and pending rows retain labels`() {
        val file = photo().copy(name = "notes.txt", photo = false, path = "/notes.txt", uploading = false)
        val sent = Conversation(attachments = listOf(file)).submit("p", "read", afterRowId = 7)
        assertEquals("file: notes.txt", sent.liveRows().first().mediaLabel)
        val accepted =
            sent.copy(
                prompts = sent.prompts.map { it.copy(wireText = "read\n@file:notes.txt", status = PromptStatus.ACCEPTED) },
            )
        val transcript =
            TranscriptMessage(
                rowId = 8,
                role = "user",
                text = "read\n@file:notes.txt",
                reasoning = null,
                type = null,
                toolCallId = null,
                timestampEpochMs = null,
                displayKind = null,
            )
        val reconciled = accepted.reconcile(listOf(transcript))
        assertTrue(reconciled.prompts.isEmpty())
    }

    @Test
    fun `send owns uploaded attachments and rejection restores them beside newer picks`() {
        val ready = Conversation(composer = "look").attach(photo()).uploadResult("photo", path = "/images/photo.png")
        assertTrue(ready.attachments.single().ready)
        val sent = ready.submit("p1", "look")
        assertTrue(sent.attachments.isEmpty())
        assertEquals(
            "/images/photo.png",
            sent.prompts
                .single()
                .attachments
                .single()
                .path,
        )
        val failed = sent.attach(photo("later")).submitResult("p1", null, error = "rejected")
        assertEquals(listOf("photo", "later"), failed.attachments.map { it.id })
        assertEquals("look", failed.composer)
        val repeated = failed.submitResult("p1", null, error = "rejected")
        assertEquals(listOf("photo", "later"), repeated.attachments.map { it.id })
    }

    @Test
    fun `queued and unknown outcomes retain send ownership instead of inviting a duplicate send`() {
        val ready = photo().copy(path = "/images/photo.png", uploading = false)
        val sent = Conversation(running = true, attachments = listOf(ready)).submit("p1", "")
        assertEquals(PromptStatus.QUEUED, sent.prompts.single().status)
        val unknown = sent.submitUnknown("p1", "socket dropped")
        assertTrue(unknown.attachments.isEmpty())
        assertEquals(listOf(ready), unknown.prompts.single().attachments)
        assertTrue(unknown.prompts.single().outcomeUnknown)
    }

    @Test
    fun `uploaded photo and file bind to resumed runtime and file reference enters the prompt`() =
        runBlocking {
            val photo = photo().copy(path = "/images/photo.png", uploading = false)
            val file = photo.copy(id = "file", name = "notes.txt", photo = false, path = "/uploads/notes.txt")
            val calls = mutableListOf<Pair<String, JsonObject>>()
            val runtime =
                SessionRuntime(
                    resolve = { "stored-tip" },
                    resumeSession = { "resumed-runtime" },
                    request = { params ->
                        calls += "prompt.submit" to params
                        buildJsonObject { put("status", "queued") }
                    },
                )
            runtime.submit("stored", "read", queued = true) { target ->
                prepareAttachments(target, "read", listOf(photo, file)) { method, params ->
                    calls += method to params
                    buildJsonObject {
                        if (method == "image.attach") put("attached", true) else put("ref_text", "@file:notes.txt")
                    }
                }
            }
            assertEquals(listOf("image.attach", "file.attach", "prompt.submit"), calls.map { it.first })
            assertTrue(calls.all { it.second["session_id"]?.jsonPrimitive?.content == "resumed-runtime" })
            assertEquals("/images/photo.png", calls[0].second["path"]?.jsonPrimitive?.content)
            assertEquals("notes.txt", calls[1].second["name"]?.jsonPrimitive?.content)
            val submitted = calls.last().second
            assertEquals("read\n@file:notes.txt", submitted["text"]?.jsonPrimitive?.content)
            assertEquals("true", submitted["queued"]?.jsonPrimitive?.content)
        }

    @Test
    fun `attachment refusal prevents prompt submission`() =
        runBlocking {
            var sent = false
            val runtime =
                SessionRuntime(
                    resolve = { it },
                    resumeSession = { it },
                    request = {
                        sent = true
                        null
                    },
                )
            assertFailsWith<AttachmentBindException> {
                runtime.submit("stored", "look", false) { target ->
                    prepareAttachments(target, "look", listOf(photo().copy(path = "/image", uploading = false))) { _, _ ->
                        buildJsonObject { put("attached", false) }
                    }
                }
            }
            assertFalse(sent)
        }

    @Test
    fun `a live send never uploads a pathless item and stops instead`() =
        runBlocking {
            var uploaded = false
            val error =
                assertFailsWith<AttachmentBindException> {
                    prepareAttachments(
                        session = "runtime",
                        text = "look",
                        attachments = listOf(photo().copy(path = null, uploading = false)),
                        upload = null,
                        request = { _, _ -> buildJsonObject { put("attached", true) } },
                    )
                }
            assertFalse(uploaded)
            assertEquals("photo.png: not uploaded", error.message)
        }

    @Test
    fun `missing upload path is uploaded once and the new path is reported back`() =
        runBlocking {
            val stored = photo().copy(path = null, uploading = false)
            val uploaded = mutableListOf<String>()
            val paths = mutableListOf<Pair<String, String>>()
            val prepared =
                prepareAttachments(
                    session = "runtime",
                    text = "look",
                    attachments = listOf(stored),
                    upload = { item ->
                        uploaded += item.id
                        "/srv/images/uploaded.png"
                    },
                    onPath = { id, path -> paths += id to path },
                    request = { method, _ ->
                        assertEquals("image.attach", method)
                        buildJsonObject { put("attached", true) }
                    },
                )
            assertEquals(listOf("photo"), uploaded)
            assertEquals(listOf("photo" to "/srv/images/uploaded.png"), paths)
            assertEquals("look", prepared)
        }

    @Test
    fun `upload failure during rebind stops the send instead of binding a stale path`() =
        runBlocking {
            var attached = false
            val error =
                assertFailsWith<AttachmentBindException> {
                    prepareAttachments(
                        session = "runtime",
                        text = "look",
                        attachments = listOf(photo().copy(path = null, uploading = false)),
                        upload = { throw IllegalStateException("Dashboard unreachable — check address") },
                        request = { _, _ ->
                            attached = true
                            buildJsonObject { put("attached", true) }
                        },
                    )
                }
            assertEquals("photo.png: Dashboard unreachable — check address", error.message)
            assertFalse(attached)
        }

    @Test
    fun `pathless attachment without an upload source is a bind failure`() =
        runBlocking {
            val error =
                assertFailsWith<AttachmentBindException> {
                    prepareAttachments(
                        session = "runtime",
                        text = "look",
                        attachments = listOf(photo().copy(path = null, uploading = false)),
                        request = { _, _ -> buildJsonObject { put("attached", true) } },
                    )
                }
            assertEquals("photo.png: not uploaded", error.message)
        }

    @Test
    fun `explicit missing runtime refusal binds attachments again to refreshed runtime`() =
        runBlocking {
            var generation = 0
            val targets = mutableListOf<String>()
            val runtime =
                SessionRuntime(
                    resolve = { "tip-${++generation}" },
                    resumeSession = { it },
                    request = {
                        if (generation == 1) throw GatewayRpcException("Session not found", RpcFailureKind.REJECTED, code = 4001)
                        buildJsonObject { put("status", "accepted") }
                    },
                )
            runtime.submit("stored", "look", false) { target ->
                targets += target
                "look"
            }
            assertEquals(listOf("tip-1", "tip-2"), targets)
        }
}
