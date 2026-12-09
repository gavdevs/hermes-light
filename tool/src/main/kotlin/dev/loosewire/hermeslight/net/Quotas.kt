/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Dashboard quota document for the Settings usage panel.
 */
package dev.loosewire.hermeslight.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * One dashboard quota document. Both providers are optional on the wire so a payload that omits
 * one never blanks the other; an absent meter stays null rather than becoming a fabricated zero.
 */
data class UsageDocument(
    val fetchedAt: Long? = null,
    val synthetic: SyntheticUsage? = null,
    val opencode: OpenCodeUsage? = null,
)

/** Synthetic's weekly remainder; [ok] false carries [error] as the whole provider report. */
data class SyntheticUsage(
    val ok: Boolean = true,
    val percentRemaining: Double? = null,
    val nextRegenAt: Long? = null,
    val nextRegenPercent: Double? = null,
    val renewsAt: Long? = null,
    val remainingCredits: Double? = null,
    val maxCredits: Double? = null,
    val fetchedAt: Long? = null,
    val error: String? = null,
)

/** OpenCode Go's three windows; a meter the payload omits stays null. */
data class OpenCodeUsage(
    val ok: Boolean = true,
    val rolling: GoMeter? = null,
    val weekly: GoMeter? = null,
    val monthly: GoMeter? = null,
    val fetchedAt: Long? = null,
    val error: String? = null,
)

/** One Go window; [status] is the provider's own word (`ok`, `rate-limited`, …). */
data class GoMeter(
    val status: String? = null,
    val percentUsed: Double? = null,
    val resetsAt: Long? = null,
)

/** The chassis response was not a quota document; the panel shows one honest line instead. */
class UsagePayloadException(
    cause: Throwable? = null,
) : Exception("Unexpected usage payload", cause)

/** One refresh outcome. Failures are already worded for the panel, never as fabricated values. */
sealed interface UsageFetch {
    data class Loaded(
        val document: UsageDocument,
        val payload: String,
    ) : UsageFetch

    data class Failed(
        val line: String,
    ) : UsageFetch
}

/** The one-line failure taxonomy from the change design. */
object UsageFailure {
    const val PLUGIN_MISSING = "Usage plugin not installed"
    const val REJECTED = "Dashboard rejected the request"
    const val UNREACHABLE = "Dashboard unreachable"
    const val UNEXPECTED = "Unexpected usage payload"
}

/** Maps a REST failure from the quota route onto the panel's line for that cause. */
internal fun usageFailureLine(error: ApiException): String =
    when {
        error.httpCode == 404 -> UsageFailure.PLUGIN_MISSING
        error.kind == ApiErrorKind.UNAUTHORIZED -> UsageFailure.REJECTED
        error.kind == ApiErrorKind.NETWORK -> UsageFailure.UNREACHABLE
        error.kind == ApiErrorKind.INVALID_RESPONSE -> UsageFailure.UNEXPECTED
        error.httpCode != null -> "Dashboard error (HTTP ${error.httpCode})"
        else -> UsageFailure.UNREACHABLE
    }

/**
 * Strict decode of the quota envelope, tolerant of the values the dashboard encodes as either a
 * string or a number. A body that is not a quota document raises [UsagePayloadException]
 * rather than yielding an empty panel.
 */
internal fun parseQuotas(
    body: String,
    json: Json = hermesJson,
): UsageDocument {
    val wire =
        try {
            json.decodeFromString<QuotaEnvelopeWire>(body)
        } catch (error: Exception) {
            throw UsagePayloadException(error)
        }
    if (wire.synthetic == null && wire.opencode == null && wire.fetchedAt == null) {
        throw UsagePayloadException()
    }
    return UsageDocument(
        fetchedAt = wire.fetchedAt.asEpochMillisOrNull(),
        synthetic = wire.synthetic?.toModel(),
        opencode = wire.opencode?.toModel(),
    )
}

@Serializable
private data class QuotaEnvelopeWire(
    val fetchedAt: JsonElement? = null,
    val synthetic: SyntheticWire? = null,
    val opencode: OpenCodeWire? = null,
)

@Serializable
private data class SyntheticWire(
    val ok: JsonElement? = null,
    val percentRemaining: JsonElement? = null,
    val nextRegenAt: JsonElement? = null,
    val nextRegenPercent: JsonElement? = null,
    val renewsAt: JsonElement? = null,
    val remainingCredits: JsonElement? = null,
    val maxCredits: JsonElement? = null,
    val fetchedAt: JsonElement? = null,
    val error: JsonElement? = null,
)

@Serializable
private data class OpenCodeWire(
    val ok: JsonElement? = null,
    val rolling: GoMeterWire? = null,
    val weekly: GoMeterWire? = null,
    val monthly: GoMeterWire? = null,
    val fetchedAt: JsonElement? = null,
    val error: JsonElement? = null,
)

@Serializable
private data class GoMeterWire(
    val status: JsonElement? = null,
    val percent: JsonElement? = null,
    val resetsAt: JsonElement? = null,
)

private fun SyntheticWire.toModel(): SyntheticUsage {
    val reason = error.asReasonOrNull()
    return SyntheticUsage(
        ok = ok.asLenientBooleanOrNull() ?: reason.isNullOrBlank(),
        percentRemaining = percentRemaining.asDoubleOrNull(),
        nextRegenAt = nextRegenAt.asEpochMillisOrNull(),
        nextRegenPercent = nextRegenPercent.asDoubleOrNull(),
        renewsAt = renewsAt.asEpochMillisOrNull(),
        remainingCredits = remainingCredits.asCreditOrNull(),
        maxCredits = maxCredits.asCreditOrNull(),
        fetchedAt = fetchedAt.asEpochMillisOrNull(),
        error = reason,
    )
}

private fun OpenCodeWire.toModel(): OpenCodeUsage {
    val reason = error.asReasonOrNull()
    return OpenCodeUsage(
        ok = ok.asLenientBooleanOrNull() ?: reason.isNullOrBlank(),
        rolling = rolling?.toModel(),
        weekly = weekly?.toModel(),
        monthly = monthly?.toModel(),
        fetchedAt = fetchedAt.asEpochMillisOrNull(),
        error = reason,
    )
}

private fun GoMeterWire.toModel(): GoMeter =
    GoMeter(
        status = status.asReasonOrNull(),
        percentUsed = percent.asDoubleOrNull(),
        resetsAt = resetsAt.asEpochMillisOrNull(),
    )

private fun JsonElement?.asReasonOrNull(): String? = asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }

/** Credit amounts arrive as numbers or `"$12.34"` strings in the legacy Synthetic shape. */
private fun JsonElement?.asCreditOrNull(): Double? =
    asDoubleOrNull()
        ?: scalarTextOrNull()
            ?.trim()
            ?.removePrefix("$")
            ?.replace(",", "")
            ?.toDoubleOrNull()

/** Pure formatting and freshness helpers, so the panel does no arithmetic in composables. */
object UsageText {
    /** The panel re-fetches eagerly in the background, but renders cached values as stale past this. */
    const val FRESH_MS: Long = 5 * 60 * 1000L

    /** Synthetic's published regeneration cadence: one tick every 202 minutes. */
    private const val REGEN_TICK_MS: Long = 202 * 60 * 1000L

    private const val MINUTE_MS = 60 * 1000L
    private const val DAY_MINUTES = 24 * 60L

    private val TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("MMM d HH:mm", Locale.US)

    /** A clock that went backwards is not stale; it just means the age cannot be trusted upward. */
    fun isStale(
        now: Long,
        fetchedAt: Long,
    ): Boolean = now >= fetchedAt && now - fetchedAt >= FRESH_MS

    /** `2m ago`, `3h 12m ago`, `4d 2h ago`; under a minute reads `just now`. */
    fun age(
        now: Long,
        fetchedAt: Long,
    ): String {
        val minutes = (now - fetchedAt).coerceAtLeast(0) / MINUTE_MS
        if (minutes < 1) return "just now"
        return "${span(minutes)} ago"
    }

    /** `now`, `<1m`, `6m`, `3h 12m`, `4d 2h`. */
    fun countdown(
        now: Long,
        target: Long,
    ): String {
        val remaining = target - now
        if (remaining <= 0) return "now"
        val minutes = remaining / MINUTE_MS
        if (minutes < 1) return "<1m"
        return span(minutes)
    }

    /**
     * When the entitlement is whole again: the next tick plus one 202-minute tick per remaining
     * step. Null whenever the payload does not state the step, so no `+2%` is ever invented.
     */
    fun fullRegenAt(
        nextRegenAt: Long?,
        percentRemaining: Double?,
        step: Double?,
    ): Long? {
        if (nextRegenAt == null || percentRemaining == null || step == null || step <= 0.0) return null
        val remaining = (100.0 - percentRemaining).coerceAtLeast(0.0)
        val ticks = ceil(remaining / step).toLong()
        return nextRegenAt + (ticks - 1).coerceAtLeast(0) * REGEN_TICK_MS
    }

    /** A renewal timestamp rendered as a fact in the device's own zone. */
    fun timestamp(
        epochMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = TIMESTAMP_FORMAT.withZone(zone).format(Instant.ofEpochMilli(epochMillis))

    private fun span(minutes: Long): String {
        val days = minutes / DAY_MINUTES
        val hours = (minutes % DAY_MINUTES) / 60
        val rest = minutes % 60
        return when {
            days > 0 -> if (hours > 0) "${days}d ${hours}h" else "${days}d"
            hours > 0 -> if (rest > 0) "${hours}h ${rest}m" else "${hours}h"
            else -> "${rest}m"
        }
    }
}

/** One decimal where needed, whole numbers without: `11.9%`, `0%`, `59%`. */
internal fun usagePercentText(value: Double): String {
    val rounded = (value * 10).roundToLong() / 10.0
    return if (rounded == rounded.toLong().toDouble()) {
        "${rounded.toLong()}%"
    } else {
        String.format(Locale.US, "%.1f%%", rounded)
    }
}
