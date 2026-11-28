/*
 * Copyright 2026 LooseWireDev
 *
 * Attachment RPC contracts follow Hermes Mobile (https://github.com/Hy4ri/hermes-mobile),
 * licensed under the Apache License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Bind uploaded paths to the resumed runtime before submitting its prompt. */
internal suspend fun prepareAttachments(
    session: String,
    text: String,
    attachments: List<ComposerAttachment>,
    request: suspend (String, JsonObject) -> JsonElement?,
): String {
    val references =
        attachments.mapNotNull { item ->
            val params =
                buildJsonObject {
                    put("session_id", session)
                    put("path", requireNotNull(item.path))
                    if (!item.photo) put("name", item.name)
                }
            val result = request(if (item.photo) "image.attach" else "file.attach", params) as? JsonObject
            if (item.photo) {
                check((result?.get("attached") as? JsonPrimitive)?.content == "true") { "Photo attachment was not accepted" }
                null
            } else {
                (result?.get("ref_text") as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                    ?: error("File attachment was not accepted")
            }
        }
    return (listOf(text) + references).filter { it.isNotBlank() }.joinToString("\n")
}
