/*
 * Copyright 2026 LooseWireDev
 *
 * Attachment RPC contracts follow Hermes Mobile (https://github.com/Hy4ri/hermes-mobile),
 * licensed under the Apache License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Attachments bound to one runtime id, with the exact wire text. A resend keeps this so a refreshed
 * runtime id re-binds instead of reusing a path bound to a dead session.
 */
internal class AttachmentBinding(
    val target: String,
    val wire: String,
    /** The same items with every path binding resolved, so a refreshed target does not re-upload. */
    val attachments: List<ComposerAttachment>,
)

/** Row/error prefix for a send that stopped because an attachment could not be bound. */
internal const val ATTACHMENT_FAILURE_PREFIX: String = "attachment not sent"

/** An attachment could not be bound; the prompt must never be sent as bare text instead. */
internal class AttachmentBindException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Bind uploaded paths to the resumed runtime before submitting its prompt. A missing path is
 * uploaded through [upload] when the caller still owns the source (a queued resend or a retry);
 * every attachment that cannot be bound raises [AttachmentBindException] so the caller stops
 * instead of silently sending text-only. [onPath] reports a path obtained during binding so the
 * owning row can keep it for the next attempt.
 */
internal suspend fun prepareAttachments(
    session: String,
    text: String,
    attachments: List<ComposerAttachment>,
    upload: (suspend (ComposerAttachment) -> String)? = null,
    onPath: (String, String) -> Unit = { _, _ -> },
    request: suspend (String, JsonObject) -> JsonElement?,
): String {
    val references =
        attachments.mapNotNull { item ->
            val path = item.path ?: bindMissing(item, upload)
            if (item.path == null) onPath(item.id, path)
            val params =
                buildJsonObject {
                    put("session_id", session)
                    put("path", path)
                    if (!item.photo) put("name", item.name)
                }
            val result = request(if (item.photo) "image.attach" else "file.attach", params) as? JsonObject
            if (item.photo) {
                if ((result?.get("attached") as? JsonPrimitive)?.content != "true") {
                    throw AttachmentBindException("${item.name}: photo was not accepted")
                }
                null
            } else {
                (result?.get("ref_text") as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                    ?: throw AttachmentBindException("${item.name}: file was not accepted")
            }
        }
    return (listOf(text) + references).filter { it.isNotBlank() }.joinToString("\n")
}

/** Uploads one attachment whose stored path is gone; failure is a bind failure, never a skip. */
private suspend fun bindMissing(
    item: ComposerAttachment,
    upload: (suspend (ComposerAttachment) -> String)?,
): String {
    val uploader = upload ?: throw AttachmentBindException("${item.name}: not uploaded")
    return try {
        uploader(item)
    } catch (error: CancellationException) {
        throw error
    } catch (error: AttachmentBindException) {
        throw error
    } catch (error: Exception) {
        throw AttachmentBindException("${item.name}: ${error.message ?: "upload failed"}", error)
    }
}
