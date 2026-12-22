# AGENTS.md — Hermes Light

Instructions for any agent (Hermes, OMP, Codex, Claude) working in this repository.

## What this is

A Light SDK–native Hermes client for the Light Phone III. Small on purpose: six screens, one
thread, one deck. When a feature would add a seventh screen, it belongs on the desktop client
instead.

## Non-negotiables

1. **The phone is the constraint.** Design for 411×472dp, wheel + thumb, and a 3.92" OLED. New UI
   must be measured on the LP3-shaped emulator (see §Verification) before it counts as done.
2. **The SDK is the UI.** Use `com.thelightphone.sdk` widgets (`LightText`, `LightTopBar`,
   `LightBarButton`, `SimpleLightScreen`, `LightThemeTokens`). Material3 is allowed only where the
   SDK has no equivalent, and never for chrome (bars, sheets, chips, dialogs of the app's own).
3. **Wheel first.** Every list and thread must be driven by `WheelScroll`; every actionable row is
   focusable and openable with the wheel click; back returns one level. Keyboard/touch still work.
4. **Voice is a primary input.** Hold-wheel push-to-talk (`WheelTalk`) must stay working on every
   screen that accepts text. Never regress it for a layout change.
5. **Honest agent UI.** Streaming, tool activity, approvals and errors are shown as they are:
   nothing is claimed complete before the gateway says `done`; approvals are never auto-accepted;
   a dropped socket says so.
6. **Licenses.** BrightHermes is the owner's own code. Hermes Mobile is Apache-2.0: copied or
   derived code keeps its headers and gets an entry in `NOTICE`. Never copy anything else in.

## Build and gates

```bash
export ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk
export JAVA_HOME=$HOME/.local/opt/temurin21        # JVM 21 for all tool variants
./gradlew :tool:assembleDebug
./gradlew ktlintCheck checkColorLiterals           # color guard: no hardcoded Color literals
./gradlew :tool:testDebugUnitTest
```

- JDK 21 for `lintVital`/release; portable adb at `~/.local/opt/platform-tools`.
- Releases are built and signed **locally**, never in GitHub Actions (Actions stay disabled on the
  owner's forks; signing keys never leave the machine).
- Versions are plain (owner instruction 2026-12-21): tag `vX.Y.Z`, `versionName = "X.Y.Z"` in
  `tool/lighttool.toml`, `versionCode` +1 on every release — no `-alphaNN` suffix. BrightMarket reads
  the newest **non-prerelease** release, so a release meant for the catalogue is never a prerelease
  and carries exactly one `.apk` asset. The listing contract is `docs/brightmarket.md`.
- Local debug signing: `~/keys/hermes-light/hermes-light-dev.jks`, alias `hermes-light-dev`,
  standard development password `android` (not a release key). Override the path with
  `-Phermes.signingStore=/path/to/hermes-light-dev.jks`. Never commit or upload this key.
- SDK generates the manifest and Android activity; `MainActivity` is the `@InitialScreen`
  `LightScreen` receiving a `SealedLightActivity`, not an Android activity subclass.

The SDK's `LightTextInputEditor` uses Compose `TextFieldState` and its embedded LP3 keyboard:
no platform `EditText`, long-press paste, keyboard paste key, or password-manager autofill surface.
Setup therefore owns explicit Paste actions until the SDK provides clipboard support; do not add
an autofill flow. The SDK plugin blocks `LocalContext` in tools, so Setup reads the system clipboard
through Compose's `LocalClipboard` bridge instead. Token/password rows remain masked and feedback
contains only the trimmed character count, never clipboard contents.

## Verification

- LP3 AVD: `mealforge_lpi3_ui_test_v1` on `emulator-5584` (1080×1240 @ 420dpi = 411×472dp).
  Disable its HOME app while driving: `adb shell pm disable-user --user 0 com.mealforge.lightphone`
  (re-enable afterwards).
- Screenshots: `adb exec-out screencap -p` → `~/Projects/light/hermes-light-audit/` (private QA
  captures; never commit). The BrightMarket listing images are separate: `docs/screenshots/NN-name.png`,
  committed, sorted by filename, captured on the LP3 AVD against the **sanitized demo gateway** only
  (fake bots and chats — never the owner's real Hermes state, sessions or tokens).
- Live gateway for manual testing: the owner's dashboard over Tailscale, or a loopback dashboard on
  the host reached via `adb reverse tcp:9121 tcp:9121` (token auto-extraction, no credentials).

- BrightControl (`com.gios.lightcontrol`): its per-app rule for `dev.loosewire.hermeslight`
  must be **Off / hands-off**, or wheel clicks and camera presses may never reach the app.
  `com.thelightphone.*` and `com.gios.*` are hands-off by default; our package is not.
  Long-press the Thread status line for click/turn counts, microphone grant and BrightControl
  detection. An SDK key handler cannot recover a key swallowed upstream.

## Workflow

- OpenSpec first: every feature starts as a change under `openspec/changes/`, is implemented, and
  only then synced into `openspec/specs/`. `openspec/roadmap.md` owns sequencing.
- One commit per task group. ktlint + color guard green at every commit.
- Keep diffs small and additive; the app should stay under ~10k LOC for M1–M3.

## UI house rules (non-negotiable)

- **Square corners.** Nothing bordered is rounded: no `RoundedCornerShape`, no `drawRoundRect`, no
  `CornerRadius(...)`. Frames use `RectangleShape` via `common/FramedBlock.kt`. Run
  `scripts/check-square-corners.sh` with the gates; it fails on any rounded corner.
- **No emoji.** Controls are drawn vectors or SDK icons; text glyphs that render as emoji are a defect.
- **One frame constant.** Border width and shape live in `common/FramedBlock.kt` so the composer, tool
  blocks and decision blocks cannot drift apart.
