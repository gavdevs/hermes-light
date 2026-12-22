# Hermes Light

**Your Hermes agent, sized for the Light Phone III.**

A Light SDK–native Android app (Kotlin, Compose, LightOS widgets) that puts the useful half of the
Hermes dashboard on the phone — live sessions, history, bots, cron and approvals — in a form a
thumb-and-wheel device can actually carry.

Hermes Light is not a port. It is a small, purpose-built client:

- **Conditional status strip** — one line for running turns and pending notices; zero height when idle.
- **Thread below** — read and send in any session, streamed live. Voice runtime remains blocked (below).
- **Wheel-first** — scroll, page, open, back; no chrome, no chip rows, no sheets that eat the screen.

## Screenshots

![Chats](docs/screenshots/01-chats.png)
![A thread](docs/screenshots/02-thread.png)
![Menu](docs/screenshots/03-menu.png)
![About](docs/screenshots/04-about.png)

Captured on the Light Phone III–shaped emulator (411×472dp) against a sanitized demo gateway.
These are the BrightMarket listing images: `docs/screenshots/NN-name.png`, sorted by filename,
`01` is the cover.

## Listing

BrightMarket (G-I-O-S) lists Hermes Light as `dev.loosewire.hermeslight` in `productivity`. The
listing's name and summary live in
[`gi-os/brightmarket-index/apps/dev.loosewire.hermeslight.yml`](https://github.com/gi-os/brightmarket-index/blob/main/apps/dev.loosewire.hermeslight.yml);
the index reads the **newest non-prerelease release** (exactly one `.apk`), these screenshots, and
the repo's own `docs/icon.png` when present. Full contract: `docs/brightmarket.md`.

## Lineage

| | used for |
| --- | --- |
| [gi-os/BrightHermes](https://github.com/gi-os/BrightHermes) | the body: Light SDK shell, wheel widgets, `WheelTalk` hold-to-talk + dictation, deck-tile model, protocol-honest UI patterns. |
| [Hy4ri/hermes-mobile](https://github.com/Hy4ri/hermes-mobile) (Apache-2.0) | the brain: the Hermes dashboard REST/WS contract — sessions, messages, streaming events, approvals, clarify, cron, auth. |
| [lightphone/light-sdk](https://github.com/lightphone/light-sdk) | the design system and app framework (`SealedLightActivity`, `LightText`, `LightTopBar`, wheel helpers). |

Reuse and attribution rules live in `AGENTS.md`; the protocol surface is documented in
`docs/research/`.

## Status

M1 implementation adds the SDK composer, pending/queued sends, streaming replies, stop/cancel and
explicit inline approval/clarify decisions to M0.3's paged transcripts and encrypted connection
profile. The status strip follows live turn and approval state. Menu links Sessions, Bots, Cron,
Settings and About; no deck placeholder or Material chrome.

**Voice is not accepted:** the current BrightHermes port source is an offline sherpa-onnx/Parakeet
pipeline, not `SpeechRecognizer`, and caps takes at five minutes. Preserving that source while
providing the required runtime needs an owner decision; see the M1 evidence and unchecked tasks.
No emulator/phone verification or alpha4 publication is implied.

## Local build

```bash
export ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk
export JAVA_HOME=$HOME/.local/opt/temurin21
export PATH=$JAVA_HOME/bin:$PATH
./gradlew ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleDebug
```

The `:tool` module uses the owner's SDK composite build at `../light-sdk`; override with
`-PlightSdk.path=/path/to/light-sdk`. Compile/target SDK 37, min SDK 34, JVM 21. The SDK plugin
generates the manifest and Android activity from `tool/lighttool.toml`; `MainActivity` is its
`@InitialScreen`. This is a local/development lane, not a verified official builder release.

The included SDK plugin compiles with a JDK 17 toolchain even though the tool targets JVM 21.
If Gradle cannot discover one, install `mise install java@temurin-17` and pass
`-Porg.gradle.java.installations.paths="$(mise where java@temurin-17)"` to the build command.

The debug key stays at `~/keys/hermes-light/hermes-light-dev.jks` (see `AGENTS.md`). Create it on
another workstation with:

```bash
mkdir -p ~/keys/hermes-light
keytool -genkeypair -keystore ~/keys/hermes-light/hermes-light-dev.jks \
  -storetype JKS -storepass android -keypass android -alias hermes-light-dev \
  -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Hermes Light Development"
```

Debug artifact: `tool/build/outputs/apk/debug/tool-debug.apk`. Tool Manager upload uses light-tern's
developer inbox HMAC protocol, with TLS verification enabled:

```bash
./gradlew :tool:uploadTool -Pdevice.ip=192.168.1.42 -Pdevice.token=<hex-hmac-key>
```

No upload, emulator install or hardware acceptance is implied by a local build. The parent/owner
must verify the pages and wheel/back behavior on the LP3-shaped emulator, then first connect
on the real phone. Acceptance and remaining checks live in
`openspec/changes/add-send-streaming-and-voice/{tasks,evidence}.md`.

## Connection and controls

Setup accepts an HTTP(S) dashboard base URL, including reverse-proxy path prefixes. Token mode
extracts the loopback SPA token or accepts a pasted token. Password mode discovers providers,
establishes the dashboard cookie and obtains short-lived WebSocket tickets. The entire connection
attempt is bounded by 25 seconds; credentials are saved only after the socket authenticates.
HTTP is for trusted development networks: credentials and transcripts are otherwise exposed.
Profiles and per-session read positions are AES-GCM encrypted with an Android Keystore key; app
data backup must not be used to transfer that key to another device.

Turn the wheel to focus/scroll, click to open or expand, back to return one level. Home and Thread
always expose Menu. Menu has Sessions, Bots, Cron, Settings and About, with live resource counts
(providers in Settings; retained diagnostic events in About). Back follows Thread → Sessions → Menu → Home;
thread long-back opens Menu. Elsewhere long-back opens Setup.
Wheeling beyond the thread's oldest row never changes focus or navigates elsewhere.
On Home and Thread, turning down past the newest message focuses the composer; turning up from
the composer returns to the newest message without wrapping or reloading.
Bots lists profiles with model and description, without session counts. Click resolves the profile's
canonical `Bot Chat` every time, including hidden chats; missing chats are created with that exact
title, born hidden. Newer side chats never replace it. Bot long-press and wheel hold do nothing;
Sessions remains the separate, global history.
Menu renders locally persisted session/bot/cron counts immediately. Background refreshes run at most
once every five minutes (including failed attempts); failures retain last-known counts.
Settings shows the connection host, profile and token presence; Edit connection reuses Setup.
Startup saves immediately: New session, a bot's canonical Bot Chat, Last used session, or Sessions list.
Sessions list is the default and the fallback for unknown choices or a missing last-used session.
Returning after process death applies the saved choice; ordinary foreground reconnects keep the page.
The strip prioritizes pending approvals, then clarifications, then running sessions; idle means no
strip and no reserved space. Setup starts with an editable loopback address, saved only after connection succeeds.
Tool rows show names (call ids only as a fallback) and outcomes; tool/reasoning rows expand and
timestamps are available on demand. Secondary text uses the next SDK tone (`content`).
The composer uses drawn monochrome controls: Send always sends (queues during a running turn).
Stop appears only for a live turn. Completion, errors and idle reconnect snapshots clear it;
after 60 seconds without turn activity in the visible session, the app checks the gateway again.
The gateway's active list decides disagreements; a slow live turn keeps Stop. The SDK editor
saves the draft without sending.
Stop sits over the trailing field edge beside Send, without moving the field or arrow; idle and
queued-only drafts reserve no Stop space. A live turn leaves less room for preview text.
The SDK list icon beside Attach opens the model picker, with the current model marked.
The confirmed model shows in a separately truncated top-bar caption, never in the composer;
a selection changes only this session after gateway acknowledgement.
Expensive-model confirmation requires a separate explicit action. The compact field is 56 dp;
the one-row thread/Home header is 44 dp. Tool blocks retain a single outer border and caption.
Composer chrome remains wheel-reachable through Send, Model and Attach, including tool-only threads.

Focus selects the whole composer row with a low-contrast wash and a thicker square frame.
Transcript/list selection uses the same filled-frame treatment, not a left-edge divider.
Wheel notches separated by at most 90 ms form one sliding-gap burst: a flick moves at most one
row/reader step, even if it lasts longer than 90 ms. Composer chrome and fixed control lists
(Menu, Setup, Attach, session actions and confirmations) require two same-direction notches in
the same burst; a lone notch does nothing. A pause longer than 90 ms starts a new burst.
Voice turn-to-cancel and keyboard navigation bypass this filter.

Sends remain pending until gateway evidence, and rejected text returns to the draft with a retry
row. Queued cancellation uses its admission receipt. Stop waits for gateway completion; a lost RPC
reply is outcome-unknown, not permission to resend. Approval Yes/No/Always and clarify rows require explicit activation;
Always appears only when permitted. Nothing answers automatically or on navigation.

Sessions has a top-bar SEARCH action (wheel up past New session). The SDK editor filters loaded
titles and previews live, case-insensitively, with `N of M` in the header. CLEAR restores the list;
Back clears an active query before leaving. Hold the wheel on a session, or long-press it, for
Rename / Delete. Rename uses the SDK editor; Delete needs the separate confirmation naming the
session. Rows change only after server success; failures keep the original row. Search and rename
editors support hold-wheel dictation without sending a prompt.

Chrome uses SDK widgets only. The annotated transcript-span renderer uses foundation `BasicText`
because the active SDK's `LightText` accepts only `String`; its typography and colors still come
from `LightThemeTokens`. The in-repo `WheelScroll` driver implements the BrightHermes wheel contract
using SDK device keys; it does not add the unallowlisted `com.gios:light-common` dependency.
