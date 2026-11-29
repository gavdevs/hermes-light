package dev.loosewire.hermeslight.ui

import dev.loosewire.hermeslight.net.hermesJson
import dev.loosewire.hermeslight.net.stringOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * A tool result that names a file the dashboard can read: the write shape ([path] from
 * `resolved_path`) or the read shape (`path`). [size] is the stored byte count.
 */
data class FileResult(
    val path: String,
    val size: Long,
) {
    /** Last path segment, or "file" when the path has none. */
    val name: String
        get() = path.substringAfterLast('/').takeIf { it.isNotBlank() } ?: "file"

    /** Lowercase extension without the dot, or "file" when the name has none. */
    val extension: String
        get() {
            val dot = name.lastIndexOf('.')
            return if (dot <= 0 || dot == name.lastIndex) "file" else name.substring(dot + 1).lowercase()
        }
}

/**
 * Detects a file result in a tool's stored content. Only a JSON object carrying an absolute file
 * path with a nonnegative integer size counts; every other shape (including malformed JSON) leaves
 * the content alone.
 */
internal fun detectFileResult(content: String): FileResult? {
    val trimmed = content.trim()
    if (!trimmed.startsWith('{')) return null
    val record =
        runCatching { hermesJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            ?: return null
    return fileResult(
        record.stringOrNull("resolved_path"),
        record["bytes_written"],
    ) ?: fileResult(
        record.stringOrNull("path"),
        record["size"],
    )
}

/** Binary units with one decimal for everything above bytes; locale-stable formatting. */
internal fun formatFileSize(size: Long): String {
    if (size <= 0L) return "0 B"
    var unit = 0
    var value = size.toDouble()
    while (value >= 1024.0 && unit < sizeUnits.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "$size B" else String.format(Locale.ROOT, "%.1f %s", value, sizeUnits[unit])
}

private val sizeUnits = listOf("B", "KB", "MB", "GB", "TB", "PB")

private fun fileResult(
    rawPath: String?,
    rawSize: JsonElement?,
): FileResult? {
    val path =
        rawPath?.takeIf {
            it.startsWith("/") && it.length > 1 && !it.endsWith("/")
        } ?: return null
    val size = rawSize.integerOrNull()?.takeIf { it >= 0L } ?: return null
    return FileResult(path, size)
}

private fun JsonElement?.integerOrNull(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.content.toLongOrNull()
}
