## 2026-11-28 — groups 1 and 3: dictation preservation and wheel boundaries

Local/development build; package `dev.loosewire.hermeslight`, version **0.2.4 / code 108** unchanged.
Owner SDK composite: `../light-sdk`, version 0.2.3, `main` at
`251237ef3778c907c5dbd89e84685532c9d99a28` (`gavdevs/light-sdk`). Existing SDK edits left untouched.

### Group 1 — never lose a take

- Removed the 300-second capture/take limit. Sample positions use 64-bit indices; the existing
  56-second PCM backlog and single-flight 28-second decoder snapshots remain bounded.
- Release remains the only commit point. Failed, timed-out or unreconcilable windows keep the
  stitched prefix; successful later windows can append again. A recovered result enters the draft,
  not a submitted prompt, with `last window failed — text kept` as separate one-line feedback.
- Capture failures also retain completed text for release. Cancel still discards the take and
  suppresses stale callbacks. A failed decode with no text reports an error, not “no speech”.
- The live transcript appends completed windows without clearing earlier words. Removed the
  listening panel's forced scroll-to-bottom effect so arriving text does not move the reader.
- Regression coverage: synthetic ten-minute text-window and Listener capture/commit paths,
  append-only partials, final decode exception/timeout/seam failure preserving text, and cancel
  discarding completed partial text.

No adb/emulator, install, screenshots, live gateway, upload, release signing or push. LP3 visual,
physical-wheel and microphone acceptance remain unverified; accepted specs are not synced here.
The canonical Obsidian vault is unavailable (`/home/gav/Documents/obsidian-vault/Home.md` not found);
this evidence note records the durable project update instead. No vault note was changed.

### Group 3 — wheel hard stops

- Home and Thread keep transcript focus at both ends. Up at the oldest row loads older only while
  `hasOlder`; down at the bottom never requests newer windows, including when `hasNewer` is true.
- Sessions stops at Search and the Bots footer; exhausted footer turns do not request pages.
  Menu and Bots clamp focus to their actionable row ranges. Bots retry is an explicit click,
  not an automatic scan caused by turning onto or beyond the retry row.
- Focus-machine regression tests cover both transcript ends, empty-thread navigation, paging
  guards, and the Sessions/Menu/Bots row boundaries.
- Clicking a plain Thread row with no draft opens the composer instead of leaving wheel focus
  trapped. Tool/reasoning rows still expand, and approval/clarification actions retain priority.
  Home's wheel click opens Thread; its existing Back chain reaches Sessions and Menu.

### Verification

With `ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk`,
`JAVA_HOME=$HOME/.local/opt/temurin21`, and Java 21 on PATH:

```sh
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 10s; 282 tests, zero failures/errors/skips.** All four requested gates passed
after the final code edit, including strict bottom stops and the wheel-click composer path.
Removed the obsolete newer-paging-on-down contract test; bottom turns no longer perform that action.
The initial run's incorrect Search-row expectation (`0` instead of `-2`) was corrected.
Existing SDK publication and compile-SDK-37 warnings remain.

Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. No device/visual acceptance is claimed.

## 2026-11-28 — groups 2 and 4: complete transcript windows and profile bots

Local/development lane; package `dev.loosewire.hermeslight`, version **0.2.4 / code 108** unchanged.
Owner SDK remains `../light-sdk`, `main` at `251237ef3778c907c5dbd89e84685532c9d99a28`;
pre-existing SDK edits are untouched.

### Group 2 — thread completeness

- Message paging reads explicit directional flags, `has_more`, or continuation metadata. A full
  page or a larger total never implies more messages. Exhausted older/newer actions send no request.
- Opening a thread and reconnecting reconcile authoritative REST windows by durable row id:
  replace overlapping rows, remove stale duplicates, repair missing rows, and retain previously
  loaded history outside the window. Latest refreshes no longer discard loaded older pages.
- A non-contiguous positive row-id window refetches the identical request once. Persistent gaps
  cannot loop; display-only synthetic ids do not trigger gap recovery.
- Reconnect also refreshes the latest transcript and reconciles transient conversation rows.
  Session/connection guards reject obsolete responses; stream revision guards retain newer events.
- Regression tests cover both pagination boundaries, explicit response flags without progress,
  overlapping corrections/removals, de-duplication, missing-row repair, bounded gap refetch,
  synthetic ids, remembered-window reconnect, and switching sessions during a request.

### Group 4 — profiles are bots

- `GET api/profiles` owns the roster, including profiles with no sessions. The default profile is
  `Hermes`; other profile names are title-cased. Distinct session ids count only toward their explicit
  profile. Model and gateway running/stopped state appear in each profile row.
- Existing `profile:<name>` selection sends `?profile=<name>` for sessions/search and persists.
  Thread headers show the actual session profile's bot name, then the selected profile, then `Hermes`.
- Removed the inherited fixed name from source, test fixtures and repository prose.
- Regression tests cover zero/one/many profiles, default names, explicit per-profile counts,
  profile query encoding, roster metadata, thread-name precedence/fallbacks and row details.

No adb/emulator, install, screenshots, live gateway, upload, release signing or push. Existing wheel
hard stops and SDK widgets are preserved. LP3 visual/hardware acceptance remains unverified;
accepted specs are not synced. The canonical Obsidian vault remains unavailable
(`/home/gav/Documents/obsidian-vault/Home.md` not found); this evidence note holds the durable update.

### Verification

After the final code edit, with the requested Android/JDK environment:

```sh
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 12s; 303 tests, zero failures/errors/skips.** All four requested gates passed.
The case-insensitive repository legacy-name scan found no matches. Initial ktlint chain/signature
formatting errors and three lowercase auth-fixture names were corrected before this successful run.
Existing SDK publication and AGP compile-SDK-37 warnings remain.

Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. No visual or live-dashboard proof is claimed.

### Disjoint reconnect-window regression

Latest refresh now bridges non-overlapping loaded/latest windows through `messages/around` before
installing the snapshot. Each backward request requires the preceding response's `hasOlder`;
a non-advancing response fails visibly without replacing the existing transcript or looping.
Tests cover intervening-row recovery, an authoritative exhausted history, and a stalled bridge.
This prevents a reconnect from hiding the middle interval behind a false `hasNewer`.

After the final reconnect-fix edit, the same four-gate command above passed again:
**BUILD SUCCESSFUL in 11s; 306 tests, zero failures/errors/skips.** Version and runtime-testing
limits are unchanged.

## 2026-11-28 — groups 5 and 6: composer attachments and structured transcript blocks

Local/development lane; package `dev.loosewire.hermeslight`, version **0.2.4 / code 108** unchanged.
SDK base remains `../light-sdk`, `main` at `251237ef3778c907c5dbd89e84685532c9d99a28`.
Existing SDK edits are preserved. This work adds local SDK content-picker and text-layout APIs;
it does not relax the plugin's Android API restrictions or claim official-builder compatibility.
No upstream issue/PR or maintainer approval is claimed.

### Group 5 — composer v3

- Full-width framed composer with 6 dp side margins, the shared 1 dp content-token border,
  12 dp corners, an internal Message label and left-aligned wrapping preview. The header holds
  the 40 dp plus and 48 dp send control so neither narrows the preview text. Send uses `↑`,
  running uses `⏸` and interrupts the turn, queued/preparing uses `⏳`; no word label.
- Photo/File sheet, plus, draft, removal and send are wheel-reachable; transcript-end hard stops
  and hold-wheel dictation remain in place. Attachment counts/removal appear above the field;
  upload progress/failure names the selected item. Failed uploads keep their source and cannot send.
- The active SDK has no content picker and blocks tool-side Intent/activity access. Added a narrow
  local SDK `rememberContentPickerLauncher` using `ACTION_GET_CONTENT` / openable content.
  It returns a stream handle, not an Android context or URI. No storage permission or whole-file
  copy; read grants and in-memory drafts do not survive activity/process destruction.
- **Wire-format correction:** the referenced Hermes Mobile service declares JSON `data_url`,
  not multipart, for `api/chat/image-upload` and `api/files/upload`. The implementation follows
  those real contracts, streaming Base64 instead of buffering a whole file. Photos carry the
  session profile; managed files use a unique path under the discovered files root. File 404/405
  reports exactly `file upload unavailable on this dashboard`. Authentication is captured for
  the upload's endpoint; response bodies/credentials never become error feedback.
- Sending binds uploaded paths with `image.attach` / `file.attach` against the resumed runtime
  before `prompt.submit`; file references enter the submitted text. Send failures restore
  attachments, uncertain outcomes retain send ownership, queued promotion/retry and new-chat
  recovery keep the original attachments. REST reconciliation also recognises submitted file refs.
- Tests cover attachment ownership/removal, late completion, failures, readiness, glyph states,
  upload wire/auth/error contracts, runtime binding, rejected attachment gating, file-reference
  reconciliation, wheel reachability and conflict recovery.

### Group 6 — tool and reasoning rows

- Tool output uses the shared bordered frame, dim uppercase tool-name caption and monospace SDK
  text. SDK text is measured at the actual bounded width; collapsed blocks clip at the bottom of
  the third complete visual line and report the exact `… N more`, without a column estimate or
  a horizontal scroller. Live tool events retain the actual name for their captions.
- Reasoning uses the secondary-tone frame/body and `· reasoning` caption. At most six measured
  lines start open; longer reasoning starts collapsed. Click/tap toggles both directions on Home
  and Thread, and an explicit user choice survives new measurements and streaming.
- Added an optional local SDK `LightText.onTextLayout` callback; the full output is shaped once,
  with its measured visual lines driving the viewport and remainder. The composer shares the
  same border width/shape tokens. Existing SDK callers and server protocol remain supported.
- Unit coverage checks measured-line clamp/remainder policy, bounded-width/unbounded-height
  text constraints, captions, threshold boundaries and wheel-reader expansion overrides.
  A test-only Robolectric/Compose SDK UI test measures a 400-character unbroken line in a
  411×472 dp viewport, checking actual SDK text wrapping and glyph bounds. App tests separately
  cover clamping/expansion; no Android device/emulator is used. The Light plugin rejects
  activity imports and Robolectric in tool tests, so platform coverage belongs to the SDK module;
  its policy and the tool's dependency set remain unchanged.

No adb/emulator, installation, screenshots, live-dashboard upload, physical-wheel or visual acceptance,
release signing, or push. LP3 layout, system picker availability and real dashboard integration remain
unverified. Accepted specs are not synced. Obsidian remains unavailable
(`/home/gav/Documents/obsidian-vault/Home.md` not found); no vault note was changed.

### Verification

After the final code edit, with the requested Android/JDK environment:

```sh
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug :sdk:ui:testDebugUnitTest --tests com.thelightphone.sdk.ui.LightTextLayoutTest --continue --console=plain
```

**BUILD SUCCESSFUL in 12s.** All four requested gates passed; **331 app tests, zero
failures/errors/skips**. The targeted SDK native-layout test also passed (**1 test**, 2.981 s
on its executed run; up-to-date in the final gate run). It verifies actual 400-character
monospace wrapping and every glyph's horizontal bounds at LP3-shaped dimensions, not the
whole application's visual design or the system picker.

Initial tool-side Robolectric coverage was rejected by SDK policy and moved into the SDK UI
test boundary without weakening policy. Corrected ktlint wrapping and the loopback fixture's
handling of a connection closed before its request was written. Existing SDK publication,
deprecation and AGP compile-SDK-37 warnings remain.

Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. Version stays **0.2.4 / code 108**.

## 2026-11-28 — group 7: device approvals and reconnect recovery

Local/development lane; owner SDK `../light-sdk`, `main` at
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3` (`gavdevs/light-sdk`).
Pre-existing SDK edits are untouched. Package remains `dev.loosewire.hermeslight`.

- Reconnect queries pending approvals for all runtime sessions, including idle ones, plus the
  selected and hoisted conversations. Opening a session queries again after runtime resume,
  eliminating the initial session-list/selection race. One stale session cannot prevent recovery
  of another. Snapshot parsing validates every entry before absence may settle old requests;
  connection/event revision guards retain newer pushes.
- Pending decisions remain hoisted across navigation and feed the Home strip. No recovery path
  submits a decision. Only explicit wheel/touch activation sends the permitted response.
- Approval wire choices remain `once` / `deny` / permitted `always`, with `all:false`; clarification
  uses its actual `clarify.respond` / `clarify.lock` protocol. `approval.received` is a display
  acknowledgement, not proof the user answered: attention clears only on confirmed settlement
  or expiry. This safety distinction follows the gateway contract, not the older spec's wording.
- The requesting tool/site is rendered separately from the question. Initial decision wheel focus
  wins over restored transcript position; expiry removes actions and shows
  `expired — answer on desktop`.

No adb/emulator, real-phone approval, live gateway, screenshots, signing, publication or push.
Task 7.3 remains unchecked: the owner's real approval/thumb verification is not performed.
The Obsidian vault is unavailable (`/home/gav/Documents/obsidian-vault/Home.md` not found);
this evidence note records the durable update instead.

Verification after the final group-7 code edit, using the requested Android/JDK environment:

```sh
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 11s.** All four gates passed. Initial ktlint wrapping failures were corrected.
Coverage includes cold/idle reconnect recovery, malformed snapshot safety, navigation/strip retention,
tool payload parsing, permission-gated actions, acknowledgement/expiry, and decision-first restoration.
Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`; no visual or hardware acceptance is claimed.

## 2026-11-28 — group 8: private diagnostics and deliberate report submission

Local/development lane and SDK revision unchanged from group 7; no SDK source changes.

- Diagnostics uses an in-memory, bounded last-200-event ring. It records connection changes,
  RPC method/code/safe outcome messages, voice transitions, page loads and error categories.
  Request parameters, credentials, transcript text, drafts and attachment contents are not retained.
  RPC `message` is a trusted outcome category rather than arbitrary gateway prose: an error can
  echo unrelated user text that parameter/token matching cannot reliably redact.
- Status-line long-press opens an SDK-widget overlay, not a seventh permanent navigation screen.
  It shows app metadata, host-only endpoint, buffer summary, existing wheel/microphone/BrightControl
  information, and scrollable recent events. `Show` exposes the complete scrollable report without
  pretending the SDK provides a clipboard action.
  Metadata and event text share the wheel-scrollable viewport; long endpoint/debug lines cannot
  push the event area off the short phone display. Show/Send and send feedback remain outside it.
- `Send to Hermes` is explicit and single-flight. It creates or reuses a session titled
  `Hermes Light diagnostics`, then submits the entire report as one ordinary prompt through the
  existing resume/activity/queue/submit/receipt path. A refusal or unknown transport outcome is
  not labelled sent and never triggers an automatic repeat. Existing session drafts remain hoisted.
- BuildConfig version fields come from `lighttool.toml`; no second hardcoded application version.

No adb/emulator, installation, live send, screenshots or LP3 visual/wheel acceptance.
Actual device interaction remains unverified.
No signing, publication or push. The canonical Obsidian vault remains unavailable; no vault note
was changed.

Verification after the final group-8 code edit, with the requested Android/JDK environment:

```sh
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 18s.** All four gates passed. Tests cover exact 200-event eviction,
whole-buffer report shape/order, host-only endpoints, credential/token/body redaction, gateway
success/rejection/disconnection outcomes, repeated page-load retention, and one-turn titled-session
submission/reuse/refusal. Initial wrapping failures and the incorrect assumption that voice State
was an enum were corrected before this run. Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`.

## 2026-11-28 — group 9: 0.3.0 / code 110 metadata

`tool/lighttool.toml` is the version source: **0.3.0 / code 110**, as explicitly requested,
superseding the task's older code-109 wording. Package remains `dev.loosewire.hermeslight`.
No permissions, capabilities or server-package changes. Diagnostics reads the generated version
fields rather than a copied constant.

This remains a local/development debug artifact using the owner's SDK composite at
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`. Existing SDK changes remain untouched.
No adb/emulator, physical approval, visual acceptance, live diagnostic send, release signing,
publication, installation or push. Tasks 7.3 and 9.2 remain owner acceptance/publication gates.
The unavailable Obsidian vault was not changed; this evidence is the durable project record.

Final verification after the version change, with the requested Android/JDK environment:

```sh
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 11s.** All four requested gates passed at version **0.3.0 / code 110**.
Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. No release publication or device proof
is implied by the successful build.

## 2026-11-28 — group 10: actionable decision messages (0.3.1 / code 111)

The recorded AVD failure is the baseline: a real clarify displayed only `clarify`, no options,
then timed out after 300 seconds. It was not reproduced in this implementation run.

- Decisions now map to one request-keyed message carrying question, supplied tool/site context,
  and option actions. The reading surface expands actions into independently focusable/tappable
  SDK text rows; option labels remain verbatim text, not canvas drawing.
- Direct notification bodies and wrapped event payloads share ingestion. Approval replay refreshes
  existing payloads without duplicating or reopening terminal decisions. Explicitly denied blanket
  permission cannot expose `Always`; the ordinary two choices are `Yes` and `No`.
- Arrival selects Yes/the first clarify option without activating it. Both Home and Thread use
  the same reader action path; transcript auto-follow cannot scroll a pending decision away.
  Unit coverage exercises parsing → conversation/thread mapping → reader focus → explicit click,
  response parameters, sending, settlement and expiry.
- Responses retain canonical prompt/generation fences as applicable and request identity.
  Approval sends `all:false`; `Always` is its permitted choice token, not blanket `all:true`.
  A display acknowledgement is not settlement. Sending/settled/expired messages have no options;
  expiry says `expired — answer on desktop`. Terminal replay cannot revive Home attention.
- Cold connect keeps the existing active/idle-session `approval.pending` recovery path and
  validates snapshots before treating absence as settlement. Clarify has no pending-query RPC.
  `session.resume` previously discarded the gateway's still-open decisions; it now projects
  `pending_clarify`, `open_requests`, and canonical `prompts`, with the same projection on
  `session.info`. Resume recovery binds the stored conversation before the runtime alias exists.
  Snapshot representations are alternatives, not duplicate questions. Replayed locked/skipped
  answers stay non-actionable, and a fully answered replay is settled, not an attention prompt.

Version source: `tool/lighttool.toml`, **0.3.1 / code 111**. Package remains
`dev.loosewire.hermeslight`; permissions and capabilities unchanged.
Local/development lane, owner SDK `../light-sdk` main at
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`; pre-existing SDK edits remain untouched.

No adb/emulator, installation, live gateway response, screenshot, publication or push.
Parent acceptance must force a clarify, inspect the real option text nodes, and capture the
LP3-shaped surface. Automated state coverage is not visual/device proof.
The Obsidian vault remains unavailable (`/home/gav/Documents/obsidian-vault/Home.md` not found);
this evidence note is the durable project record instead.

Final verification after the last code/test edit, with the requested Android/JDK environment:

```sh
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 10s.** All four requested gates passed. Initial wrapping failures and
two replay tests using fully answered prompts as pending fixtures were corrected; generation
refresh tests now retain an unanswered batch question, while separate coverage proves fully
locked/skipped replay settles. Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`.
This is automated local build/state proof only; parent device acceptance is still outstanding.

## 2026-11-28 — group 11: bounded stop delivery

The owner's reported “stopping, then nothing happens” is the baseline, not a rerun on a device.

- Stop no longer depends on the possibly stale conversation running flag. Thread rendering also
  includes authoritative live-session membership when offering Stop. The tap reserves the stop
  synchronously; a second tap cannot resume or interrupt again while it is pending.
- `session.interrupt` targets the resumed runtime id, or the stored id when resume fails. Its
  `not_running` status clears running/live membership and the streaming caret, with `already finished`.
- After an acknowledgement with no settle event for **5 seconds**, `session.active_list` re-reads
  authoritative state. A live turn says `stop sent — still running` and offers Stop again; an idle
  snapshot clears the run. A failed re-read says `stop sent — state unknown`, never permanent
  `stopping`. Stop revisions and connection guards reject stale completions. Another message in
  the same turn retains the timeout; a genuinely new turn invalidates the old stop.
- Queued cancellation remains the separate `prompt.cancel {session_id, admission_id}` path.
  Regression coverage includes resume failure, runtime targeting, stale-false state, `not_running`,
  acknowledgement without settlement, duplicate taps, errors, and new-turn/old-timeout races.

Final code verification for the combined groups 11/13 working tree, with the requested environment:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 18s; 393 tests, zero failures/errors/skips.** All four gates passed after the
last code/test edit. Initial ktlint wrapping and a nullable gateway-result signature were corrected
before this successful run. Existing SDK publication and compile-SDK-37 warnings remain.

Package/version remain **dev.loosewire.hermeslight, 0.3.1 / code 111**. Local/development lane;
owner SDK `../light-sdk`, main at `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, with existing SDK
edits left untouched. Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`.
No adb/emulator, device installation, screenshot, physical-wheel/visual acceptance, publication
or push. The canonical Obsidian vault is unavailable (`Home.md` not found); no vault note changed.

## 2026-11-28 — group 13: clarify tool JSON becomes decision text

- Read-only inspection of the real loopback dashboard confirmed the captured tool-role clarify
  result: `responses[].question`, `choices_offered`, `status: unanswered`, `user_response: null`,
  `outcome: undelivered`. No new prompt or decision was submitted to that dashboard.
- REST ingestion parses **raw tool content**, including JSON strings, before a lossy
  `display_content: clarify` can hide it. Each response becomes a question plus verbatim SDK text
  option rows and the tool caption. Neither collapsed nor expanded presentation exposes its JSON.
- Pending choices use the existing wheel/touch reader path. Activation sends `clarify.respond`
  with the label as both `response` and `answer`, the current runtime session id, and only the
  supplied `clarify_id` / `request_id` / `question_id`. This tool-result path does not invent
  request ids or use the separate event protocol's `clarify.lock`.
- Acknowledged answers keep the chosen label and remove the choices. Sending disables them;
  duplicate taps cannot submit again. Authoritative `status: answered` shows the supplied answer,
  even with an undelivered outcome. Unanswered undelivered/expired results retain every label
  disabled with `expired — answer on desktop`; wheel activation cannot send or navigate.
- **Approval payload inspection:** the real approval-probe session contained two completed
  `terminal` tool results with keys `output`, `exit_code`, `error`, `approval`. `approval` was a
  string saying the flagged command was **auto-approved by smart approval**, not a pending request
  or choice list. No approval-shaped tool decision was found in that session. Those results remain
  ordinary tool output; inventing approval buttons for already-executed commands would be unsafe.
  Existing gateway-event approval handling is unchanged.
- Exact long captured JSON and the owner's literal short A/B/C fixture are covered. Tests also
  cover raw-content precedence over display captions, all labels, answered/expired states,
  optional ids, multiple questions, verbatim whitespace, explicit wheel activation and double taps.
  No new icons or emoji glyphs.

Verification is the final four-gate command recorded under group 11, after all code/test edits:
**BUILD SUCCESSFUL in 18s; 393 tests, zero failures/errors/skips.**
Package/version remain **dev.loosewire.hermeslight, 0.3.1 / code 111**; SDK and artifact unchanged.
No adb/emulator, installation, screenshot/UI dump, real response submission, publication or push.
SDK text-node use and reader state are covered statically/unit-tested, not LP3 visual/device proof.
Parent acceptance must inspect the actual option text nodes on the phone-shaped surface.
The canonical Obsidian vault remains unavailable; this evidence note records the durable state.

## 2026-11-28 — group 12: composer v4 and compact chrome (0.3.2 / code 112)

Owner feedback replaces the composer-v3 text glyph contract; app-owned controls must not rely
on an emoji font. Version source is `tool/lighttool.toml`: **0.3.2 / code 112**, package
**dev.loosewire.hermeslight**.

- Composer: monochrome drawing paths, independent Stop and Send (Send queues during a running
  turn), no left rule/divider on icon controls, one outer 1 dp field border. Collapsed field is
  bounded at 56 dp with 40 dp action targets and 20 dp icons.
- Model picker: composer-owned wheel-list overlay, not a seventh navigation destination.
  Selection is session-scoped; a gateway confirmation is a separate explicit action, never
  automatically accepted. Errors retain the previously confirmed model and the draft.
- Chrome: one 44 dp Home/Thread header, 32 dp back target and caption-size name; tool blocks
  retain their caption and single outer 1 dp border without inner rules.
- The SDK editor and hold-wheel draft flow remain separate from Send; closing the model picker
  returns to the existing composer without submitting text.

Reference-client evidence: `hermes-mobile`'s `ChatModelSwitchDelegate` sends a session model
selection through its config-set abstraction; `data/ws/SessionMutations.kt` translates that into
**`session.mutate`, operation `model`**, with revision/generation fences and `{model, provider,
confirm?}` payload. That authority path, not a global config PATCH, is the session choice contract.
The configuration source is **`GET api/config`** (selected profile, `include_defaults=false`).
Like the reference picker, **`GET api/model/options`** optionally enriches provider catalogs.
The session model and revision/execution-generation fences come from resume/info and the
session-list snapshot; missing fences are shown as an error rather than guessed.
Regression coverage includes catalog shapes, session-versus-default precedence, loading/failure
state retention, acknowledged model changes, explicit confirmation, stale scopes and event parsing.

Local/development lane: owner SDK `../light-sdk`, branch `main`, revision
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, origin `gavdevs/light-sdk`. Existing SDK edits were
left untouched. No official-builder compatibility or signed release is implied.

No adb/emulator, installation, live model mutation, screenshot of the actual app, physical-wheel
acceptance, publication or push. The task explicitly forbids adb/emulator; LP3 visual acceptance
remains pending. The canonical Obsidian vault is unavailable (`Home.md` not found); this change's
evidence and roadmap are the durable project record, with no vault note changed.

12.7 required no code change: `FramedBlock` already draws the one 1 dp border; `ToolBlock` and
`ReasoningBlock` contain only their caption, measured output and optional expansion caption.
The rule in `ThreadNotices` is outside these blocks. Existing outer wheel-focus indication is
not an inner divider.

Throwaway host geometry check read the actual dimension constants: **56 / 40 / 20 / 44 / 32 dp**
(field / target / icon / header / back). All bounds passed for the **411×472 dp** budget.
Header plus field leaves 372 dp before the model row, notices and spacing; three icon targets
leave 279 dp before text padding at 399 dp inner width. This is only dimensional proof, not
Compose rendering or actual LP3 visual acceptance. No temporary script was retained.

Initial implementation verification (superseded by the wheel-access correction below):

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 12s.** All four requested gates passed. JUnit XML totals: **418 tests across
40 classes; zero failures, errors or skips**. The initial run caught ktlint wrapping and one
focus-test traversal that skipped the Attach step; these were corrected before the final run.
Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. Existing SDK publication/compile-SDK
and redundant-branch warnings remain. This proves local build/state behavior, not actual
rendering, live gateway mutation or physical-wheel acceptance.

Post-review wheel-access correction: nonempty Home/Thread readers now end with an explicit
**Message controls** action row. A wheel click there focuses Model; the next down-turn reaches
Stop while running (then Send). Turns at transcript ends retain their hard stops, tool clicks
still expand, and approval focus still wins on arrival. This closes the tool-only-history case
without requiring touch, a draft or a successful voice take merely to reach Model/Stop.
The new reader-activation test exercises default selection, explicit entry, idle/running control
traversal, no external message activation, and preservation of the empty-thread placeholder.

Final verification after the wheel-access correction and the last test import edit used the
same four-gate command above: **BUILD SUCCESSFUL in 2s**. JUnit XML totals: **419 tests across
40 classes; zero failures, errors or skips**. The correction's first run found only import
ordering, corrected before this final run. Artifact path and no-adb/emulator/visual-acceptance
limits are unchanged.

## 2026-11-28 — group 14: lead with unanswered decisions (0.3.3 / code 113)

Owner's AVD evidence on 0.3.2 is the baseline: the tool-JSON clarify rows already render, but sit
above the assistant's final prose and outside the opening viewport. No device reproduction was run.

- Decision attention now includes unanswered, undelivered tool results with disabled choices.
  They remain disabled; attention never grants response permission or auto-answers.
- The reader separates the scroll anchor (caption/question) from wheel selection (first option).
  Opening/recovered decisions outrank the saved prose position. Live decisions use the same target.
  Restoration, late recovery and prepend anchoring have one scroll owner, so an old prose anchor
  cannot overwrite the decision jump. Ordinary recomposition does not keep stealing wheel focus.
- Home counts recovered unanswered tool decisions as `1 decision` (pluralised for multiple),
  with the selected session as its open target. Existing approval/clarification notices remain.
  Sending/answered decisions no longer request attention. Expired rows still say answer on desktop.
- Android-free regression covers pending and exact captured undelivered JSON with later prose,
  saved/default positions, caption scroll anchor, first-option selection, Home strip destination,
  inert expired activation, and clearing attention after acknowledgement.
- Version source: `tool/lighttool.toml`, **dev.loosewire.hermeslight, 0.3.3 / code 113**.
  No widgets, frame shapes, voice bindings, permissions or dependencies changed.

Local/development lane: owner SDK `../light-sdk`, `main`,
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, origin `gavdevs/light-sdk`; existing SDK edits untouched.
No official-builder compatibility or signed release is implied.

Verification command:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**BUILD SUCCESSFUL in 25s.** All four gates passed after the last code edit. JUnit XML totals:
**421 tests across 40 classes; zero failures, errors or skips**.
Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`.

No adb/emulator, installation, live response, publication or push. Actual LP3 visual acceptance
remains pending: a block fitting the viewport starts at its caption; an oversized block necessarily
requires wheel paging. Unit state targets are not a claim that every label fits simultaneously.
Canonical Obsidian vault unavailable (`Home.md` not found); no vault note changed.

## 2026-11-28 — group 15: explicit thread/composer focus zones (0.3.3 / code 113)

Owner's phone report is the baseline; no device reproduction was run.

- Home and Thread now spend a down-turn at the reader's newest boundary entering Composer.
  Long-message paging remains inside the reader until that boundary. Composer stays pinned
  outside the transcript and requests bring-into-view when focused; no history load or restore
  runs on this transition.
- Composer up explicitly selects the newest real reader row and scrolls it into view, rather
  than resuming an earlier selection. Further up-turns use normal reader paging/navigation.
  The oldest boundary still loads only while `hasOlder`; it never wraps.
- Removed the synthetic Message controls row and its action/optional reader mapping. The last
  reader row is now real content, including a decision option when that ends the transcript.
  Send, Model, Stop, Attach and attachment removal remain reachable through composer chrome.
- The composer field uses the exact shared `wheelFocusMark` used by `FocusRow`, not its old
  underline. Tapping it sets Composer focus before opening the SDK editor.
- Home/Thread wheel state is remembered above the editor branch, scoped to session and profile.
  Keyboard entry, SAVE and reopening with a nonblank draft retain Composer. Removed the obsolete
  editor-close revision/reset that previously forced Send on remount. Voice completion while the
  reader is mounted still focuses Send; decisions still take priority on arrival.
- Group 14 decision scroll ownership, caption anchor, first-option selection and arrival focus
  are unchanged. Existing decision regressions pass with the synthetic reader row removed.
- Unit regressions cover both zone round trips, bounded oldest-row navigation and older-load
  flags, real-last-message selection without activation/transcript replacement, chrome access,
  and composition removal/re-entry across keyboard/draft changes, including nonblank reopen.
  Session/profile changes reset retained focus. Tests do not render Android UI or measure pixels.
- Identity unchanged: **dev.loosewire.hermeslight, 0.3.3 / code 113**.

Local/development lane: owner SDK `../light-sdk`, `main`,
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, origin `gavdevs/light-sdk`; existing SDK edits untouched.
No dependency, permission, signing configuration or distribution-compatibility change.

Final verification after the last code edit:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/check-square-corners.sh && ./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**Square-corner guard: ok. BUILD SUCCESSFUL in 13s.** All requested gates passed after removing
the keyboard-close focus reset and extending the nonblank-draft reopen regression.
JUnit XML: **423 tests across 41 classes; zero failures, errors or skips**.
Focus regressions: ConversationWheelFocusTest 2, HomeWheelFocusTest 14, ComposerChromeTest 6.
Decision regressions: ToolClarificationTest 10, ConversationRowsTest 15; all passed.
Artifact: `tool/build/outputs/apk/debug/tool-debug.apk`.
The initial gate run found only ktlint wrapping/signature issues; corrected before the final run.
Existing SDK publication and compile-SDK/AGP compatibility warnings remain.

Throwaway host geometry check read the production constants: 56 dp composer plus 44 dp header
leave 372 dp of the 411×472 dp panel before notices and spacing. Passed; this is not rendering proof.
No adb/emulator, installation, physical-wheel test, screenshot, live gateway action, publication
or push. Actual LP3 focus-mark visibility and bring-into-view acceptance remain pending.
Canonical Obsidian vault unavailable (`Home.md` not found); intended update saved temporarily as
`local://hermes-light-focus-vault-update.md`, with no vault note changed.

## 2026-11-28 — group 16: whole-block focus

Owner report: the composer focus mark looked like a left border beside the input. Removed that
mark entirely. Composer selection now washes the full 56 dp row with theme content ink at 12%
alpha and doubles the shared square frame from 1 to 2 dp. Idle composer retains its 1 dp frame.
Message/list rows use the same selected fill/frame; idle rows have neither. No layout shift,
inner field border, new widget, voice binding or navigation change.

`WheelFocusStyleTest` covers both zones' focused/idle styles and their shared selected treatment.
README documents the new focus state and the existing explicit thread/composer boundary.

Verification after the final code edit: `scripts/check-square-corners.sh` **ok**; requested
`ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug` **BUILD SUCCESSFUL
in 15s**. Used JDK 21, the requested Android SDK and both explicit JDK installation paths.
JUnit XML: **425 tests / 42 classes, zero failures, errors or skips**.
An initial compile failure from removing imports also used by `RuleLine` was fixed before this run.

Local/development SDK: `../light-sdk`, `main`, `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`,
origin `gavdevs/light-sdk`; pre-existing SDK edits untouched. Identity remains
`dev.loosewire.hermeslight`, 0.3.3 / 113. APK: `tool/build/outputs/apk/debug/tool-debug.apk`.
No adb/emulator, rendered screenshot, installation, signing release, publication or push.
LP3 visual acceptance remains unverified, as required by this run's no-emulator constraint.
Canonical vault unavailable (`Home.md` and `Projects/Projects.md` absent); no vault note changed.

## 2026-11-28 — group 17: wheel burst filtering

Owner report is app-side sensitivity, not BrightControl. A sliding gap of at most 90 ms joins
notches into one burst, even across a long flick. Thread/data lists spend the leading notch;
composer/chrome, Menu, Setup, Attach, session actions and model confirmations need a pair in
the same direction within that burst. Isolated notches never accumulate across pauses.
Once spent, a burst cannot move again after a reversal, recomposition or thread/composer zone
transition. Tall-message paging remains intact, with at most one reader operation per burst.
Diagnostics report text uses reader sensitivity; its action controls require a pair.

`WheelScroll` shares one filter between native SDK delivery and the Compose fallback. Raw
`WheelTalk` still sees every notch before filtering, preserving held-wheel/shutter cancellation,
press spending, release and diagnostics counts. Keyboard arrows remain immediate and are
distinguished from physical rotary keys. Live listening turn-to-cancel bypasses the filter.
SDK editor bindings remain untouched.

Tests cover 10 notches / 300 ms = one row, separated notches, stray composer input, one control
per deliberate burst, direction reversal, exact 90 ms boundary, zone transitions, cancellation
bypass and keyboard/rotary classification. README records the interaction contract.

Final requested gates: `scripts/check-square-corners.sh` **ok**;
`ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug` **BUILD SUCCESSFUL
in 16s**, same requested build environment/JDK paths as group 16.
JUnit XML: **434 tests / 43 classes; zero failures, errors or skips**.
Local/development lane, SDK revision and package/version unchanged from group 16.
APK: `tool/build/outputs/apk/debug/tool-debug.apk`. No adb/emulator, hardware-wheel timing
measurement, screenshot, install, publication or push; on-device acceptance remains pending.

## 2026-11-28 — group 18: model list icon and ambient caption (0.3.4 / 114)

Replaced composer model text with the SDK `LightIcons.LIST`/`LightIcon`, 20 dp inside a fixed
40 dp square target immediately beside Attach. Touch and wheel activation retain the existing
model-list action. There is no model-name text or text-dependent model width in the composer.
The current model is marked by provider/model identity, case-insensitively; the same identity
selects the initial row when reopening the picker.

Home and Thread show the confirmed model in the existing 44 dp top bar. Title and model have
separate bounded text slots, each one line with ellipsis, so a long session title cannot consume
the model's allocation. Connection warnings and long-press Diagnostics remain intact.
No model caption appears until a model is known. Pending/guarded local picks do not change it;
gateway acknowledgement updates both the ambient caption and current-row marker.

`ComposerChromeTest` covers the SDK list-icon token, fixed target/glyph footprint and known/unknown
ambient labels. `ModelSelectorTest` now asserts ambient labels before/after acknowledgement,
unchanged labels during confirmation, and identity-based current marking. These are host unit
contracts, not a claim that an Android composable was rendered.

Version source: `tool/lighttool.toml`, **dev.loosewire.hermeslight, versionCode 114 /
versionName 0.3.4**. No dependency, permission, signing configuration or SDK edits.
Local/development SDK revision/lane remains as recorded in group 16.

Final verification after the last code edit:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/check-square-corners.sh && ./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**Square-corner guard: ok. BUILD SUCCESSFUL in 13s.**
JUnit XML: **435 tests / 43 classes; zero failures, errors or skips**.
APK: `tool/build/outputs/apk/debug/tool-debug.apk`. Existing SDK publication and compile-SDK/AGP
compatibility warnings remain.

Throwaway host geometry script read the production target/height tokens. At 411 dp, after
known row margins and fixed controls, the field receives **275 dp idle / 235 dp running**;
text after field padding receives **263 / 223 dp**. Height remains 56 dp. This is a geometry
budget only, not rendering/font/clipping proof; no throwaway repository file was created.

No adb/emulator, installation, physical-wheel test, screenshot, live gateway action, publication
or push. LP3 contrast, long-caption truncation and physical-wheel acceptance remain pending.
Canonical Obsidian vault unavailable; intended durable update saved as
`local://hermes-light-focus3-vault-update.md`. No canonical note or hub was changed.

## 2026-11-28 — group 20 and group 19 confirmation (0.3.5 / 115)

Root cause: `message.done` cleared `Conversation.running` but left `liveSessions` populated.
`threadUi()` then restored running from that second flag. `message.complete` also left local
running untouched and did not trigger the terminal refresh path.

Gateway reduction now updates the conversation and live-session membership together. `done`,
`error`, `message.done`, final non-paused `message.complete`, idle `session.status` and idle
`session.info` clear running, stopping and the streaming caret. Completion retains the answer
without claiming transcript delivery. A paused completion retains live activity until the
active-list verdict; every completion triggers the same refresh as done/error. Active snapshots
on open, resume/reconnect, refresh and send still win over remembered flags, except when a newer
turn event arrived during that request.

A controller-owned watchdog runs only while Home/Thread's session is visible and the app is
foregrounded. After 60 seconds without session turn activity, it queries `session.active_list`.
It does not declare a silent turn finished: an active gateway entry keeps Stop visible and an
idle snapshot clears it. Message, reasoning, tool/process, decision and session activity reset
the monotonic silence deadline; unrelated sessions and connection chatter do not. A token only
updates the deadline, not a coroutine allocation. Leaving the thread, backgrounding, deleting
the session or changing connection cancels the watcher.

Group 19 was not fully correct after group 18: the field was 275 dp idle / 235 dp running.
The row now uses one production measurement/placement budget: fixed Attach, Model and Send,
with Stop over the field's trailing edge beside Send. At 411 dp (395 dp row content), the field
stays at x=80, width=275 and Send stays at x=355 in idle, queued, running and running+queued.
Idle/queued reserve no Stop slot; running draws the 40 dp Stop target at x=315. Preview text
is 263 dp idle/queued, 223 dp running so it cannot draw beneath Stop. Height remains 56 dp;
square frames, SDK widgets, wheel actions, editor and hold-wheel dictation remain intact.

Regression coverage: terminal signals clear both run flags and Stop/caret; reconnect/open idle
clears; active-list disagreements resolve in both directions; snapshot races preserve newer
events; a fake monotonic clock checks exactly 60 seconds, activity resets, focus cancellation
and repeated authoritative-live checks. Existing honesty/strip assertions follow the new
terminal contract. Composer tests exercise the same geometry used for production placement,
including unchanged field/arrow bounds and absent idle/queued Stop.

Version source: `tool/lighttool.toml`, **dev.loosewire.hermeslight, versionCode 115 /
versionName 0.3.5**. Local/development SDK: `../light-sdk`, `main`,
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, origin `gavdevs/light-sdk`; existing dirty SDK
files untouched. No dependency, permission, signing configuration or SDK changes.

No adb/emulator, rendered screenshot, live gateway action, installation, publication or push.
Unit/geometry checks do not prove rendered clipping, contrast or physical-wheel acceptance.
The canonical Obsidian vault is unavailable; intended update:
`local://hermes-light-running-vault-update.md`. No canonical note or hub changed.

Final verification after the last code edit:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/check-square-corners.sh && ./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**Square-corner guard: ok. BUILD SUCCESSFUL in 12s.**
JUnit XML: **442 tests / 44 classes; zero failures, errors or skips**.
Targeted classes include SessionActivity (6), SessionActivityWatchdog (4), ComposerChrome (8),
Honesty (7), StatusStrip (6) and Conversation (52), all passing.
APK: `tool/build/outputs/apk/debug/tool-debug.apk`.
Initial verification found only ktlint wrapping/indentation issues; those were corrected before
the final successful gates. Existing SDK publication, compile-SDK/AGP compatibility and
Conversation safe-call warnings remain unrelated.

## 2026-11-28 — group 21: reasoning settlement and session error ownership (0.3.6 / 116)

Reasoning distinguishes the gateway's status-only thinking placeholder from a model trace.
The live placeholder is visible only while its reply is streaming and the turn is running;
`message.complete`, `message.done`, `done` and authoritative idle/reconnect settle it immediately.
Repeated status frames replace rather than accumulate; an empty status frame clears the placeholder
without deleting a real trace. Final/available genuine reasoning wins over an echoed placeholder.
Recovered transcript rows discard status-only reasoning, and a stale `display_reasoning` status
cannot mask genuine raw reasoning. An intentionally empty dashboard projection remains empty.

`ReasoningSettlementTest` covers active/completed rendering, done signals, idle reconnect,
successive turns, repeated/cleared status frames, final traces and recovered rows.
`ApiTest` covers stored display/raw reasoning precedence.

Session failures previously wrote the global `operationError`, which `threadUi()` displayed
regardless of the failed request's session. Thread open/paging, background approval reads and
transcript refreshes now retain the requested session identity in `sessionErrors`. A healthy
thread reads only its own entry; History shows the stale session's failure on that session's row.
A successful open/page/refresh clears only the loaded session's request error. A late failure
from an old session cannot contaminate a newly created chat. Deleted/missing session state drops
its error, and reconnect clears errors from the previous connection.

Host regression coverage exercises healthy transcript loading beside a stale 404, error visibility
when selecting the failed entity, successful reopen, new-chat late failure, row-local display and
missing/deleted-session cleanup. These assertions use the production render model, not an Android
rendered screenshot.

Version source: `tool/lighttool.toml`, **dev.loosewire.hermeslight, versionCode 116 /
versionName 0.3.6**. Local/development SDK: `../light-sdk`, `main`,
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, origin `gavdevs/light-sdk`; existing dirty SDK files
untouched. No dependency, permission, signing configuration or SDK changes.

No adb/emulator, installation, screenshot, live gateway action, publication or push.
Rendered LP3 layout and physical-wheel acceptance remain unverified by request.
Canonical Obsidian vault unavailable; intended update:
`local://hermes-light-036-vault-update.md`. No canonical note or hub was changed.

Final verification after the last code edit:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/check-square-corners.sh && ./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**Square-corner guard: ok. BUILD SUCCESSFUL in 20s.**
JUnit XML: **461 tests / 45 classes; zero failures, errors or skips**.
Targeted classes: ReasoningSettlement (14), Api (32), ThreadTranscript (15),
SessionManagement (19), MissingSession (2), all passing.
APK: `tool/build/outputs/apk/debug/tool-debug.apk`.
Initial verification found a nullable local in the reasoning helper and ktlint layout issues;
both were fixed before the final successful gates. Existing SDK publication, compile-SDK/AGP
compatibility, safe-call and redundant-branch warnings remain unrelated.

## 2026-11-28 — group 22: current thread identity and tail refresh (0.3.8 / 118)

An empty or all-`missing` transcript window now resolves `latest-descendant`, fetches that tip,
and adopts it only after the fetch succeeds. The thread, draft, pending conversation state and
live-event aliases follow the adopted identity; the old reading anchor does not cross row-id spaces.
Submits and interrupts retain the resumed runtime, including final events from older runtime aliases.
Known stored aliases survive foreground reconnection in memory; runtime ids are not persisted.

A remembered-session 404 no longer clears selection or redirects to History. Failed loads retain
an explicit error and a wheel/touch `Retry transcript` action, including when older history remains.
Failed and pending loads never say `No messages yet.`; a successful genuinely empty tip still can.
Retry invokes the real thread-open path.

REST tail reconciliation runs on socket reconnect, app resume and thread focus. Resume starts REST
before the socket handshake settles; a failed remembered-anchor request cannot block the latest
window. Authoritative tail rows replace overlapping stale rows while preserving loaded older history
and bridging disjoint windows. Newer live reply revisions survive reconciliation.

Regression coverage: `ThreadTranscriptTest` (22), `ThreadRefreshTest` (3),
`ThreadLoadErrorUiTest` (7), `SessionRuntimeTest` (15). Controller tests use an isolated loopback
HTTP dashboard with the gateway unavailable, proving resume/focus refresh and 404 retry do not wait
for a socket. Reader tests activate the retry through the production action model.

Version source: `tool/lighttool.toml`, **dev.loosewire.hermeslight, versionCode 118 /
versionName 0.3.8**. Local/development SDK: `../light-sdk`, `main`,
`e7efa62bd29d001a29a261c4b5f188ebfb12eca3`, origin `gavdevs/light-sdk`; existing dirty SDK files
untouched. No dependency, permission, signing configuration or SDK changes.

Final verification after the last code edit:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/check-square-corners.sh && ./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

**Square-corner guard: ok. BUILD SUCCESSFUL in 13s.**
JUnit XML: **476 tests / 46 classes; zero failures, errors or skips**.
APK: `tool/build/outputs/apk/debug/tool-debug.apk`.
Initial verification exposed ktlint layout issues and shared-client lifecycle interference in the
new controller fixtures; formatting and isolated test clients were fixed before the successful gates.

No adb/emulator, installation, screenshot, live gateway action, publication or push.
Rendered LP3 layout and physical-wheel acceptance remain unverified by request.
Canonical Obsidian vault unavailable; intended update:
`local://hermes-light-038-vault-update.md`. No canonical note or hub was changed.

## 2026-11-30 — reconnect recovery and scroll entry (0.6.1 / 124)

OpenSpec: `openspec/changes/fix-reconnect-and-scroll/`, implemented A before B; synced requirements
in `openspec/specs/connection-and-scroll/spec.md`.

### A — Connection recovery

Shared and isolated clients now have the same 20-second WebSocket heartbeat, with REST timeouts
unchanged (connect 10 seconds, read/write 20 seconds). A missed pong follows ordinary transport
failure, generation invalidation and bounded redial. Sign-in rejection retries after 30, 60, 120,
then 300 seconds repeatedly. Every replacement dial re-probes the dashboard and reads the current
token or mints a fresh ticket; expired gated cookies trigger saved-password sign-in. Missing
credentials never fall back to a spent ticket. Handshake success resets both retry ladders.

The controller no longer turns an initially rejected handshake into a manual disconnect or lets
the initial preparation watchdog cancel the slow retry ladder. Foreground and default-network
availability redial immediately, while manual disconnect, background and missing-target guards
remain intact. Menu and Setup expose wheel/touch Reconnect; rejected sign-in remains a visible
`sign-in rejected — retrying` warning.

Default-network notifications require an additive local SDK API:
`../light-sdk/sdk/client/src/main/kotlin/com/thelightphone/sdk/LightConnectivity.kt`,
`observeDefaultNetworkAvailable()`. It uses `registerDefaultNetworkCallback`, emits every
`onAvailable` (including same-status handovers), and unregisters on collector cancellation.
No Android context escape, existing status-observer behavior change, dependency or protocol change.
`ACCESS_NETWORK_STATE` is declared in `tool/lighttool.toml` through the SDK permission allowlist.

### B — Scroll entry and latest control

Thread opens fetch the latest window, not the persisted read-marker window. The reader requests
the final row before layout and reveals content after bottom alignment, avoiding a visible top
entry. Refresh, streaming growth and completion follow the tail while attached; scrolling away
retains the reading anchor. Unchanged rows while typing do not reset the viewport. Tail following
also advances wheel selection to the latest row, so downward scrolling does not jump to an older
off-screen selection.

Home and Thread share a 44 dp square-framed SDK arrow control beside the composer when detached.
Touch or an explicit wheel step after Send jumps to latest and resumes following; appearing never
requests keyboard or wheel focus. Sessions and Bots use fresh index-zero viewports on each SDK
screen-show revision, never a selected-row or saved-list anchor. Search-sheet local anchoring is
preserved within an open Sessions screen; list/thread boundaries remain non-wrapping.

### Final verification

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/check-square-corners.sh && ./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug --continue --console=plain
```

After the last code/test edit: **Square-corner guard: ok. BUILD SUCCESSFUL in 1m 16s.**
JUnit XML: **654 tests / 67 classes; zero failures, errors or skips**.
Coverage includes heartbeat and missed pong, 4401/4403 and HTTP 401/403 recovery, the repeated
authentication ladder, handshake reset, foreground/network recovery, manual disconnect across
both ladders, current token reads, expired-cookie renewal, detached/attached refresh, jump
activation, composer navigation, non-wrapping boundaries and list re-entry at zero.

Targeted classes: GatewayRecovery (12), GatewayLifecycle (2), GatewayTransport (18),
ConnectionRecovery (3), LiveCredentialProvider (3), ScrollPositions (5), ConversationRows (20),
ConversationWheelFocus (3), ThreadRefresh (4), ThreadTranscript (22), all passing.
Earlier verification caught formatting, protected-context access, a removed footer index, and a
JUnit expression-body return type; all were corrected before the final green run.

APK: `tool/build/outputs/apk/debug/tool-debug.apk`. Generated output metadata confirms
`dev.loosewire.hermeslight`, **versionCode 124 / versionName 0.6.1**.
SDK base: local/development `../light-sdk`, `main`, `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`,
origin `gavdevs/light-sdk`. Existing dirty SDK changes were preserved. The new callback API is
required to rebuild this app; this is not an upstream-approved or official-builder compatibility
claim. Existing SDK publication, compile-SDK/AGP and unrelated Kotlin warnings remain.

No adb/emulator, installation, screenshot, live gateway action, publication or push.
Rendered LP3 first-paint/layout, actual Android callback delivery and physical-wheel acceptance
remain unverified; host tests exercise production state and navigation, not rendered pixels.
Canonical Obsidian vault was unavailable. Intended durable update:
`local://hermes-light-061-vault-update.md`; no canonical note or hub was changed.

## 2026-11-30 — explicit session ordering and refresh on return (0.6.1 / 124)

OpenSpec: `openspec/changes/add-session-ordering-and-return-refresh/`; implemented requirements
synced into `openspec/specs/connection-and-scroll/spec.md`.

Sessions now sort every first-page replacement and complete pagination merge client-side:
pinned first, latest activity descending, then id descending. `last_activity_at` takes precedence
over the legacy activity field; absent activity falls back to start time. Incoming overlapping
rows replace previous timestamps and pins before sorting. Search snapshots use the same order.
Bots retain roster order.

The SDK Sessions show hook reloads the first page on return from Thread or another destination.
Foreground reconnect already reloads that page, so its active connection job suppresses a second
show-hook request. Stack return also refreshes an active search. Refreshed first pages renew the
index-zero viewport revision; pagination preserves it. Session-navigation requests retain a
separate consumption acknowledgement, avoiding a duplicate load before navigation.

Regression coverage exercises merged pages, pins, refreshed overlapping activity, start fallback,
present zero activity, modern-field precedence, timestamp/id ties, changed activity on refresh,
unchanged bot roster, exactly one first-page request after Thread, foreground reload without
duplication, and refreshed search snapshots.

Package/version unchanged: `dev.loosewire.hermeslight`, **0.6.1 / code 124**.
SDK: local/development `../light-sdk`, `main`, `e7efa62bd29d001a29a261c4b5f188ebfb12eca3`,
origin `gavdevs/light-sdk`; pre-existing dirty SDK files untouched. No dependency, permission,
signing or SDK changes in this task; no official-builder compatibility claim.

No adb/emulator, installation, screenshot, live gateway action, publication or push.
Rendered LP3/physical-wheel acceptance remains unverified by request. The canonical Obsidian vault
is unavailable; intended update: `local://hermes-light-session-ordering-vault-update.md`.
No canonical note or hub changed.

### Verification

Initial requested full gate run: square/color guards and debug assembly passed; ktlint found a
chain-wrap issue in the new test, and **659 of 661 tests passed**. Both failures were new-fixture
startup races: one observed the bot roster before loading, and one searched before profile
initialization. New fixtures now await the settled startup route, and the bot assertion awaits
the actual roster. No production changes were needed after that run.

After the final test edit:

```sh
export ANDROID_HOME="$HOME/.local/share/light-tern-toolchain/android-sdk"
export JAVA_HOME="$HOME/.local/opt/temurin21"
export PATH="$JAVA_HOME/bin:$PATH"
scripts/check-square-corners.sh && ./gradlew -Porg.gradle.java.installations.paths="$HOME/.local/share/light-tern-toolchain/jdk17,$HOME/.local/opt/temurin21" ktlintCheck checkColorLiterals :tool:testDebugUnitTest --tests '*StartupRoutingTest.merged pages*' --tests '*StartupRoutingTest.absent activity*' --tests '*StartupRoutingTest.refresh uses changed*' --tests '*StartupRoutingTest.returning from a thread*' --tests '*StartupRoutingTest.foreground on Sessions*' --tests '*StartupRoutingTest.return to Sessions*' --tests '*SessionManagementTest' --tests '*ScrollPositionsTest' --tests '*VoicePanelTest' --tests '*ProfileRosterTest' --tests '*ApiTest' --tests '*SessionResolverTest' :tool:assembleDebug --continue --console=plain
```

**Square-corner guard: ok. BUILD SUCCESSFUL in 20s.**
Final scoped JUnit XML: **92 tests / 7 classes; zero failures, errors or skips**. Includes all six
new controller scenarios and the search/order, scroll-entry, navigation/draft, roster, REST and
session-resolution callers. The complete suite was not rerun after the test-only fixes.
Existing SDK publication and compile-SDK/AGP warnings remain.

APK: `tool/build/outputs/apk/debug/tool-debug.apk`. Generated output metadata confirms
`dev.loosewire.hermeslight`, **versionCode 124 / versionName 0.6.1**.
