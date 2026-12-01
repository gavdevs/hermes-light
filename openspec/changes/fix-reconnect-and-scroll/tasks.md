# Tasks

## A — Reconnect (before B)

- [x] Configure and exercise heartbeat transport failure.
- [x] Add bounded authentication retry ladder and fresh credentials per dial.
- [x] Restore foreground/network recovery without overriding manual disconnect.
- [x] Keep rejection status retryable and expose Reconnect in Menu and Setup.
- [x] Run reconnect edge-case tests.

## B — Scroll positions

- [x] Enter every thread at latest; follow attached refresh/reconnect/completion.
- [x] Add square wheel/touch jump-to-latest without automatic composer focus changes.
- [x] Enter and return to Sessions and Bots at index zero.
- [x] Exercise scroll entry, detachment, jump, and non-wrapping boundaries.

## Delivery

- [x] Set 0.6.1 / 124 and record evidence in ../add-reliability-and-polish/evidence.md.
- [x] Run ktlintCheck, color/square guards, unit tests and assembleDebug.
- [x] Sync implemented requirements into openspec/specs.

Default-network recovery requires the additive local SDK observeDefaultNetworkAvailable() API; it keeps Android context sealed and does not alter the existing status observer. This is a local/development SDK change, not an approved upstream contribution. Rendered LP3/physical wheel verification is excluded by the no-ADB/no-emulator rule.
