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

## 2026-11-29 — canonical Bot Chat correction

- Supersedes A3's newest-nonempty selection and per-bot session browser, including B1's bot startup behavior. A bot is a profile with one canonical `Bot Chat`, not a session-history filter.
- Every bot selection refreshes the profile registry. `canonical_session` wins; otherwise resolve exact trimmed title `Bot Chat` with `include_hidden=true`, then at most three hidden-inclusive profile pages of 100. No match creates `Bot Chat` hidden on that profile and opens only after transcript identity verification.
- The profile roster keeps name, model, description and gateway state, without session counts or a history scan. Touch long-press and wheel hold are inert; the per-bot browser action and its route test are deleted. Sessions and search remain global history.
- Canonical chats are excluded from the generic resolver's creation-window/recency recovery, including newly created hidden chats; an unavailable descendant lookup cannot silently adopt a side chat. Registry matching uses the raw title, never a display-name fallback.
- Tests cover canonical precedence and refreshed selection, exact-title/empty-chat matching, bounded paged fallback, hidden titled creation before opening, absent recency adoption, resolver recovery, and inert wheel hold/release with working short clicks.
- Version: 123 / 0.6.0; package remains `dev.loosewire.hermeslight`. Local owner SDK: `../light-sdk`, branch `main`, revision `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`; pre-existing SDK edits left untouched. Local/debug lane only.
- No push, adb, emulator or device access. Visual/touch and physical-wheel acceptance remain unverified.
- Verification: full `:tool:testDebugUnitTest` ran 618 tests; 617 passed, with only the new ordinary click-to-create test timing out after its fixture waited for the WebSocket to go idle/disconnect. Its setup now awaits settled startup and the roster without waiting out the live socket. The canonical-refresh test uses the same connected setup.
- Final check after the last code/test edit passed: `scripts/check-square-corners.sh` and `./gradlew --continue ktlintCheck checkColorLiterals :tool:testDebugUnitTest --tests dev.loosewire.hermeslight.StartupRoutingTest :tool:assembleDebug`, with the requested Android SDK, JDK 21 and JDK 17/21 toolchain paths. All 14 startup/controller tests passed; the other 604 tests passed in the full run and were not rerun for this test-setup-only correction.
- Debug artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. Obsidian project-memory update unavailable: the configured vault at `/home/gav/Documents/obsidian-vault` is absent; durable contract and verification evidence remain here.

## 2026-11-29 — Bot Chat WS RPC correction

- Supersedes the REST title lookup, three-page scan and `canonical_session` shortcut above. The running gateway ignores REST `title`; Bots selection and bot startup now resolve through WS `session.list` with `title: "Bot Chat"`, `include_hidden: true`, the bot profile and limit 200. Only exact trimmed titles with matching/absent profiles qualify; recency never selects a chat.
- Missing chats use `session.create` → `session.title` → `session.set_hidden` unless creation already reports hidden, then the existing thread path adopts descendants and resumes. Stored-id replies take precedence over provisional ids.
- Resolution/creation is single-flight per bot. Leaving Bots fences navigation without cancelling an already-sent create; connection replacement cancels old flights. RPC failures name the method on the actionable bot row with select-to-retry, rather than offering only `Retry scan`. No failed RPC opens a blank or side thread.
- Deleted REST bot-filter parameters and their forwarding-only test. Ordinary global Sessions REST and the profile roster remain unchanged.
- Version remains 0.6.0 / code 123; package `dev.loosewire.hermeslight`. Same local owner SDK revision and pre-existing SDK edits as recorded above; local/debug lane only.
- No push, adb, emulator or device access. Visual layout and physical-wheel acceptance remain unverified by request. Obsidian vault remains absent at `/home/gav/Documents/obsidian-vault`; durable evidence stays in this change.
- Regression coverage: exact-title RPC/200-row bound, profile/title identity, stored-id precedence, create/title/hide/open order, already-hidden creation, per-bot single-flight/double-tap, cancellation, named list/create/title/hide failures, retry, no REST bot lookup and no recency adoption. The existing cross-bot resume/background-submit fixture now answers `session.list` over WS as well.
- Requested full gate run: square corners, color guard and debug assembly passed; unit tests were 627/628, with the cross-bot fixture timing out because it still answered only REST bot lookup. Updated that directly affected fixture, then reran `BotSessionsTest`, `StartupRoutingTest` and `BotProfileRoutingTest`: 36/36 passed, and debug assembly passed. The other 592 tests passed in the full run and were not repeated.
- Lint formatting failures were corrected. Final check after the last code/test edit: `./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck` passed. All Gradle runs used the requested Android SDK and JDK 21. Debug artifact: `tool/build/outputs/apk/debug/tool-debug.apk`.

## 2026-11-29 — no draft bot-open cutover

- Bot selection no longer clears the retained thread or changes its profile before WS resolution/creation succeeds. Pending resolution stays on Bots with `opening <name>…`; rows remain wheel/touch actionable. Failures leave the thread identity untouched and name `could not resolve this bot's chat` or `could not create this bot's chat`, with select-to-retry.
- Canonical lookup remains WS `session.list` with exact trimmed `Bot Chat`, profile and hidden rows; no REST-title or recency fallback. Missing chats always run `session.create` → `session.title` → `session.set_hidden` before opening, including already-hidden create replies. Stored identity now accepts the gateway's `session_key` as well as `stored_session_id`, then follows the existing descendant/transcript/resume path.
- Regression tests hold list/create/hide replies to assert no premature navigation or bot-labelled draft, retain a previously opened real thread while resolving, check exact creation ordering, exercise named list/create failures and retry, and confirm a double tap creates once.
- Version/package unchanged: 0.6.0 / code 123, `dev.loosewire.hermeslight`. Local/debug lane; owner SDK revision and pre-existing SDK changes unchanged. No push, adb, emulator or device access; visual and physical-wheel verification are not claimed. The configured Obsidian vault remains absent.
- Verification after the final code/test edit passed: `scripts/check-square-corners.sh` and `./gradlew --continue -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug` (`BUILD SUCCESSFUL`, 1m 17s). Used the requested Android SDK and JDK 21. Debug artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. No live-dashboard or device verification was performed.
