package dev.loosewire.hermeslight.net

import dev.loosewire.hermeslight.data.Profile

/** Re-probe on every replacement socket; never reuse a spent ticket or an expired cookie. */
internal suspend fun refreshLiveCredential(
    auth: Auth,
    endpoint: Endpoint,
    authParam: WsAuthParam,
    saved: Profile,
): String =
    when (val probe = auth.probe(endpoint)) {
        is ProbeResult.Failed -> error(probe.error.message)
        is ProbeResult.Open -> {
            check(authParam == WsAuthParam.TOKEN) { "Dashboard sign-in mode changed — reconnect in Setup" }
            probe.token ?: saved.token?.takeIf { it.isNotBlank() }
                ?: error("Dashboard did not provide a token; paste one in Setup")
        }
        is ProbeResult.Gated -> {
            check(authParam == WsAuthParam.TICKET) { "Dashboard requires password sign-in — reconnect in Setup" }
            when (val ticket = auth.mintWsTicket(endpoint)) {
                is TicketResult.Success -> ticket.ticket
                is TicketResult.Failed -> {
                    val failure = ticket.error
                    if (failure !is AuthError.Http || (failure.code != 401 && failure.code != 403)) error(failure.message)
                    val provider =
                        probe.providers.firstOrNull { it.supportsPassword }?.name
                            ?: error("Dashboard has no supported password sign-in provider")
                    when (val login = auth.signIn(endpoint, saved.username.orEmpty(), saved.password.orEmpty(), provider)) {
                        is SignInResult.Success -> login.ticket
                        is SignInResult.Failed -> error(login.error.message)
                    }
                }
            }
        }
    }
