# Tasks — rebuild the wheel and dictation layers

Spec: `specs/wheel-input/spec.md`, `specs/dictation-capture/spec.md`. Design and provenance rules:
`design.md` — read it before writing any code. Do not read the removed files' content from git
history (`git show 078d885`, `git log -p` over those paths) or from any copy of the BrightHermes
tree; behaviour comes from the specs, the roadmap, and the device.

## 1. Remove the derived layer first

- [ ] 1.1 Delete `tool/src/main/kotlin/dev/loosewire/hermeslight/hw/WheelTalk.kt`,
      `tool/src/main/kotlin/dev/loosewire/hermeslight/voice/DictationTake.kt`,
      `tool/src/test/kotlin/dev/loosewire/hermeslight/hw/WheelTalkTest.kt` and
      `tool/src/test/kotlin/dev/loosewire/hermeslight/voice/DictationTakeTest.kt`.
- [ ] 1.2 Confirm nothing outside those four files referenced their internals; note the call sites
      that must keep compiling (`ThreadWheelViewModel`, `Listener`, the screens that read
      `WheelDiagnostics`).

## 2. Tests from the spec (RED)

- [ ] 2.1 `WheelInputTest`: one test per scenario in `specs/wheel-input/spec.md`, using a fake
      scheduler and a controllable clock. Cover: click vs hold split, late timer, turn-cancels-
      press, bare turn incl. rotary vs arrow, list-screen mode, orphan release, screen-away reset,
      shutter gesture, repeat-count ignore, unknown key not consumed, and the counters/warning
      threshold.
- [ ] 2.2 `DictationCaptureTest`: one test per scenario in `specs/dictation-capture/spec.md`.
      Cover: continuous capture while decoding, window bounds and stride, single-flight, final
      window shorter than a window and inside the previous ownership range, seam duplicate
      removal, no shared words, commit vs cancel, 300 s ceiling, cancel during decode.
- [ ] 2.3 Run the suites and record them failing for the right reason (compilation of the removed
      symbols is not a test failure — the new types must exist as stubs first).

## 3. Implement the wheel layer

- [ ] 3.1 `hw/WheelInput`-equivalent (keep the file name `WheelTalk.kt` and the existing public
      surface: `dispatch(keyCode, down, repeatCount)`, `onClick`/`onHoldStart`/`onHoldEnd`/
      `onHoldCancel`/`onTurn(steps, rotary)`, `voiceEnabled`, `reset()`, `HOLD_MS`, `keyOf`,
      `WheelDiagnostics` + `WheelCounters`) so call sites do not change.
- [ ] 3.2 No Android imports except the SDK device-key table; time and scheduling injected.
- [ ] 3.3 Constant `HOLD_MS = 320`.

## 4. Implement the take layer

- [ ] 4.1 `voice/DictationTake.kt` rewritten to the spec: 56 s backlog buffer, 28 s window / 24 s
      stride with midpoint ownership, single-flight decode, final-window emission with tail
      retention, commit/release/endCapture/cancel, `previewFailed`, and the 300 s ceiling.
- [ ] 4.2 Stitcher: timestamped anchor path and text-only suffix/prefix path, both with the
      final-window leniency; no duplicated seam word, no dropped tail.
- [ ] 4.3 Everything crossing capture/decode/UI threads synchronised on the take's monitor.

## 5. Diagnostics wording and documentation

- [ ] 5.1 The swallowed-key line names the class of cause and both remedies: BrightControl per-app
      rule set to hands-off, or an app constraint excluding `dev.loosewire.hermeslight` in a
      remapper (Key Mapper, Button Mapper).
- [ ] 5.2 `README.md`: add the remedy next to the push-to-talk section — with BrightControl
      installed the per-app rule must be hands-off; with a remapper installed the wheel-press map
      must exclude Hermes Light (constraints are evaluated before the key is consumed).
- [ ] 5.3 Keep the emulator/on-device check honest: the `Menu` → diagnostics readout still shows
      press/turn/take/cancel counts.

## 6. Provenance corrected (only after the replacement lands)

- [ ] 6.1 Remove the "Ported from BrightHermes" headers from any surviving file (none expected).
- [ ] 6.2 `NOTICE`: delete the BrightHermes permission lines; if nothing else in the app derives
      from it, no BrightHermes entry remains.
- [ ] 6.3 `AGENTS.md` §6: state the rule for third-party code — MIT/Apache-2.0 code keeps its
      copyright and permission notice; first-party code needs none.
- [ ] 6.4 `openspec/config.yaml` context: replace the "Reuse: BrightHermes (owner) freely" line.
- [ ] 6.5 `docs/research/00-two-apps-and-apis.md`: mark the reuse policy as historical, not a
      current instruction.

## 7. Gates and verification

- [ ] 7.1 `export ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk; export
      JAVA_HOME=$HOME/.local/opt/temurin21`
- [ ] 7.2 `./gradlew :tool:testDebugUnitTest -PlightSdk.path=/home/gav/Projects/light/light-sdk`
- [ ] 7.3 `./gradlew ktlintCheck checkColorLiterals -PlightSdk.path=/home/gav/Projects/light/light-sdk`
- [ ] 7.4 `./gradlew :tool:assembleDebug -PlightSdk.path=/home/gav/Projects/light/light-sdk`
- [ ] 7.5 LP3 AVD `mealforge_lpi3_ui_test_v1` on `emulator-5584`: hold-to-talk starts and sends,
      a click still acts, a turn still scrolls, turn-while-held cancels, and one take crosses a
      28 s boundary with its tail intact.
- [ ] 7.6 `npx -y @fission-ai/openspec validate rebuild-wheel-and-dictation --strict`
