/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Dashboard file payloads for the viewer.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64

/** One file read through `GET api/files/read`; [dataUrl] carries the encoded payload. */
data class DashboardFile(
    val name: String,
    val path: String,
    val size: Long,
    val mimeType: String,
    val dataUrl: String,
) {
    /**
     * Decode the data URL into renderable contents. Text is decoded as strict UTF-8 with its
     * leading and trailing whitespace intact; a malformed data URL or payload raises
     * [FileDecodeException] instead of showing replacement characters or partial bytes.
     */
    fun decode(): FileContents {
        val data = parseDataUrl(dataUrl)
        val mime = effectiveMime(data.mediaType)
        val isImage = mime.startsWith("image/")
        val isText = !isImage && isTextMime(mime)
        if (!isImage && !isText) return FileContents.Binary
        val bytes = decodePayload(dataUrl.substring(data.payloadStart), data.base64)
        return if (isImage) {
            FileContents.Image(bytes)
        } else {
            FileContents.Text(decodeUtf8(bytes))
        }
    }

    private fun effectiveMime(dataMediaType: String): String {
        val declared = normalizeMime(mimeType)
        if (declared.isNotEmpty() && declared != GENERIC_MIME_TYPE) return declared
        return normalizeMime(dataMediaType).ifEmpty { declared.ifEmpty { GENERIC_MIME_TYPE } }
    }
}

/** The data URL could not be decoded into trustworthy contents. */
class FileDecodeException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Decoded file contents; [Binary] carries no payload because the viewer cannot render it. */
sealed interface FileContents {
    data class Text(
        val text: String,
    ) : FileContents

    data class Image(
        val bytes: ByteArray,
    ) : FileContents

    data object Binary : FileContents
}

/** Viewer state for one file, including the in-flight and named-failure cases. */
sealed interface FileReadState {
    data object Loading : FileReadState

    data class Ready(
        val file: DashboardFile,
        val contents: FileContents,
    ) : FileReadState

    data class Failed(
        val path: String,
    ) : FileReadState
}

/**
 * Load [path] through [read] and decode it. Unreachable dashboards, API failures and undecodable
 * payloads become [FileReadState.Failed]; cancellation is never swallowed so a closed viewer stops
 * the request.
 */
suspend fun loadFile(
    path: String,
    read: suspend (String) -> DashboardFile,
): FileReadState =
    try {
        val file = read(path)
        FileReadState.Ready(file = file, contents = file.decode())
    } catch (exception: CancellationException) {
        throw exception
    } catch (_: Exception) {
        FileReadState.Failed(path)
    }

private const val GENERIC_MIME_TYPE: String = "application/octet-stream"

/**
 * MIME types that carry text but do not start with `text/`. The suffix rules cover structured
 * formats such as `application/problem+json` and `application/ld+json`.
 */
private val TEXT_APPLICATION_MIME_TYPES =
    setOf(
        "application/ecmascript",
        "application/graphql",
        "application/javascript",
        "application/json",
        "application/jsonl",
        "application/json-seq",
        "application/ld+json",
        "application/manifest+json",
        "application/markdown",
        "application/rtf",
        "application/sql",
        "application/toml",
        "application/x-httpd-php",
        "application/x-javascript",
        "application/x-ndjson",
        "application/x-perl",
        "application/x-php",
        "application/x-python",
        "application/x-python-code",
        "application/x-ruby",
        "application/x-sh",
        "application/x-tex",
        "application/x-www-form-urlencoded",
        "application/x-yaml",
        "application/xhtml+xml",
        "application/xml",
        "application/yaml",
    )

private class DecodedDataUrl(
    val mediaType: String,
    val base64: Boolean,
    val payloadStart: Int,
)

private fun parseDataUrl(raw: String): DecodedDataUrl {
    if (!raw.startsWith("data:", ignoreCase = true)) {
        throw FileDecodeException("File payload is not a data URL")
    }
    val comma = raw.indexOf(',')
    if (comma < 0) throw FileDecodeException("File data URL has no payload separator")
    val metadata = raw.substring(DATA_URL_PREFIX_LENGTH, comma)
    val parameters = metadata.split(';')
    val mediaType = parameters.firstOrNull()?.trim().orEmpty()
    val base64 = parameters.drop(1).any { it.trim().equals("base64", ignoreCase = true) }
    return DecodedDataUrl(mediaType = mediaType, base64 = base64, payloadStart = comma + 1)
}

private fun normalizeMime(mime: String): String = mime.substringBefore(';').trim().lowercase()

private fun isTextMime(mime: String): Boolean =
    mime.startsWith("text/") ||
        mime in TEXT_APPLICATION_MIME_TYPES ||
        mime.endsWith("+json") ||
        mime.endsWith("+xml")

private fun decodePayload(
    payload: String,
    base64: Boolean,
): ByteArray =
    if (base64) {
        try {
            Base64.getDecoder().decode(payload)
        } catch (exception: IllegalArgumentException) {
            throw FileDecodeException("File payload is not valid Base64", exception)
        }
    } else {
        percentDecode(payload)
    }

private fun percentDecode(payload: String): ByteArray {
    val bytes = payload.toByteArray(Charsets.UTF_8)
    var source = 0
    var target = 0
    while (source < bytes.size) {
        if (bytes[source] == '%'.code.toByte()) {
            if (source + 2 >= bytes.size) throw FileDecodeException("File data URL has a truncated escape")
            val high = hexDigit(bytes[source + 1].toInt().toChar())
            val low = hexDigit(bytes[source + 2].toInt().toChar())
            if (high < 0 || low < 0) throw FileDecodeException("File data URL has an invalid escape")
            bytes[target++] = ((high shl 4) or low).toByte()
            source += 3
        } else {
            bytes[target++] = bytes[source++]
        }
    }
    return if (target == bytes.size) bytes else bytes.copyOf(target)
}

private fun hexDigit(char: Char): Int =
    when (char) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        in 'A'..'F' -> char - 'A' + 10
        else -> -1
    }

private fun decodeUtf8(bytes: ByteArray): String =
    try {
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (exception: CharacterCodingException) {
        throw FileDecodeException("File text is not valid UTF-8", exception)
    }

private const val DATA_URL_PREFIX_LENGTH: Int = 5
