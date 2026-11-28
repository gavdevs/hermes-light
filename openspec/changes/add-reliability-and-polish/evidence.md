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
