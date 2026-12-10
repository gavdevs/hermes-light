# Rebuild the wheel and dictation layers from our own spec

## Why

Two files in `:tool` are derived work: `hw/WheelTalk.kt` and `voice/DictationTake.kt` were ported
from `gi-os/BrightHermes` in `078d885` ("port owner stitcher and SDK wheel adapter"), and the repo
records that in their file headers, in `NOTICE` lines 29–31, in `AGENTS.md` §6, in
`openspec/config.yaml` ("Reuse: BrightHermes (owner) freely") and in `docs/research/00-two-apps-and-apis.md`.

That wording is wrong and it costs us freedom: `gi-os/BrightHermes` is MIT, © 2026 Giovanni Lupo. It
is not the owner's code, and renewed permission is not the mechanism — MIT's condition is that the
copyright and permission notice travel with the derived source. The owner has decided not to
depend on that app at all: the local clone and the phone-side relay are gone, and the ported layer
is to be replaced by our own implementation so the app carries no third-party application code.

The owner's instruction (2026-12-09): *"let's just rebuild it from the ground up… it doesn't matter
anymore, we can just build anything we want."*

## What changes

1. `hw/WheelTalk.kt` is replaced by an independently written wheel-input layer built to the
   behaviour contract in `specs/wheel-input/spec.md` — not to the old code.
2. `voice/DictationTake.kt` is replaced by an independently written take/stitching layer built to
   `specs/dictation-capture/spec.md`.
3. `WheelTalkTest.kt` and `DictationTakeTest.kt` are deleted and re-derived from the spec's
   scenarios; tests are written before the implementations (RED first), not adapted from the
   ported ones.
4. Provenance is rewritten to match reality: the file headers stop claiming upstream source,
   `NOTICE` loses the BrightHermes/Roll permission lines, `AGENTS.md` §6 states the licence rule
   that applies to any future third-party code, and `openspec/config.yaml` loses the "reuse
   freely" line.
5. Two known defects are fixed on the way, because the rewrite is the cheapest moment:
   - the swallowed-key hint names only BrightControl, while a replacement key-filtering service
     (Key Mapper, Button Mapper) produces the identical symptom;
   - the README documents no remedy for that case.

## What does not change

- The user-facing behaviour: hold the wheel to talk, release to send, turn while holding to
  cancel, a click acts, a bare turn scrolls, the full-area listening panel, the 300-second cap.
- Every other file: gateway transport, screens, deck, setup, usage panel.
- No new screen, no new dependency, no change to the SDK baseline.

## Impact

- `tool/src/main/kotlin/dev/loosewire/hermeslight/hw/WheelTalk.kt` — replaced
- `tool/src/main/kotlin/dev/loosewire/hermeslight/voice/DictationTake.kt` — replaced
- `tool/src/test/kotlin/dev/loosewire/hermeslight/hw/WheelTalkTest.kt` — deleted, rewritten
- `tool/src/test/kotlin/dev/loosewire/hermeslight/voice/DictationTakeTest.kt` — deleted, rewritten
- Call sites (`ThreadWheelViewModel`, `Listener`, screens) — kept compiling, ideally untouched
- `NOTICE`, `AGENTS.md`, `openspec/config.yaml`, `README.md`, `docs/research/00-two-apps-and-apis.md`
  — provenance corrected
