# Reconnect recovery and deterministic scroll entry

## Scope

Implement workstream A before B for Hermes Light 0.6.1 (124).

### A — Reconnect

- Keep the shared REST timeouts; configure a 20-second WebSocket heartbeat for shared and isolated clients.
- Treat rejected sign-in as recoverable: retry after 30, 60, 120, then 300 seconds repeatedly; re-probe and refresh credentials on every dial. Reset retry counters on gateway.ready.
- Foreground and default-network availability immediately retry a stored target, except after manual disconnect. Cancel stale generations and timers.
- Show `sign-in rejected — retrying` and retain an explicit Reconnect action.

### B — Scroll

- Every thread entry opens at the newest message, including bot and phone-created chats. Refresh/reconnect/turn completion follow the tail only while attached.
- A square SDK jump-to-latest control appears only while detached, supports wheel activation, and never requests composer focus.
- Sessions and Bots open and return at index zero. Scrolling never wraps at either boundary.

## Verification

Add behavioral coverage for transport, authentication ladders, lifecycle/network/manual-disconnect ordering and scroll policy. Run ktlintCheck, checkColorLiterals, scripts/check-square-corners.sh, :tool:testDebugUnitTest and :tool:assembleDebug with the supplied local JDKs. No push, ADB or emulator; LP3 visual/physical-wheel acceptance remains unverified. Append results to evidence.md and sync implemented requirements after verification.
