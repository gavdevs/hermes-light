# Evidence — session-list cap

## Root cause

`SessionResolver.listRecent()` sent `limit=500` to `GET /api/sessions`. The live dashboard route is
declared as `limit: int = Query(20, ge=0, le=100)` (`hermes_cli/web_routers/sessions.py`), so a
fallback read during New chat returned **HTTP 422** (`Dashboard returned HTTP 422`). Existing
threads opened because their descendant lookup found a stored id before the list fallback.

## Regression proof

Before the fix, the test fixture was changed to reject `limit > 100` with 422, mirroring the server.
`SessionResolverTest` and `SessionIdentityTest` then failed on the new-chat/fallback cases. After
the fix, both suites pass with the resolver requesting `limit=100`.

## Gates

- `./gradlew :tool:testDebugUnitTest --tests dev.loosewire.hermeslight.net.SessionResolverTest --tests dev.loosewire.hermeslight.SessionIdentityTest` — 27 tests, 0 failures.
- `./gradlew :tool:testDebugUnitTest ktlintCheck checkColorLiterals` — BUILD SUCCESSFUL.
- `scripts/check-square-corners.sh` — `check-square-corners: ok`.
- `./gradlew :tool:assembleDebug` — BUILD SUCCESSFUL.

## Artifact

- `release/hermes-light-0.6.4-alpha26.apk`
- versionCode 127 / versionName 0.6.4
- SHA-256 `531a17ccc79dcaddb55957806c342b5a38145a13b4c713346304d103a644d187`
- `assembleRelease`, v2-signed with `CN=Hermes Light Development` (same cert as alpha25); not
  debuggable.

`0.6.3 / 126` was already built and installed as alpha25; reusing that number would have made the
422 fix indistinguishable from the prior build. The version bump is deliberate, not a feature
change.

## Endpoint findings (2026-12-01)

- `https://the-forge.chameleon-chimaera.ts.net:9120/` → 302 to login; `/api/status` → 200
  (`version 0.23.5`, `gateway_running true`).
- `http://100.107.205.77:9119/` → 302; 9119 is the standalone `hermes-dashboard.service` bound only
  to the Tailscale IP and has no Tailscale Serve mapping.
- `tailscale serve status` maps `https://the-forge.chameleon-chimaera.ts.net:9120` →
  `http://127.0.0.1:9120`; the 443 mapping targets `127.0.0.1:18650` (BrightHermes), not 9119.
- `forage.kameleonkymerra.ts.net` does not resolve; the tailnet host is `the-forge` on
  `chameleon-chimaera.ts.net`.

## Not claimed

No authenticated live-dashboard reproduction (no dashboard credential was available) and no
physical-phone/emulator install or visual acceptance in this change. The 9119 service was not
stopped or reconfigured.
