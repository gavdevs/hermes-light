package dev.loosewire.hermeslight.ui

/**
 * An editable draft, not a saved profile; Test connection submits exactly the displayed value.
 * The gateway listens on 9120 and speaks TLS only, so the default carries the `https` scheme —
 * an `http://` address on that port is refused by the listener ("Client sent an HTTP request to
 * an HTTPS server"). The host is a placeholder: a real server is reached by its own DNS name,
 * because the served certificate matches that name and not a bare IP.
 */
internal const val DEFAULT_ENDPOINT = "https://127.0.0.1:9120"
