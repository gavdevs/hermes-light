package dev.loosewire.hermeslight

import java.io.InputStream

/** A picked item stays in its session draft until a send owns it or the user removes it. */
data class ComposerAttachment(
    val id: String,
    val name: String,
    val mimeType: String,
    val photo: Boolean,
    val open: () -> InputStream,
    val path: String? = null,
    val uploading: Boolean = true,
    val error: String? = null,
) {
    val ready: Boolean get() = !uploading && path != null && error == null
}

internal fun Conversation.attach(item: ComposerAttachment): Conversation = copy(attachments = attachments + item)

internal fun Conversation.removeAttachment(id: String): Conversation = copy(attachments = attachments.filterNot { it.id == id })

internal fun Conversation.uploadResult(
    id: String,
    path: String? = null,
    error: String? = null,
): Conversation =
    copy(
        attachments =
            attachments.map {
                if (it.id == id) it.copy(path = path, uploading = false, error = error) else it
            },
    )

internal fun mergeAttachments(
    first: List<ComposerAttachment>,
    second: List<ComposerAttachment>,
): List<ComposerAttachment> = (first + second).distinctBy { it.id }
