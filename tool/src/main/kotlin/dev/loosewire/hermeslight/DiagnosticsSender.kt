package dev.loosewire.hermeslight

internal const val DIAGNOSTICS_SESSION_TITLE = "Hermes Light diagnostics"

/** A deliberate send creates at most one target; failures never trigger another turn automatically. */
internal class DiagnosticsSender(
    private val find: () -> String?,
    private val create: suspend (String) -> String,
    private val submit: suspend (String, String) -> Boolean,
) {
    private var session: String? = null

    suspend fun send(report: String): Boolean {
        val target = session ?: (find() ?: create(DIAGNOSTICS_SESSION_TITLE)).also { session = it }
        return submit(target, report)
    }
}
