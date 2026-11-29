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

- [x] 10.1 Map `approval.request`, request-bearing `approval.pending`, and `clarify.request` into one message per request with question, tool/site context and option actions; replay updates rather than duplicates; `Always` requires permission.
- [x] 10.2 Wheel: decision arrival targets `blockingDecisionFocusId`; unit coverage follows parsing, state reduction, reader selection and explicit wheel activation.
- [x] 10.3 Activation sends `approval.respond` / `clarify.respond` with request identity, shows `sending…`, and removes options on confirmed settlement or expiry.
- [x] 10.4 Cold connect recovers approvals with `approval.pending` and clarify via `session.resume` / `session.info` snapshots (`pending_clarify`, `open_requests`, `prompts`) as well as gateway replay.
- [x] 10.5 Unit tests: one clarify message with N option actions; an approval disallowing `all` has exactly Yes/No; focus and terminal-state coverage.

Parent acceptance remains pending: force a real clarify on the LP3 emulator, read verbatim option
labels from the UI dump, and record a screenshot. This task's implementation run explicitly forbids
adb/emulator use; no device proof is claimed here.

## 11. Stop must actually stop (owner: "says stopping, then nothing happens")

Reported baseline: `AppController.stop` returned early unless `running && !stopping`, required a
successful resume, and ignored the interrupt result. Missing settlement events could strand the UI
on `stopping`; a stale-false running flag made the tap a no-op.

- [x] 11.1 Attempt the interrupt whenever the UI shows a turn running; do not gate on a flag that may be stale.
- [x] 11.2 Send `session.interrupt` with the resumed runtime id, falling back to the stored id when resume fails; read the result (`status`) rather than ignoring it.
- [x] 11.3 Terminal states: ack with `not_running` clears running and says `already finished`; no settle within 5 s re-reads the session state and says `stop sent — still running` (never a permanent `stopping`).
- [x] 11.4 Cancel a queued prompt with `prompt.cancel` where that is what is queued; the two paths are distinct.
- [x] 11.5 Tests: resume-fail fallback, ack-without-event timeout, not_running, and that a second tap cannot double-fire.

## 12. Composer v4 and chrome (owner feedback)

- [x] 12.1 No emoji anywhere in the UI. Replace `↑ ⏸ ⏳ +` with drawn monochrome icons (or SDK icons): arrow, square, and a small dot/clock for queued. Nothing may depend on the emoji font.
- [x] 12.2 Remove the divider/left border on the send control; only the outer field border remains.
- [x] 12.3 While a turn runs, show BOTH controls: a square stop and an arrow send (send queues). While idle, the arrow only.
- [x] 12.4 Shrink the composer: collapsed field height ≤ 56 dp, icon targets 40 dp with a 20 dp glyph, top row padding tightened; the send icon may not dominate the row.
- [x] 12.5 Model picker in the composer area: a compact model label (current model, truncated) that opens a wheel list of available models from `GET api/config` (provider + model); selecting sets the model for this session and the label updates.
- [x] 12.6 Top bar: reduce to one 44 dp row — 32 dp back target, bot/session name at caption size, no second row; reclaim the space for the thread.
- [x] 12.7 Tool blocks: keep one 1 dp border, drop inner dividers, keep the caption line.
- [x] 12.8 Tests: icon state mapping, collapsed height constant, model selector state, top-bar height constant.

## 13. Clarify arrives as a tool message with JSON — render it (device evidence, 0.3.1)

Captured from the dashboard (`GET api/sessions/<id>/messages`), role `tool`, `display_kind` null:

```json
{"responses":[{"question":"You asked for three choices — here they are. Which should I pick up now?",
  "choices_offered":["Hermes Light — next step on the phone app (dev.loosewire.hermeslight)",
  "Hermes Mobile LP3 — audit loop or next release on hermes-mobile",
  "Something outside the Light projects (research, planning, Isengard, admin)"],
  "status":"unanswered","user_response":null}],"outcome":"undelivered"}
```

On the device this rendered as a framed box reading `CLARIFY` / `clarify` — no question, no options —
and the turn ended with "The question didn't reach you". So the decision rows must be built from the
tool message JSON, not from a decision event.

Response shape (reference client): `clarify.respond {session_id, response: <label>, answer: <label>,
clarify_id?, request_id?, question_id?}`.

- [x] 13.1 When a `tool` message's content parses as JSON with `responses[].choices_offered`, render a decision block: the `question` text, then one row per choice with the label verbatim, plus the tool caption. Never print raw JSON for these messages.
- [x] 13.2 Tapping a row sends `clarify.respond` with the label as both `response` and `answer` (plus ids when present), marks the block `answered` with the chosen label, and disables the other rows.
- [x] 13.3 `status: answered` → show the chosen label, no rows. `outcome: undelivered`/expired → rows disabled with `expired — answer on desktop`.
- [x] 13.4 Same treatment for an approval-shaped tool message if one exists (inspect a real approval payload first; if approvals also arrive as tool JSON, mirror this).
- [x] 13.5 Unit test using the exact JSON above as a fixture: three labels, question text, answered state, expired state.
- [x] 13.6 Apply the composer-v4 rules from group 12 to any icon used here (no emoji).

## 14. Decision block must come into view (evidence on 0.3.2)

Confirmed on the AVD: the clarify block DOES render from the tool-message JSON — caption `CLARIFY`,
`tool: clarify`, then one row per choice with the labels verbatim. It was simply **above the viewport**;
without scrolling up, the screen showed only the assistant's prose re-ask, which is why it reads as
"nothing came through".

- [x] 14.1 When a decision arrives (live event or recovered on open), scroll the thread so the decision block is fully visible and give it focus; never rely on the user finding it.
- [x] 14.2 If the block is already above the fold when the thread opens, mark it in the Home strip ("1 decision") and lead with it on open.
- [x] 14.3 Test: a thread whose last message is prose and whose decision block sits above scrolls to the block on open.

## 15. Focus must come back to the composer (owner: "it won't ever scroll back into the composer")

Cause: group 3 made the thread's bottom a hard stop to kill the wrap-and-rescroll. That removed the
only transition downward, so once the wheel moves focus out of the composer into the thread there is no
route back.

Group 15 supersedes group 3's thread-bottom hard stop and the group 12 Message controls row.
Lists and the thread's oldest end remain bounded; composer chrome is reached through the composer.

Focus model to implement (two zones, both exits explicit, no wrap, no reload):

- [x] 15.1 Thread → composer: a down-turn while the last message is focused moves focus to the composer (and scrolls it fully into view). It MUST NOT jump to the top of the thread and MUST NOT reload anything.
- [x] 15.2 Composer → thread: an up-turn while the composer is focused returns focus to the last message (scrolling it into view), then continues normally upward through messages.
- [x] 15.3 Thread top: an up-turn loads older only while there is more, then does nothing.
- [x] 15.4 The composer's focus state is visible (same focus ring used elsewhere), and tapping the composer sets that focus.
- [x] 15.5 Tests for the focus machine: composer→thread→composer round trip, no wrap, no reload, and no focus loss when the keyboard opens.

## 16. Focus must look like focus (owner: the indicator shows up as a left border next to the input)

- [x] 16.1 Composer focus is a whole-row state, not a rule: when focused, the composer block fills with a low-contrast wash and its border thickens (or inverts), so the eye lands on the block. No stray left-edge bar.
- [x] 16.2 Message-row focus uses the same treatment family (filled block or inverted text), so a focused row and a focused composer cannot be confused with a divider.
- [x] 16.3 Tests: focus style tokens resolve for focused vs unfocused in both zones.

## 17. Wheel sensitivity is ours to fix

Cause: every notch is applied immediately. LightOS sends notches 35–60 ms apart while the wheel is
turning, so a flick scrolls far further than it should — worst in the composer where each notch changes
state.

- [x] 17.1 Coalesce a burst: notches arriving within 90 ms of each other count as ONE step (leading notch applies, the rest are absorbed); a notch after a pause applies as a new step.
- [x] 17.2 Per-zone step size: thread/list = 1 row per coalesced step; composer and other short lists = 1 step requires two notches (a deliberate turn), and never move more than one item per burst.
- [x] 17.3 Tests: burst of 10 notches in 300 ms = 1 step; two separated notches = 2 steps; composer ignores a single stray notch.

## 18. Model chip becomes an icon (owner: free the composer space for text)

- [x] 18.1 Replace the model text in the composer with a small list icon in the left group (next to `+`); tapping it opens the model list as it does today, with the current model marked.
- [x] 18.2 The chosen model still shows somewhere ambient — the thread status line or the top bar — one truncated line, never inside the composer.
- [x] 18.3 Tests: icon presence, selection updates the ambient label, composer width recovers.

## 19. Stop appears only while something is running (owner)

Today both controls are always drawn, so the composer permanently shows a stop square against an idle
session. It must be conditional.

- [x] 19.1 Idle: only the send control (arrow). No stop square, no reserved space where it would be.
- [x] 19.2 Running: stop square AND send arrow (send queues). Queued-only state: arrow with the queued marker, no stop.
- [x] 19.3 The control group must not shift the field with it appears: the arrow keeps its position and the stop appears beside it.
- [x] 19.4 Tests: idle/running/queued → visible controls, and no layout shift (same field width in all three).

## 20. Stale "running" keeps the stop control on screen (evidence on 0.3.3)

`composerControls(...)` already sets `showStop = running`, and an idle session on the AVD shows only the
arrow. So the permanent stop the owner sees is a **stale running flag**, not a layout rule: the app
thinks a turn is live after it has ended, and keeps offering Stop.

- [x] 20.1 Running must clear on every terminal signal: `done`, `error`, a `message.complete` for the last turn, and on any reconnect/refresh that reports the session idle.
- [x] 20.2 Watchdog: if the app has had no turn event for 60 s while the session is focused, re-read the session's live state and clear a false running flag.
- [x] 20.3 The stop control follows only reconciled state: never show stop for a run the gateway no longer reports (server's active list is the tiebreaker).
- [x] 20.4 Tests: done clears, error clears, reconnect-with-idle clears, watchdog clears after silence, and a genuinely running turn keeps stop visible.

## 21. Two small defects seen while verifying 0.3.5

- [x] 21.1 Reasoning row keeps saying "formulating…" after the reply has landed (seen on the AVD: hermes had already answered while the reasoning block still read `(-_-) formulating...`). The reasoning block must settle when its turn ends.
- [x] 21.2 A stray `Not found on the dashboard (HTTP 404)` hint renders at the top of a brand-new chat. It belongs to a stale session row, not the open thread — it must not appear in a session that loaded fine.

## 22. Latest messages missing / thread opens empty (owner, reproducibly)

Reported: the newest agent messages often do not appear, and opening a session sometimes says "No
messages yet." even though it has plenty. Checked: `GET api/sessions/{id}/messages` answers correctly
for the parameters the app uses (limit/offset/order/include_compacted all return the transcript), so the
fault is the **id** or the refresh path, not the query:
- we open and fetch with the stored/selected id; a branched or compacted session's stored id can hold no
  messages while its tip does — a 200 with an empty list, which the UI renders as "No messages yet.";
- a thread opened before the socket settles is never re-fetched, so the tail stays stale.

- [ ] 22.1 On open: fetch; if the window comes back empty (or all rows are missing), resolve the current tip via `latest-descendant`, fetch again with that id, and adopt it for the thread and for submits.
- [ ] 22.2 Distinguish failure from emptiness: a 404/transport error must show an explicit error with retry — never "No messages yet." for a session that exists.
- [ ] 22.3 Refresh the tail on every reconnect, on app resume, and when a thread regains focus: fetch the latest window and reconcile (replace the last window, keep loaded history).
- [ ] 22.4 Live delta that arrives for a session whose thread is open but whose id differs (stored vs runtime) must still land in the open thread.
- [ ] 22.5 Tests: empty-first-fetch → descendant refetch; 404 → error not empty; resume refreshes tail; alias-id delta applies.
