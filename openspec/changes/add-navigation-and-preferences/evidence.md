# Evidence — add-navigation-and-preferences

## A1 — one thread identity

- Thread chrome always says Menu and opens Menu; hardware Back retains the SDK Thread → Sessions stack, and thread long-back opens Menu.
- Navigation tests cover Home, Sessions, Bots and Menu arrivals, leading action and hardware-back parent.
- Version set to 119 / 0.4.0.
- Passed: `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:testDebugUnitTest`, `:tool:assembleDebug` (JDK 21; explicit JDK 17/21 toolchain paths).
- Local SDK: `../light-sdk` at `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, owner fork with existing local changes left untouched. Local debug verification only; no distribution/release claim.
- No adb/emulator/device verification, per request. Group B untouched.

## A2 — Menu destinations and labels

- Menu rows are Sessions, Bots, Cron, Settings and About. Sessions keeps the existing list; all current app labels/actions and README controls use Sessions. Historical proposals/evidence retain their original wording.
- Resource counts are sessions, bots, cron jobs, discovered auth providers (Settings), and retained metadata events (About). About uses the actual build version, not a stale default.
- Passed: `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:assembleDebug`.
- `:tool:testDebugUnitTest`: 477 tests, 476 passed. Unrelated `ThreadRefreshTest.thread regaining focus…` failed during fixture teardown: `TestHttpServer.kt:133`, `Missing request target` on an incomplete HTTP request. No production/thread-refresh or fixture changes were made; no retry to mask the failure.
- No device access; Group B untouched.

## A3 — Bots as a place

- Bots lists real profiles only, with model and gateway state. Click resolves the newest non-empty session across profile-filtered pages; a known zero message count is empty even with a stale preview. Missing counts use nonblank previews; missing timestamps preserve server recent order.
- With no non-empty session, use the existing gateway creation flow and open the created thread. Failed/cancelled resolution never creates a replacement. Leaving Bots or changing connection/profile fences stale navigation callbacks.
- Touch long-press and wheel hold open the bot-filtered Sessions list. Normal bot selection opens Thread directly; the SDK stack retains Sessions as its hardware-Back parent.
- Tests cover newest across pages, wrong-profile exclusion, empty/unknown counts, absent timestamps, creation, empty terminal pages, failure/cancellation, and both navigation paths.
- Passed after final source edit: `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:testDebugUnitTest`, `:tool:assembleDebug`. The A2 fixture failure did not recur in this required A3 check.
- No device access; Group B untouched.

## A4 — quiet, persistent counts

- Session, bot and cron counts plus the last refresh-attempt time persist inside the existing encrypted `ProfileStore` profile (`data/Models.kt`; there is no `Prefs.kt` in this tree).
- Profile loading installs cached counts before the initialized UI renders. Menu no longer derives its count from a roster-loading flag; cold caches omit unknown counts rather than showing temporary unavailable labels or invented zeros.
- Menu opens and relevant gateway changes request one background refresh, throttled to five minutes including failures and cold restarts. Refresh is single-flight, app-wide rather than selected-bot scoped, and waits for connection setup to settle. Clock rollback cannot strand the cache.
- Each resource updates independently; failures keep every last-known count and report a separate refresh error. Acknowledged local creation/deletion adjusts and persists the session count.
- Tests cover cached-first rendering with a blocked request, repeated opens, the exact five-minute boundary, failure retention/cooldown, partial failure, cold restart persistence, connection-in-progress opening, unknown/zero formatting, clock rollback and legacy profiles.
- An intermediate A4 gate run hit the same unrelated `ThreadRefreshTest` incomplete-request teardown failure recorded under A2. Final gates after the connection-lifecycle change all passed: `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:testDebugUnitTest`, `:tool:assembleDebug`.
- No adb/emulator/device access or push. Group B remains unchecked and unimplemented. Visual/device verification is still outstanding.

## A3 correction — session-owned profile routing

- Post-implementation review found `SessionRuntime` resolve/resume still captured the connection-time bot profile. Opening another bot could hydrate its transcript but fail to resume or submit it under its own profile.
- Bind each visited/created session and adopted descendant to its profile, retaining bindings when the visible bot changes. Runtime resolution/resume, transcript reads, model scope, attachments, prompt baselines, queued checks and approval reads now share that session-owned route. Explicit connection replacement clears bindings; acknowledged deletion removes its binding.
- Added a real HTTP/WebSocket controller regression: connect to default, open Chef, return to default, then submit to Chef. A forced 4001 exercises re-resolution/resume and preserves Chef's profile and exact text rather than following the visible bot.
- Latest verification after final source edit: `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh` and `:tool:assembleDebug` passed. `:tool:testDebugUnitTest`: 492/493 passed, including the new regression; only the previously recorded `ThreadRefreshTest` incomplete-request teardown failed (`TestHttpServer.kt:133`, `Missing request target`). No retry or unrelated fixture edit.
- Group B, version 119 / 0.4.0 and the no-device/no-push constraints remain unchanged.

## B1 — Settings and startup destination

- Settings is a Menu destination with a host/profile/token-presence summary, Edit connection returning through the existing Setup editor, four marked startup choices, an inline profile picker, and Hermes Light version info. Lists and actions use SDK widgets, the shared square focus frame, and wheel turn/click/back.
- `Prefs` is serialized inside the encrypted, atomically replaced `ProfileStore` profile rather than introducing a second settings file. Startup selection saves without debounce. Last-used session/profile is retained separately from the current bot filter and follows transcript-tip adoption.
- A new controller applies startup once after connection: New session uses the existing gateway creation flow; bot startup uses A3's profile-filtered newest-nonempty resolver and creates only when none exists; last-used checks existence. Unknown values, absent/deleted last-used sessions and unavailable startup bots land on Sessions. Ordinary pause/resume reconnects do not reapply startup.
- Version set to 120 / 0.4.1. Existing session-refresh/profile-routing fixtures explicitly select Last used session rather than depending on implicit startup behavior.
- No adb/emulator/device access or push; visual layout and physical-wheel acceptance are not claimed. SDK source remains the existing local owner fork at `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, with its pre-existing changes untouched; no official-builder/release compatibility claim.
- Initial requested gate run: color guard, square-corner guard and debug assembly passed. Of 509 unit tests, 503 passed; six failures were in the new `StartupRoutingTest`. Corrected its timestamp fixture to the API's `last_active` field, accepted the legacy session's already-adopted tip, and awaited background-read completion before deliberately disconnecting fixtures. No shared server fixture or unrelated production behavior was changed to hide cancellations.
- Final verification after the last code edit passed: `scripts/check-square-corners.sh` and `./gradlew --continue ktlintCheck checkColorLiterals :tool:testDebugUnitTest --tests dev.loosewire.hermeslight.StartupRoutingTest :tool:assembleDebug`. Startup tests: 12 passed, 0 failed/skipped; the other 497 tests had passed in the initial full run and were not rerun for fixture/formatting-only corrections.
- Both runs used the requested Android SDK, JDK 21 and explicit JDK 17/21 installation paths. Debug APK: `tool/build/outputs/apk/debug/tool-debug.apk`.
