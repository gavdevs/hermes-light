# Evidence

- `openBotSessions("profile:chef")` selects the bot, leaves `selectedSession` null, and refreshes
  `GET /api/sessions?profile=chef`; the resulting list contains only that profile's sessions.
  Covered by `BotProfileRoutingTest.opening a bot shows that profile's session list without opening a thread`.
- Existing bot-thread startup test still passes; `sessionsBotProfile` is intentionally separate from
  `AppState.selectedBot` so startup remains unscoped.
- Gates: `:tool:testDebugUnitTest`, root `ktlintCheck`, `checkColorLiterals`,
  `scripts/check-square-corners.sh`, `:tool:assembleDebug`, `:tool:assembleRelease` all pass.
- Artifact: `release/hermes-light-0.6.5-alpha27.apk`, versionCode 128 / versionName 0.6.5,
  v2-signed with the same dev key, SHA-256
  `6058204ba71514a050f3ed35d2cf9413bec39a50479569016fccc45eb911305a`.
- Not verified on a device yet; "new sessions still don't work" is not yet reproduced from app logs.
