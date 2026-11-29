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
