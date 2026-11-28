# Tasks — add-reliability-and-polish

Order is deliberate: data loss first, then structure, then looks. One commit per task; gates green at
every commit (`ktlintCheck`, `checkColorLiterals`, `:tool:testDebugUnitTest`, `assembleDebug`).

## 1. Voice: never lose a take (data loss — highest priority)

Root causes: `Listener` and `DictationTake` share a hard 300 s cap (`CAPTURE_SAMPLES = CAPTURE_RATE *
300`), and the commit path after a capped or failed take returns no text.

- [x] 1.1 Remove the 5-minute cap from both classes; a take ends only on release or cancel.
- [x] 1.2 On release, ALWAYS commit what exists: if the final window decode fails or times out, the stitched partial text goes into the composer with a one-line note (`last window failed — text kept`), never discarded.
- [x] 1.3 Partial text stays visible and grows while held — no visible reset when a window completes, and the panel keeps the same scroll position as text arrives.
- [x] 1.4 While held, a new window's text is appended where the previous ended, so the visible text never jumps backwards or re-types itself.
- [x] 1.5 Tests: 10-minute synthetic take completes and commits; decode failure on the last window keeps the earlier text; cancel still discards.

## 2. Thread completeness (missing messages, missing history)

- [x] 2.1 Loading newer/older must terminate: no request when `hasNewer`/`hasOlder` is false, and the flags come from the response (`has_more`), not from list length.
- [x] 2.2 On screen open and after reconnect, reconcile against the REST transcript: replace a window of messages rather than append, so duplicate and missing rows cannot accumulate.
- [x] 2.3 A gap reported by the server (message ids non-contiguous) triggers a targeted refetch of that window.
- [x] 2.4 Tests: pagination termination, reconcile de-duplication, gap refetch, reconnect.

## 3. Wheel stops at the ends

- [x] 3.1 At the bottom of a thread, a down-turn does nothing (no focus jump to the composer, no wrap, no reload); at the top, an up-turn loads older only while `hasOlder`, then nothing.
- [x] 3.2 The same rule on Sessions, Menu and Bots: ends are ends.
- [x] 3.3 Tests for the focus machine: no transition out of the thread at either end.

## 4. Bots: the real profile roster

- [x] 4.1 Load the roster from the dashboard's profiles (default / chef / forge / any others), with each profile's display name; show session counts per bot.
- [x] 4.2 Remove every inherited fixed bot name (UiModels default, UiMapping fallback); fall back to the profile name, then `Hermes`.
- [x] 4.3 A bot row opens that bot's sessions; a thread opened from a bot keeps its name in the top bar.
- [x] 4.4 Tests: roster mapping (empty, one, many), profile/Hermes defaults, name resolution per thread.

## 5. Composer v3

- [x] 5.1 Full-width bordered field (1 dp white border, 12 dp radius), text left-aligned, no cut-off; the label sits inside the border.
- [x] 5.2 Send control is compact: an arrow glyph driven by state (`↑` send, `⏸` stop while running, `⏳` queued) with the word dropped; the whole control is 48 dp square with 4 dp padding.
- [x] 5.3 A `+` action opens a two-row sheet: `Photo` (image picker → `POST api/chat/image-upload`) and `File` (document picker → `POST api/files/upload`), attaching to the next send; attachments show as one line above the field with a remove action.
- [x] 5.4 Tests: attachment state machine (attach, remove, send, failure keeps attachment), glyph mapping per state.

## 6. Tool and reasoning rows

- [x] 6.1 `terminal` / tool rows render as a bordered block: 1 dp border, label (`terminal`) in a dim caption line, output in a monospace-ish face, first 3 lines shown with `… N more` and a tap to expand.
- [x] 6.2 Reasoning is a bordered, dimmer block with a `· reasoning` caption, collapsed by default in long threads.
- [x] 6.3 Tests: line clamping and expansion state.

## 7. Approvals on the device

- [x] 7.1 Render `approval.request` as the blocking row set the spec defines (question, tool, Yes / No / Always when allowed), reachable by wheel, focus on Yes.
- [x] 7.2 Nothing auto-answers; a pending approval survives navigation and shows in the Home strip.
- [ ] 7.3 Verification on the phone with a real approval (owner's thumb) — recorded in evidence.

## 8. Diagnostics and "send to Hermes"

- [x] 8.1 A ring buffer (last 200 events) records: connection changes, RPC method + code + safe message category, voice state transitions, page loads, and errors — no tokens, no message bodies.
- [x] 8.2 Long-press the status line opens Diagnostics: buffer summary, app version, host-only endpoint, the last 20 events, `Show` (full-screen scrollable report), and `Send to Hermes`.
- [x] 8.3 `Send to Hermes` creates (or reuses) a session titled `Hermes Light diagnostics` and submits the buffer as one turn, then shows `sent` or `could not send`.
- [x] 8.4 Tests: buffer trimming, redaction (no token/secret strings), report payload shape.

## 9. Release

- [x] 9.1 Version 0.3.0 / code 110 (owner-requested override of code 109); append evidence.
- [ ] 9.2 Parent signs and publishes alpha9 after real-device acceptance.

## 10. Decision prompts must actually draw rows (device evidence on alpha9)

Observed on the AVD, signed 0.2.5: a real `clarify.request` arrived — the thread showed a bare
`clarify` line and **no tappable options**; after the 300 s timeout the turn ended with
"Your request was not processed." The state model carries decisions (`ApprovalDecision`,
`ClarifyDecision`), and `ThreadScreen` looks for message actions starting `approval:` / `clarify:`,
but nothing turned the incoming request into those rows.

- [ ] 10.1 Map `approval.request` and `clarify.request` into thread messages with their option rows (question line, tool/site, then one action row per choice; `Always` only when `all` is permitted), keyed by the request id.
- [ ] 10.2 Wheel: the decision rows are the focus target on arrival (already referenced via `blockingDecisionFocusId`) — prove it end to end.
- [ ] 10.3 Activation sends `approval.respond` / `clarify.respond` with the request id and shows `sending…`, then the settled outcome replaces the rows.
- [ ] 10.4 A decision that arrives while the app is closed must render on the next connect (recover from `approval.pending`).
- [ ] 10.5 Verification: force a clarify on the emulator and see the rows; record a screenshot in evidence.md.
