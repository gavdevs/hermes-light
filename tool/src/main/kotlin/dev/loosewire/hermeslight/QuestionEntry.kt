package dev.loosewire.hermeslight

/** Editor routing metadata only; never a draft or transcript answer. */
internal data class QuestionEntry(
    val action: String,
    val question: String,
    val secure: Boolean,
)

/** A card's unfinished editor answers live only here, until one submit or cancellation. */
internal class QuestionEntryFlow(
    val entries: List<QuestionEntry>,
) {
    private val answers = mutableMapOf<String, CharArray>()
    private var closed = false

    fun record(
        entry: QuestionEntry,
        value: String,
    ) {
        if (closed) return
        answers.put(entry.action, value.toCharArray())?.fill('\u0000')
    }

    fun submit(send: (Map<String, String>) -> Unit) {
        if (closed) return
        try {
            send(answers.mapValues { (_, chars) -> String(chars) })
        } finally {
            clear()
        }
    }

    fun clear() {
        answers.values.forEach { it.fill('\u0000') }
        answers.clear()
        closed = true
    }
}
