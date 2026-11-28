package dev.loosewire.hermeslight.ui

internal fun ThreadMessageUi.toolSummary(): String {
    title?.takeIf { it.isNotBlank() }?.let { return it }
    val name = toolName?.takeIf { it.isNotBlank() } ?: "tool"
    val outcome = toolOutcome?.takeIf { it.isNotBlank() } ?: "unknown"
    return "· $name — $outcome"
}

/** The dim block caption: the tool name, with its outcome still visible while collapsed. */
internal fun ThreadMessageUi.toolCaption(): String {
    val name = toolName?.takeIf { it.isNotBlank() }?.uppercase() ?: "TOOL"
    val outcome = toolOutcome?.takeIf { it.isNotBlank() }?.uppercase()
    return if (outcome == null) name else "$name · $outcome"
}

/** The full tool text before the block clamps it; the summary keeps an empty body honest. */
internal fun ThreadMessageUi.toolOutput(): String =
    expandableText?.takeIf { it.isNotBlank() }
        ?: body.takeIf { it.isNotBlank() }
        ?: toolSummary()

/** The full reasoning body before the block clamps it. */
internal fun ThreadMessageUi.reasoningText(): String = expandableText?.takeIf { it.isNotBlank() } ?: body
