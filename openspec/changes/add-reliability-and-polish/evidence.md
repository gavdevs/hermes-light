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
