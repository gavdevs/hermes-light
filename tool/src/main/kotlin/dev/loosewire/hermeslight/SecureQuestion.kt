/*
 * Copyright 2026 LooseWireDev
 *
 * Shared credential-question classification for live prompts and tool cards.
 */
package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.net.ClarifyQuestion
import dev.loosewire.hermeslight.net.booleanOrNull
import dev.loosewire.hermeslight.net.stringOrNull
import kotlinx.serialization.json.JsonObject

/** The only representation of a submitted secure answer that may enter state or text. */
internal const val SECURE_ANSWER_MASK: String = "•••• sent"

private val secureInputTypes = setOf("password", "token", "secret")
private val secureWords = Regex("(?i)\\b(?:password|token)\\b")

/**
 * A clarify question asks for a secret when the payload says so explicitly, names a secret input
 * type, or asks for a password/token in its text. Explicit flags win even when the wording is
 * generic. The source object may be the question body, the request body, or null for a model
 * constructed without one.
 */
internal fun secureQuestion(
    text: String?,
    source: JsonObject? = null,
): Boolean {
    if (source != null) {
        if (source.booleanOrNull("secret") == true ||
            source.booleanOrNull("secure") == true ||
            source.booleanOrNull("sensitive") == true
        ) {
            return true
        }
        val type = source.stringOrNull("type")?.trim()?.lowercase()
        val inputType = source.stringOrNull("input_type")?.trim()?.lowercase()
        if (type in secureInputTypes || inputType in secureInputTypes) return true
    }
    return text?.let { secureWords.containsMatchIn(it) } == true
}

/** Masks a non-empty locked or settled answer for a secure question; skips stay skips. */
internal fun redactSecureAnswers(
    questions: List<ClarifyQuestion>,
    answers: Map<String, String>,
): Map<String, String> {
    if (answers.isEmpty() || questions.none { it.secure }) return answers
    val secureIds = questions.filter { it.secure }.map { it.id }.toSet()
    return answers.mapValues { (questionId, answer) ->
        if (questionId in secureIds && answer.isNotEmpty()) SECURE_ANSWER_MASK else answer
    }
}
