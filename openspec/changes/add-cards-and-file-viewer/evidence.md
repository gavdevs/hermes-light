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
