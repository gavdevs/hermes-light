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
