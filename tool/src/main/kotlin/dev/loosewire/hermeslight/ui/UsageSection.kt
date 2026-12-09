package dev.loosewire.hermeslight.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.net.GoMeter
import dev.loosewire.hermeslight.net.OpenCodeUsage
import dev.loosewire.hermeslight.net.SyntheticUsage
import dev.loosewire.hermeslight.net.UsageDocument
import dev.loosewire.hermeslight.net.UsageText
import dev.loosewire.hermeslight.net.parseQuotas
import dev.loosewire.hermeslight.net.usagePercentText
import dev.loosewire.hermeslight.ui.common.FocusRow
import dev.loosewire.hermeslight.ui.common.RuleLine
import java.util.Locale

/**
 * Settings' usage section. [document] and [fetchedAt] are the last successful read; [failure] is
 * the one line for the latest failed refresh, kept beside the cached values rather than replacing
 * them. Nothing here polls: the age is a pure function of the render clock.
 */
data class UsageUi(
    val document: UsageDocument? = null,
    val fetchedAt: Long? = null,
    val failure: String? = null,
    val refreshing: Boolean = false,
)

/** Reads the persisted document back at startup; an unreadable cache is simply no cache. */
internal fun cachedUsage(prefs: Prefs?): UsageUi {
    val fetchedAt = prefs?.usageFetchedAt?.takeIf { it > 0L } ?: return UsageUi()
    val payload = prefs.usageJson?.takeIf { it.isNotBlank() } ?: return UsageUi()
    val document = runCatching { parseQuotas(payload) }.getOrNull() ?: return UsageUi()
    return UsageUi(document = document, fetchedAt = fetchedAt)
}

internal data class UsageLine(
    val text: String,
    val primary: Boolean = false,
)

internal data class UsageLines(
    val synthetic: List<UsageLine>,
    val go: List<UsageLine>,
    val status: String,
    val stale: Boolean,
)

/** Every visible line of the section, computed once from the cached document and one clock read. */
internal fun usageLines(
    usage: UsageUi,
    now: Long,
): UsageLines {
    val age = usage.fetchedAt?.let { UsageText.age(now, it) }
    val status =
        when {
            usage.document == null && usage.failure != null -> usage.failure
            usage.document == null ->
                if (usage.refreshing) "Refreshing usage…" else "Press refresh"
            usage.failure != null -> listOfNotNull(usage.failure, age).joinToString(" · ")
            usage.refreshing ->
                listOfNotNull("Refreshing usage…", age?.let { "updated $it" }).joinToString(" · ")
            age != null -> "Updated $age"
            else -> "Press refresh"
        }
    return UsageLines(
        synthetic = syntheticLines(usage.document?.synthetic, now),
        go = goLines(usage.document?.opencode, now),
        status = status,
        stale = usage.document != null && usage.fetchedAt != null && UsageText.isStale(now, usage.fetchedAt),
    )
}

private fun syntheticLines(
    synthetic: SyntheticUsage?,
    now: Long,
): List<UsageLine> {
    val header = UsageLine("Synthetic", primary = true)
    if (synthetic == null) return listOf(header, UsageLine("not reported"))
    if (!synthetic.ok) return listOf(header, UsageLine(synthetic.error?.takeIf { it.isNotBlank() } ?: "unavailable"))

    val lines = mutableListOf(header)
    lines +=
        UsageLine(
            when {
                synthetic.percentRemaining != null -> "${usagePercentText(synthetic.percentRemaining)} left"
                synthetic.remainingCredits != null && synthetic.maxCredits != null ->
                    "${creditText(synthetic.remainingCredits)} of ${creditText(synthetic.maxCredits)} credits left"
                synthetic.remainingCredits != null -> "${creditText(synthetic.remainingCredits)} credits left"
                else -> "percent unknown"
            },
        )
    synthetic.nextRegenAt?.let { regenAt ->
        val whenText = UsageText.countdown(now, regenAt)
        val tick =
            if (synthetic.nextRegenPercent != null) {
                "next +${usagePercentText(synthetic.nextRegenPercent)} in $whenText"
            } else {
                "next tick in $whenText"
            }
        val fullAt = UsageText.fullRegenAt(regenAt, synthetic.percentRemaining, synthetic.nextRegenPercent)
        lines += UsageLine(if (fullAt != null) "$tick · full in ${UsageText.countdown(now, fullAt)}" else tick)
    }
    // The reset entitlement is a fact about the plan, never a control and never a counter.
    synthetic.renewsAt?.let { lines += UsageLine("renews ${UsageText.timestamp(it)}") }
    return lines
}

private fun goLines(
    opencode: OpenCodeUsage?,
    now: Long,
): List<UsageLine> {
    val header = UsageLine("OpenCode Go", primary = true)
    if (opencode == null) return listOf(header, UsageLine("not reported"))
    if (!opencode.ok) return listOf(header, UsageLine(opencode.error?.takeIf { it.isNotBlank() } ?: "unavailable"))
    return listOf(header) +
        listOf(
            goMeterLine("5-hour", opencode.rolling, now),
            goMeterLine("weekly", opencode.weekly, now),
            goMeterLine("monthly", opencode.monthly, now),
        ).map { UsageLine(it) }
}

/** An absent meter reads as unknown; a silent payload never becomes `0% used`. */
private fun goMeterLine(
    label: String,
    meter: GoMeter?,
    now: Long,
): String {
    if (meter == null) return "$label unknown"
    val status = meter.status?.trim()?.takeIf { it.isNotEmpty() }
    val providerOk = status == null || status.equals("ok", ignoreCase = true)
    val parts = mutableListOf<String>()
    parts +=
        when {
            meter.percentUsed != null -> "$label ${usagePercentText(meter.percentUsed)} used"
            status != null && !providerOk -> "$label $status"
            else -> "$label unknown"
        }
    if (!providerOk && meter.percentUsed != null) parts += requireNotNull(status)
    meter.resetsAt?.let { resetsAt ->
        val whenText = UsageText.countdown(now, resetsAt)
        parts += if (whenText == "now") "resets now" else "resets in $whenText"
    }
    return parts.joinToString(" · ")
}

private fun creditText(value: Double): String = String.format(Locale.US, "%.2f", value)

/**
 * The values block of the Usage section: both providers separated by rules, then the one status
 * line. It is one wheel row so the values can be scrolled to, but it is not actionable.
 */
@Composable
internal fun UsageValues(
    usage: UsageUi,
    focused: Boolean,
    now: Long,
) {
    val colors = LightThemeTokens.colors
    val lines = usageLines(usage, now)
    val ink = if (lines.stale) colors.contentSecondary else colors.content
    FocusRow(focused = focused) {
        lines.synthetic.forEach { line -> UsageLineText(line, ink) }
        RuleLine()
        lines.go.forEach { line -> UsageLineText(line, ink) }
        RuleLine()
        LightText(
            text = lines.status,
            variant = LightTextVariant.Superfine,
            color = if (usage.failure != null) colors.content else colors.contentSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun UsageLineText(
    line: UsageLine,
    ink: Color,
) {
    LightText(
        text = line.text,
        variant = if (line.primary) LightTextVariant.Copy else LightTextVariant.Superfine,
        color = ink,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
