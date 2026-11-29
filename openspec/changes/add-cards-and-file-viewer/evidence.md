# Evidence — cards and file viewer

## Group A — 2026-11-29

### Dashboard evidence supplied for this change

A write is a `tool` message whose content is JSON:

```json
{"bytes_written": 8213, "dirs_created": true, "verified": true, "resolved_path": "/home/gav/…/SOUL.md"}
```

File display reads through authenticated REST, not the phone filesystem:

`GET api/files/read?path=/abs/path`

```json
{"name":"SOUL.md","path":"…","size":9231,"mime_type":"text/markdown","data_url":"data:text/markdown;base64,…"}
```

The supplied dashboard observations report directory reads as HTTP 400 (`Path is not a directory`) and missing files as HTTP 404. These observations were supplied, not re-captured during implementation.

### Group A behavior

- Both file-result shapes produce filename, extension, binary-unit size (`8213` bytes → `8.0 KB`), tool caption and `open`. Unrelated tool JSON retains its existing rendering.
- The whole card opens by wheel click or touch. It has one square frame, including when focused.
- File metadata is detected from raw REST tool content before `display_content` or `display_kind` projections; lossy captions cannot hide file cards.
- Home and Thread show a full-screen read-only viewer with SDK `X` close control and filename title. Wheel turns scroll; wheel click or Back closes and selects the originating card. The reader and its scroll state remain retained beneath the viewer.
- Text is decoded from `data_url` without trimming, shown monospace without Markdown rendering. Raster images render inline, sampled to viewport width before pixel allocation. Unsupported MIME types show `binary · <mime> · <size>` and the path. The SDK has no image widget; Foundation provides image pixels, while all viewer chrome and text use SDK widgets.
- HTTP, decoding and unreadable-image failures show `cannot read this file` and the requested path inside the viewer. Closing and reopening keeps the card usable; cancellation is not reported as failure.
- Version: `dev.loosewire.hermeslight`, `0.5.0` / `121`. Groups B and C remain untouched.

### Build context and acceptance limits

- Local composite SDK: `../light-sdk`, `main` at `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`; existing SDK modifications were left untouched. This establishes local SDK integration, not official builder/release compatibility.
- No adb, emulator, installation, live-dashboard requests or push performed. LP3 visual layout, image appearance and physical wheel acceptance remain unverified in this run.
- The configured Obsidian vault `/home/gav/Documents/obsidian-vault` was unavailable; no project note was changed.

### Verification

- Passed after the final code/test edit: `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:assembleDebug`, and `:tool:testDebugUnitTest` filtered to `FileResultTest`, `FileViewerFocusTest`, `ToolTranscriptTest`, and `net.DashboardFileTest` (`BUILD SUCCESSFUL`, 4 seconds).
- The requested unfiltered unit-test gate was also run. It reported an unrelated `ThreadRefreshTest` failure during fixture shutdown (`TestHttpServer.kt:133`, `Missing request target`), plus a new JUnit method returning a non-void result. The JUnit method was corrected and all group A tests then passed. The unrelated refresh fixture was not changed or rerun to hide that failure; the full-suite gate is not claimed green.
- Commands used `ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk`, `JAVA_HOME=$HOME/.local/opt/temurin21`, and `-Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21"`.
- Existing SDK publication/compile-SDK warnings remain. No release build, emulator or hardware acceptance was performed.

## Group A regression fix — 2026-11-29

### Failure evidence and correction

- The existing `ThreadRefreshTest` XML records `IllegalArgumentException: Missing request target` in `TestRequest.read`, before the route handler runs. This corrects the earlier “unrelated refresh fixture” classification above: the fixture needed hardening. No failing baseline was rerun.
- Card metadata remains derived only from tool JSON (`resolved_path` / `bytes_written` or `path` / `size`). Rendering, selecting focus and refreshing the transcript do not request file contents.
- Home and Thread now supply the explicitly opened file path to an open-scoped read state. A closed viewer supplies no path and performs no read. Each open performs one `api/files/read` request; transcript recomposition, callback replacement and viewport measurement do not restart it. Closing cancels the effect; reopening performs a fresh read.
- Image decoding uses the already-loaded contents and can respond to viewport changes without another HTTP request. Viewer chrome remains SDK widgets and existing square frames.
- Unhandled fixture routes return HTTP 404 with `{"error":"Not found"}`. A client disconnecting before its request is EOF, not a handler assertion failure. Shutdown waits for fixture workers so their failures are not missed; genuine handler assertions remain failures.

### Regression tests

- `ThreadRefreshTest`: both file-card JSON shapes retain filename, extension and size through initial rendering and a thread-focus refresh, with zero file-read requests.
- `FileViewerReadTest`: actual reader activation and the production Compose read state perform exactly one HTTP read per open, retain decoded whitespace, do not reread during transcript recomposition, and read again only after closing/reopening.
- `net.TestHttpServerTest`: an unknown route returns 404 with a body and a subsequent known route still works; an empty disconnected socket does not poison shutdown.

### Verification and limits

- Passed after the final code/test edit: `ktlintCheck`, `checkColorLiterals`, unfiltered `:tool:testDebugUnitTest` (including the originally failing `ThreadRefreshTest`), and `:tool:assembleDebug` (`BUILD SUCCESSFUL`, 45 seconds).
- `scripts/check-square-corners.sh`: `check-square-corners: ok`.
- Used the Android SDK, JVM 21 and explicit JDK 17 / JVM 21 installation paths requested for this fix, with the existing local composite `../light-sdk`. Local debug integration only; no official release/builder compatibility claim.
- Package and version remain `dev.loosewire.hermeslight`, `0.5.0` / `121`; groups B and C are unchanged.
- No adb, emulator, installation, live-dashboard requests or push. No new controls or frame geometry; LP3 visual/hardware acceptance remains unverified as requested. The configured Obsidian vault remains unavailable; no vault note was changed.
- Automated rendering coverage is limited to REST refresh, thread/card UI-model mapping, reader activation and the production Compose file-read state. It does not compose the actual `ThreadScreen` / `FileCard` UI nodes; a future prefetch introduced directly in those rendering bodies would require additional UI-level coverage. The existing JVM harness is Android-free; no emulator/UI-node verification is claimed.

## Group E — approval sweep — 2026-11-29

### Diagnosis and correction

- Owner-supplied logcat diagnosis: repeated `approval.pending` rejections with code `4001` and `session not found` while transcript loading succeeds. No failing live baseline was rerun.
- The sweep now asks only gateway active/idle sessions and the currently open thread, prioritising the open thread. Cached conversations and desktop notices are not candidates. Runtime aliases are deduplicated; each pass makes at most ten pending-approval requests.
- A rejected `approval.pending` with both code `4001` and `session not found` means no pending approval: stale approval attention is settled, the pass continues, and no operation/session banner is raised. Existing gateway debug logging remains; error prose is not added to Diagnostics.
- Rejected runtime ids are skipped for the remainder of that socket connection. A new connected socket resets suppression, including automatic reconnects. Replies from an old connection cannot populate the new connection's suppression set; newer decision events still take precedence over a snapshot.
- Other RPC rejections remain visible and retryable. Approval rendering, response payloads and user acceptance are unchanged; nothing auto-approves.

### Regression coverage

- `ApprovalSweepTest` exercises the real controller over loopback HTTP/WebSocket fixtures: a missing session clears stale attention without a banner, is skipped on another pass, and is queried again after reconnection; an idle session's genuine pending approval still surfaces without a response being sent.
- Additional cases retain cached conversation/notice state while querying only active, idle and selected runtime ids; deduplicate selected/runtime aliases; enforce the ten-request cap with twenty gateway sessions; and preserve errors/retries for other code/message combinations.
- Tests drain controller coroutine jobs rather than depending on sleeps or reflection.

### Verification and limits

- Passed after the final code/test edit: `ktlintCheck`, `checkColorLiterals`, unfiltered `:tool:testDebugUnitTest`, and `:tool:assembleDebug` (`BUILD SUCCESSFUL`, 47 seconds).
- `scripts/check-square-corners.sh`: `check-square-corners: ok`.
- Used `ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk`, `JAVA_HOME=$HOME/.local/opt/temurin21`, and `-Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21"`, with the existing local composite `../light-sdk`. Existing SDK publication/compile-SDK warnings remain; no official builder/release compatibility claim.
- Package/version unchanged: `dev.loosewire.hermeslight`, `0.5.0` / `121`. Groups B, C and D remain untouched.
- No adb, emulator, installation, live-dashboard requests or push. No UI/widget/frame changes; live-device acceptance remains unverified.
- The configured Obsidian vault `/home/gav/Documents/obsidian-vault` was unavailable; no vault note was changed.

## Group D — phone-created session identity — 2026-11-29

### Supplied evidence and correction

- Owner-observed new-chat banners named HTTP 404 and offered Retry transcript while tool activity and replies arrived. The dashboard held stored sessions `20261129_134429_b48336` and, in the earlier identical case, `20261129_125805_35a115`. These observations were accepted without rerunning a live failing baseline.
- Creation retains the provisional `session_id`, optional `stored_session_id` hint, selected profile and create-call start time. Before opening, the app resolves the stored descendant. A missing/empty descendant falls back to the newest same-profile session created between that start time and 15 seconds later, without a source filter. Creation time is separate from last activity; a recently active old thread cannot win.
- Candidate messages must load before the identity is adopted or the thread opens. The verified page seeds the thread without a duplicate initial read. The session roster refreshes after opening.
- Session REST operations recover HTTP 404 once through descendant/list resolution, then retry the original operation once. Fenced rename/deletion acquire the adopted session's own counters. Final failures name the held/attempted id and direct the owner to Sessions or a new chat. Transcript failures expose an actionable New chat row beside Retry transcript through the existing wheel/touch reader.
- Verified aliases migrate thread state and event routing. Submit and interrupt use the adopted identity; definite RPC session 404 rejections also receive bounded recovery, while unknown transport outcomes are not replayed. Switch logging is debug-only and contains ids, not prompt/title contents. Profile invalidation prevents stale resolution from adopting into another connection.
- Group E approval sweeping and group A file-card behavior are unchanged. Package/version remain `dev.loosewire.hermeslight`, `0.5.0` / `121`.

### Regression coverage

- `net.SessionResolverTest`: descendant and stored-id-hint adoption, empty/404 descendant fallback, inclusive 15-second boundaries, old/recently-active and wrong-profile rejection, failed candidate verification, named create failure, stale-page removal, profile-generation invalidation and foreground gating.
- `net.SessionRecoveryTest`: bounded retries, named final errors, canonical aliases, non-404 failures without retry, profile separation and fenced mutation retargeting.
- `SessionIdentityTest`: real controller with loopback HTTP/WebSocket fixtures; verified opening/list refresh, fallback adoption, named failure without opening a dead thread, preservation of the old selected thread, New chat activation, exactly one transcript retry, and stored ids in submit/interrupt payloads.
- Existing gateway, startup, runtime, transcript-refresh and reader-action tests cover the updated contracts. New chat is activated through the production reader model; this is not a composed-screen or device visual test.

### Verification and limits

- Passed after the final code/test edit: `ktlintCheck`, `checkColorLiterals`, unfiltered `:tool:testDebugUnitTest`, and `:tool:assembleDebug` (`BUILD SUCCESSFUL`, 43 seconds). `scripts/check-square-corners.sh`: `check-square-corners: ok`.
- Initial verification caught four function-signature formatting errors, then three new JUnit methods inferred non-void return types. These were corrected before the successful final gate run.
- Used `ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk`, `JAVA_HOME=$HOME/.local/opt/temurin21`, and `-Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21"`.
- Local composite SDK remains `../light-sdk`, `main` at `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`; its existing modifications were left untouched. Existing SDK publication/compile-SDK warnings remain. Local debug integration only, not official builder/release compatibility.
- No adb, emulator, installation, live-dashboard requests or push. LP3 visual and physical-wheel acceptance remain unverified as requested. The configured Obsidian vault `/home/gav/Documents/obsidian-vault` remains unavailable; no vault note was changed.

## Groups B and C — 2026-11-29

### Authoritative dashboard evidence supplied by the owner

Pending questions arrive as a `tool` message whose content is JSON (verbatim supplied capture):

```json
{"responses": [
   {"question": "Which copyleft license for mealforge and the health tracker?",
    "choices_offered": ["AGPL-3.0 (Recommended)", "GPL-3.0 (simpler, friendlier; hosted copies can stay closed)", "Keep MIT for now, decide later"],
    "status": "unanswered", "user_response": null}
 ], "outcome": "timed_out"}
```

The owner observed multiple entries in `responses`, `unanswered` and `answered` statuses, and
`submitted` and `timed_out` outcomes. New server entries may carry `qid` and `multi_select`.
No failing live baseline was rerun.

Answering is one `clarify.respond` per card, with exactly
`{session_id, prompt_id, execution_generation, answer}`. The canonical fences belong to the live
prompt payload. A tool-only card without those fences is read-only: `answer on desktop`.
No guessed identifiers, chat-message answers, legacy response fields, or per-question lock RPCs.
Multiple selected labels join with `, ` in offered order; multiple unanswered questions join with
`; ` in card order.

### Acceptance limits

- Package/version: `dev.loosewire.hermeslight`, `0.5.1` / `122`.
- Local composite SDK: `../light-sdk`, `main` at
  `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`; its pre-existing edits remain untouched.
  Local debug integration, not an official builder/release compatibility claim.
- No adb, emulator, installation, live-dashboard requests, or push. SDK editor layout, LP3-sized
  visual behavior and physical-wheel acceptance remain unverified, as requested.
- The configured Obsidian vault `/home/gav/Documents/obsidian-vault` is unavailable; no vault note
  was changed.

### Implemented behavior and regression coverage

- Tool cards retain all response entries, absent/optional question ids, verbatim offered labels,
  scalar or array answers, typed answers and offered-order multi-select. Expired cards hide their
  controls and do not take decision focus. Unfenced cards remain read-only.
- Live prompts use the same canonical response contract: no `clarify.lock` and no legacy response
  shape. Selecting an option in a multi-question card does not submit a partial answer; `done`
  submits the whole unanswered card once. Pending choices stay available for further toggles.
- Credential entry uses the SDK editor's custom-keyboard overload. Only bullet masks enter its
  non-saveable text state; private character buffers hold unfinished values and are cleared on
  submit, cancel, disposal, screen hiding or app pause. Multi-secret cards collect unfinished
  answers privately and send one RPC. Neither composer nor draft callbacks receive those values.
- Secure REST answers and replayed locked answers are masked before entering transcript or
  conversation models. Submitted values travel only in the answer RPC. Secure response failures
  use generic UI errors; logcat omits all `clarify.respond` error prose because a server can reflect
  one fragment of a joined answer. Diagnostics remains metadata-only. The card labels secure
  entry and displays `•••• sent` only after RPC success or authoritative settlement.
- `ToolClarificationTest`, `ConversationTest`, `ConversationRowsTest` and
  `net.GatewayEventParserTest` cover the wire shapes, canonical fences, expiry/read-only focus,
  offered-order joins, one-card RPC, duplicate suppression, cancellation and usable failure state.
- `QuestionDeliveryTest` exercises the real controller with loopback HTTP/WebSocket fixtures:
  multiple questions, reverse-order toggles, no partial or duplicate send, typed editor routing,
  secret cancellation, reflected-error retry and multi-secret submission. It scans conversation,
  transcript UI, persisted profile/drafts and the diagnostics report for secret values.
- `SecureEntryBufferTest` covers masks, cursor offsets, whole-codepoint deletion, buffer erasure,
  cancellation and consumption even when the submit callback throws. Tool-card tests also scan
  secure REST models, the diagnostics buffer/report and the log-line formatter for leaked values.

### Verification

- Passed after the final code/test formatting: `scripts/check-square-corners.sh`
  (`check-square-corners: ok`), `ktlintCheck`, `checkColorLiterals`, unfiltered
  `:tool:testDebugUnitTest`, and `:tool:assembleDebug` (`BUILD SUCCESSFUL`, 1 minute 1 second).
- Command used the requested `ANDROID_HOME`, JVM 21 `JAVA_HOME`, and
  `-Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21"`.
- SDK publication/compile-SDK warnings remain. The custom keyboard callback also emits a Kotlin
  parameter-name warning; compilation and all requested gates pass.
- Unit tests do not compose the actual SDK editor or prove LP3 visual/physical-wheel behavior.
  No device, emulator, signing/release, live-dashboard or official builder acceptance is claimed.

## Group B rendering completion — 2026-11-29

- Owner-observed `0.5.1` / `122` device behavior: a two-entry `responses` payload with
  `outcome: timed_out` showed only `CLARIFY` / `tool: clarify`. No live failing baseline was rerun.
- This checkout already projects `message.toolClarifications` before generic tool/display-kind
  mapping in `UiMapping.threadUi()`. Clarification rows now have explicit numbered labels and
  square decision frames in the transcript renderer, with question/state text always visible.
- Pending fenced entries retain wheel-selectable verbatim choices, offered-order multi-select
  toggles and `done`; unfenced entries remain read-only `answer on desktop`. Settled entries show
  accepted labels without options; expired entries show `expired — answer on desktop` without
  options or blocking decision focus.
- Secure entries retain `enter` / `cancel`, `secure entry` and the tool caption together; accepted
  values display only `•••• sent`. The answer RPC and secure-entry retention rules are unchanged.
- `ToolClarificationTest` adds REST-to-thread-to-reader coverage for the supplied two-entry
  expired shape, fenced wheel activation, each missing fence, settled scalar/array labels,
  multi-select settlement and secure entry. Lossy display text/kinds cannot select the generic
  tool renderer when parsed clarifications exist.
- Package/version remain `dev.loosewire.hermeslight`, `0.5.1` / `122`. No adb, emulator,
  installation, live-dashboard requests or push. JVM coverage verifies UI models and reader
  activation, not composed SDK nodes or LP3 visual/physical-wheel acceptance.
- The configured Obsidian vault `/home/gav/Documents/obsidian-vault` is unavailable; no vault
  note was changed.

### Rendering verification

- Passed after the final code/test edit: `scripts/check-square-corners.sh`
  (`check-square-corners: ok`), `ktlintCheck`, `checkColorLiterals`, unfiltered
  `:tool:testDebugUnitTest`, and `:tool:assembleDebug` (`BUILD SUCCESSFUL`, 49 seconds).
- The first gate attempt found formatting issues in the new tests; corrected before the
  successful run. Used the requested Android SDK, JVM 21 and explicit JDK 17 / JVM 21 paths.
- Existing local composite SDK integration only; no official builder/release or device
  acceptance is claimed.

- Expired tool decisions also opt out of ordinary wheel selection, touch activation and saved
  focus restoration, not only blocking-decision attention. Their question and expiry text stay
  in the visible transcript. `ConversationWheelFocusTest` exercises the reader's post-paging
  selection step in both directions, trailing expired cards, saved expired anchors and an
  all-expired transcript; no SDK-node or device-layout coverage is claimed.
- Re-ran every requested gate after the wheel-focus edits: square-corners, `ktlintCheck`,
  `checkColorLiterals`, unfiltered `:tool:testDebugUnitTest` and `:tool:assembleDebug` all passed
  (`BUILD SUCCESSFUL`, 48 seconds), using the same requested build environment.
