/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Attachment upload contracts and staging paths follow Hermes Mobile
 * (https://github.com/Hy4ri/hermes-mobile), licensed under the Apache
 * License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.decodeFromString
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.UUID

/**
 * Uploads one composer attachment and returns the gateway-visible path an attach RPC can use.
 *
 * Photos go to `POST api/chat/image-upload`, which writes into the profile's images directory and
 * owns the file afterwards. Other files go to `POST api/files/upload` under a unique directory in
 * the dashboard's managed-files root; the root is discovered with `GET api/files` because the
 * upload route only accepts a relative path when that root is locked.
 *
 * The request body streams the Base64 data URL straight into OkHttp's sink, so a large attachment
 * is never copied into a byte array. Requests are one-shot: a failed write is reported, not
 * silently replayed.
 */
internal class AttachmentUpload(
    client: OkHttpClient,
    private val tokenProvider: () -> String?,
) {
    // Same cookie jar and connection pool as the app client, but a failed write is never replayed.
    private val client: OkHttpClient = client.newBuilder().retryOnConnectionFailure(false).build()

    suspend fun upload(
        endpoint: Endpoint,
        profile: String?,
        photo: Boolean,
        name: String,
        mimeType: String,
        open: () -> InputStream,
    ): String {
        val type = mimeType.trim().ifEmpty { DEFAULT_MIME_TYPE }
        val url =
            if (photo) {
                endpoint.buildUrl(
                    PHOTO_PATH,
                    mapOf("profile" to profile?.takeIf { it.isNotBlank() }),
                )
            } else {
                endpoint.buildUrl(FILE_PATH, emptyMap())
            }
        val fileName = safeFileName(name)
        val stagePath = if (photo) null else stagingPath(managedRoot(endpoint), fileName)
        val body =
            DataUrlRequestBody(
                fieldName = if (photo) "filename" else "path",
                fieldValue = if (photo) name else requireNotNull(stagePath),
                overwrite = if (photo) null else false,
                mimeType = type,
                open = open,
            )
        val response = send(url, body, file = !photo)
        return uploadPath(response, photo)
    }

    /** Managed-files root from the same listing the reference mobile client stages under. */
    private suspend fun managedRoot(endpoint: Endpoint): String {
        val response = send(endpoint.buildUrl(FILES_PATH, emptyMap()), null, file = true)
        val wire = decode<ManagedFilesWire>(response)
        val root =
            wire.lockedRoot?.trim()?.takeIf { it.isNotEmpty() }
                ?: wire.path?.trim()?.takeIf { it.isNotEmpty() }
                ?: wire.root?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw ApiException(
                    message = "Dashboard did not report a files root",
                    kind = ApiErrorKind.INVALID_RESPONSE,
                )
        return root.trimEnd('/', '\\')
    }

    private fun stagingPath(
        root: String,
        fileName: String,
    ): String {
        val directory = "$STAGING_DIRECTORY/${UUID.randomUUID()}/$fileName"
        return if (root.isEmpty()) "/$directory" else "$root/$directory"
    }

    private suspend fun send(
        url: HttpUrl,
        body: RequestBody?,
        file: Boolean,
    ): String {
        val builder =
            Request
                .Builder()
                .url(url)
                .header("Accept", "application/json")
        if (body == null) {
            builder.get()
        } else {
            builder.post(body)
        }
        tokenProvider()?.takeIf { it.isNotBlank() }?.let { token ->
            builder.header("Authorization", "Bearer $token")
        }
        return try {
            client.newCall(builder.build()).awaitResponse().use { response ->
                val text = response.readBody()
                if (!response.isSuccessful) throw httpError(response.code, file)
                text
            }
        } catch (exception: AttachmentSourceException) {
            throw ApiException(
                message = "Attachment unavailable — pick it again",
                kind = ApiErrorKind.UNSUPPORTED,
                cause = exception,
            )
        } catch (exception: IOException) {
            throw ApiException(
                message = "Dashboard unreachable — check address",
                kind = ApiErrorKind.NETWORK,
                cause = exception,
            )
        }
    }

    private fun uploadPath(
        body: String,
        photo: Boolean,
    ): String {
        val wire = decode<UploadWire>(body)
        if (wire.ok != true) {
            throw ApiException(
                message = "Dashboard did not accept the upload",
                kind = ApiErrorKind.INVALID_RESPONSE,
            )
        }
        val path =
            wire.path?.trim()?.takeIf { it.isNotEmpty() }
                ?: wire.entry
                    ?.path
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: throw ApiException(
                    message = if (photo) "Dashboard returned no image path" else "Dashboard returned no file path",
                    kind = ApiErrorKind.INVALID_RESPONSE,
                )
        return path
    }

    private inline fun <reified T> decode(body: String): T =
        try {
            hermesJson.decodeFromString<T>(body)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            throw ApiException(
                message = "Dashboard returned an unexpected response",
                kind = ApiErrorKind.INVALID_RESPONSE,
                cause = exception,
            )
        }

    private fun httpError(
        code: Int,
        file: Boolean,
    ): ApiException {
        if (file && (code == 404 || code == 405)) {
            return ApiException(
                message = FILE_UPLOAD_UNAVAILABLE,
                kind = ApiErrorKind.UNSUPPORTED,
                httpCode = code,
            )
        }
        val kind = if (code == 401 || code == 403) ApiErrorKind.UNAUTHORIZED else ApiErrorKind.HTTP
        val message =
            when {
                code == 401 || code == 403 -> "Sign-in expired — reconnect from Setup"
                code == 404 -> "Not found on the dashboard (HTTP 404)"
                code == 413 -> "Attachment is too large for the dashboard"
                code == 429 -> "Dashboard busy — try again"
                code in 500..599 -> "Dashboard error (HTTP $code)"
                else -> "Dashboard returned HTTP $code"
            }
        return ApiException(message = message, kind = kind, httpCode = code)
    }

    private companion object {
        const val PHOTO_PATH = "api/chat/image-upload"
        const val FILE_PATH = "api/files/upload"
        const val FILES_PATH = "api/files"
        const val STAGING_DIRECTORY = ".hermes-light-uploads"
        const val DEFAULT_MIME_TYPE = "application/octet-stream"
        const val FILE_UPLOAD_UNAVAILABLE = "file upload unavailable on this dashboard"
    }
}

/** A single path segment, keeping the user's name but never a path or a traversal component. */
private fun safeFileName(name: String): String {
    val base =
        name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\x00-\\x1f]"), "_")
            .trim()
    return if (base.isEmpty() || base == "." || base == "..") "attachment" else base
}

/** `{"<field>": …, "data_url": "data:<mime>;base64,…"[, "overwrite": false]}`, Base64 while writing. */
private class DataUrlRequestBody(
    private val fieldName: String,
    private val fieldValue: String,
    private val overwrite: Boolean?,
    private val mimeType: String,
    private val open: () -> InputStream,
) : RequestBody() {
    override fun contentType(): MediaType? = "application/json".toMediaTypeOrNull()

    override fun isOneShot(): Boolean = true

    override fun writeTo(sink: BufferedSink) {
        try {
            writeJson(sink)
        } catch (exception: IOException) {
            throw exception
        } catch (exception: Exception) {
            // OkHttp reports only IOException from a body writer; never leave the call waiting.
            throw IOException("Attachment unavailable", exception)
        }
    }

    private fun writeJson(sink: BufferedSink) {
        openSource().use { source ->
            sink.writeUtf8("{\"" + fieldName + "\":")
            sink.writeUtf8(hermesJson.encodeToString(String.serializer(), fieldValue))
            sink.writeUtf8(",\"data_url\":")
            val prefix = "data:$mimeType;base64,"
            // The encoder writes the closing quote when the Base64 stream finishes.
            sink.writeUtf8(hermesJson.encodeToString(String.serializer(), prefix).dropLast(1))
            Base64.getEncoder().wrap(KeepOpenOutputStream(sink.outputStream())).use { encoded ->
                source.copyTo(encoded)
            }
            sink.writeUtf8("\"")
            if (overwrite != null) sink.writeUtf8(",\"overwrite\":$overwrite")
            sink.writeUtf8("}")
        }
    }

    /** A lost content grant is local input failure, not a dashboard transport failure. */
    private fun openSource(): InputStream =
        try {
            open()
        } catch (exception: Exception) {
            throw AttachmentSourceException(exception)
        }
}

/** Source open failed, usually because the picker's temporary grant is gone. */
private class AttachmentSourceException(
    cause: Throwable,
) : IOException("Attachment unavailable", cause)

/** The Base64 encoder closes its target to flush padding; the sink must stay open. */
private class KeepOpenOutputStream(
    private val target: OutputStream,
) : OutputStream() {
    override fun write(b: Int) = target.write(b)

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) = target.write(b, off, len)

    override fun flush() = target.flush()

    override fun close() = target.flush()
}

@Serializable
private data class ManagedFilesWire(
    val path: String? = null,
    val root: String? = null,
    @SerialName("locked_root") val lockedRoot: String? = null,
)

@Serializable
private data class UploadWire(
    val ok: Boolean? = null,
    val path: String? = null,
    val entry: UploadEntryWire? = null,
)

@Serializable
private data class UploadEntryWire(
    val path: String? = null,
)
