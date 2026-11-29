# Evidence — add-navigation-and-preferences

## A1 — one thread identity

- Thread chrome always says Menu and opens Menu; hardware Back retains the SDK Thread → Sessions stack, and thread long-back opens Menu.
- Navigation tests cover Home, Sessions, Bots and Menu arrivals, leading action and hardware-back parent.
- Version set to 119 / 0.4.0.
- Passed: `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:testDebugUnitTest`, `:tool:assembleDebug` (JDK 21; explicit JDK 17/21 toolchain paths).
- Local SDK: `../light-sdk` at `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, owner fork with existing local changes left untouched. Local debug verification only; no distribution/release claim.
- No adb/emulator/device verification, per request. Group B untouched.
