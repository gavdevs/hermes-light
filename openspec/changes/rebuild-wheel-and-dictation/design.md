# Design — rebuild the wheel and dictation layers

## Provenance protocol (the point of this change)

This is an independent implementation from a written contract, not a legal clean room: the same
author and agents have seen the earlier code, so we do not claim clean-room provenance. What we do
claim, and can verify, is:

1. **The specification comes first.** `specs/wheel-input/spec.md` and
   `specs/dictation-capture/spec.md` state the behaviour as requirements and scenarios before any
   implementation exists. Behaviour facts (window sizes, the 320 ms hold, the 300 s ceiling, the
   seam rules) are facts about the product, not expression; they are restated here from the
   roadmap, the accepted change specs and device observation.
2. **The derived files are deleted before anything is written.** Task 1 removes
   `WheelTalk.kt`, `DictationTake.kt` and their tests from the tree, so no implementation starts
   from a copy.
3. **Nobody reads the old content.** `git show 078d885`, `git log -p` over those paths, and the
   deleted `gi-os/BrightHermes` tree are all off-limits for content. Repository history is not a
   source for this task.
4. **API compatibility is a constraint, not a copy.** The new types keep the surface the call
   sites already use (`WheelTalk.dispatch(keyCode, down, repeatCount)`, the hold/click/cancel
   callbacks, `voiceEnabled`, `WheelDiagnostics`, and `DictationTake`'s window/result model), so
   the change stays contained. Matching a signature is not expression.
5. **Tests come from the spec.** Each scenario in the two spec files maps to at least one test,
   written before the implementation and observed failing first.

Review should refuse the change if the new files are substantially similar to the removed ones —
line structure, comment prose, or identifier-for-identifier translation. Independent expression
from these requirements is the deliverable.

## Layering

```
key event (Android)                    :tool …/ui  (ThreadWheelViewModel, screens)
      │  keyCode, down, repeatCount
      ▼
WheelTalk  (pure Kotlin, injected clock + scheduler, no Android imports)
      │  onClick / onHoldStart / onHoldEnd / onHoldCancel / onTurn(steps, rotary)
      ▼
   app state  ──►  Listener ──►  DictationTake  (pure Kotlin, injected sample rate)
                                     │  next()/complete()
                                     ▼
                              dashboard transcription
```

Both replacement units stay Android-free and unit-testable on the JVM: time arrives through an
injected millisecond clock, the hold timer through an injected scheduler, audio through explicit
`FloatArray` windows.

## Key decisions to keep

- **One clock, one timer.** A held wheel never repeats on the LP3, so tap-vs-hold is decided by
  elapsed time, never by key repeat. A late main-looper callback must lose to the clock: on
  release, if the press outlasted the hold threshold and nothing else spent it, the take starts
  anyway rather than being lost.
- **A turn spends the press.** Physically you cannot keep the wheel held while turning it under
  the thumb without it being a deliberate move, so a turn during a press is a cancel, not a
  scroll, and the following UP acts on nothing.
- **Voice on list screens.** With `voiceEnabled = false` there is no hold timer: a press is always
  a click, turns always scroll, and a turn still spends the press so press-and-turn never clicks.
- **Counters are the diagnosis.** "Hold does nothing" has two causes — a key swallowed before the
  app, or a key that arrived and was ignored. Only arrival counters separate them, so they stay.
- **The final window is never dropped.** The tail of a take is the part the old 28 s buffer threw
  away; the contract makes tail retention a requirement with its own scenario, not an emergent
  property.

## Diagnostics wording (fix folded into this change)

The hint currently reads *"In BrightControl, set the per-app rule for dev.loosewire.hermeslight to
Off (hands-off)."* That is one instance of a general failure: any key-filtering accessibility
service that owns the wheel click hides it — BrightControl (wheel tap → flashlight by default) or a
remapper that replaces it (Key Mapper, Button Mapper). The hint must name the class of cause and
the two concrete remedies, because the owner's phone now runs Key Mapper with BrightControl removed.

## Risks

- **Tail retention and seam duplication** are the two behaviours that took real bug fixes to get
  right (`fix-dictation-tail`, repeated seam words, ambiguous anchors). They are requirements with
  scenarios here; the emulator check must include a take that crosses a 28 s boundary.
- **300 s ceiling.** The cap is a product decision (memory and decode latency on a 3.92" phone),
  carried over unchanged; it stays a constant with a test, not an incidental buffer size.
- **Call-site drift.** If the new surface needs a genuine change, stop and record it in
  `tasks.md` rather than editing the screens opportunistically.
