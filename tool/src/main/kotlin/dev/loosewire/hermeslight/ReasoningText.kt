/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light.
 */
package dev.loosewire.hermeslight

/**
 * The gateway's thinking channel opens each model call with a rotating status line such as
 * `(-_-) formulating...`. That line is generation chrome, not model reasoning: it must never be
 * stored as a trace or mistaken for one when the turn ends.
 */
private val GATEWAY_REASONING_STATUS =
    Regex(
        "^\\s*(?:(?:\\([^)\\n]{1,24}\\)\\S{0,6}|[^\\s.]{1,16})\\s+)?" +
            "(?:processing|thinking|reasoning|analyzing|pondering|contemplating|musing|cogitating|" +
            "ruminating|deliberating|mulling|reflecting|computing|synthesizing|formulating|brainstorming)" +
            "(?:\\.{3}|…)\\s*",
        RegexOption.IGNORE_CASE,
    )

/**
 * Reasoning text without the gateway's leading status line. A trace that carried only that
 * placeholder becomes empty, while reasoning streamed after it is retained verbatim.
 */
internal fun reasoningWithoutStatus(text: String?): String {
    if (text.isNullOrEmpty()) return ""
    var current: String = text
    while (true) {
        val stripped = current.replace(GATEWAY_REASONING_STATUS, "")
        if (stripped == current) return current.trim()
        current = stripped
    }
}

/**
 * True when the whole payload is only the gateway's thinking spinner. The gateway sends that
 * chrome on its thinking channel once per model call and clears it with an empty frame; it must
 * never be stored as model reasoning or stacked across tool iterations.
 */
internal fun isGatewayReasoningStatus(text: String?): Boolean = !text.isNullOrBlank() && reasoningWithoutStatus(text).isEmpty()

/**
 * Picks the trace to keep when the dashboard exposes more than one reasoning projection. A genuine
 * trace always wins over a candidate that carries only the streamed status placeholder, so a stale
 * `display_reasoning` projection cannot hide the final raw reasoning. Among genuine candidates the
 * first one stays authoritative.
 */
internal fun preferredReasoning(
    primary: String?,
    fallback: String?,
): String? {
    if (!primary.isNullOrBlank() && !isGatewayReasoningStatus(primary)) return primary
    if (!fallback.isNullOrBlank() && !isGatewayReasoningStatus(fallback)) return fallback
    return primary?.takeIf { it.isNotBlank() } ?: fallback?.takeIf { it.isNotBlank() }
}

/**
 * The reasoning a stored message should expose. A dashboard projection is authoritative, including
 * one that is intentionally empty; only a projection that carries the streaming status placeholder
 * is ignored in favour of the raw trace stored beside it.
 */
internal fun storedReasoning(
    display: String?,
    raw: String?,
    alternative: String?,
): String? {
    if (display != null && !isGatewayReasoningStatus(display)) return display.takeIf { it.isNotBlank() }
    return preferredReasoning(raw, alternative)?.takeIf { it.isNotBlank() }
}

/**
 * What the live reasoning row may show. A real trace replaces the status line; the bare placeholder
 * stays visible only while its turn is genuinely active, and disappears once that turn settles.
 */
internal fun liveReasoningBody(
    reasoning: String,
    active: Boolean,
): String? {
    val trace = reasoningWithoutStatus(reasoning)
    if (trace.isNotEmpty()) return trace
    return reasoning.trim().takeIf { it.isNotEmpty() && active }
}
