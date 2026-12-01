# Connection and scroll

## ADDED Requirements

### Requirement: Live connection recovery

The client SHALL configure a 20-second WebSocket ping interval and route missed-pong failure through generation-fenced transport recovery. REST connect/read/write timeouts SHALL remain unchanged. Ordinary reconnect delay SHALL remain bounded by configuration and reset after gateway.ready.

Authentication rejection SHALL remain retryable after 30, 60, 120, then 300 seconds repeatedly. Each replacement dial SHALL probe dashboard status and obtain a current token or newly minted ticket, renewing an expired password-login cookie when necessary. Foreground recovery SHALL immediately clear rejected state. Automatic recovery SHALL never override manual disconnect, background suspension, or a missing target.

The status SHALL show `sign-in rejected — retrying`. Menu and Setup SHALL expose explicit Reconnect actions.

Network availability SHALL immediately retry an unconnected stored target and reset the retry ladder. The app SHALL use the SDK sealed-context default-network callback, including handovers between networks with identical status.

### Requirement: Deterministic entry

Every normal, bot, and phone-created thread SHALL initially show its newest message rather than a saved reading anchor. An attached reader SHALL remain at latest after transcript replacement, reconnect, streaming growth, and turn completion. A detached reader SHALL retain its current reading anchor instead of being pulled to latest by new content.

Sessions and Bots SHALL start and return at index zero, independent of selected-row identity or prior viewport position. Search and action-sheet state within a currently open Sessions screen MAY retain a local reading anchor.

### Requirement: Explicit jump to latest

A detached reader SHALL expose a compact square-framed SDK control with accessible jump-to-latest labeling. Touch and explicit wheel activation SHALL jump to the newest message and resume tail following. The control SHALL disappear at the bottom, SHALL never request focus on appearance, and SHALL not replace composer typing focus. Neither transcript nor list boundary SHALL wrap to the opposite end.
