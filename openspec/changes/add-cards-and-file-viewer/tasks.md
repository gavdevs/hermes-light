# Tasks — add-cards-and-file-viewer

Run A = file card + viewer. Run B = question shapes. Run C = secure entry. Gates after every group:
ktlint, colour guard, `scripts/check-square-corners.sh`, unit tests, assembleDebug.

## A. File card and viewer

- [x] A1.1 Detect a file result: tool content JSON with `resolved_path` (+`bytes_written`) or `path` (+`size`); derive name, extension and a human size. Other tool JSON must be unaffected.
- [x] A1.2 Render a card: filename on the first line, `ext · size` and the tool caption on the second, `open` action; square frame, one border, no emoji. Wheel-focusable like other rows.
- [x] A1.3 Full-screen viewer: `X` top-left closes and returns focus to the card; title = filename; body = text from `GET api/files/read?path=…` (decode `data_url`), monospace, wheel-scrollable, preserving leading whitespace; images render inline; anything else shows `binary · <mime> · <size>` and its path.
- [x] A1.4 Failure is named: a 404/unreadable file shows `cannot read this file` inside the viewer, with the path, and the card stays usable.
- [x] A1.5 Tests: card detection (write/read shapes, non-file JSON ignored), size formatting, text decode, failure state, viewer close restores focus.
- [x] A1.6 Regression: cards/refreshes perform zero file reads; each viewer open reads once regardless of recomposition or layout changes; unhandled fixture routes return 404 with a body; disconnected clients do not poison the fixture.

## B. Question card shapes

- [x] B1.1 Render every question in `responses[]` in order, tolerating absent `qid`; preserve `choices_offered` labels and `(Recommended)`, with offered-order multi-select toggles and `done`.
- [x] B1.2 A question with no choices opens the SDK editor for a typed answer; the answer is submitted as that question's answer.
- [x] B1.3 `status: answered` renders the chosen labels with no rows; `outcome` timed_out/undelivered/expired hides rows and skips focus with `expired — answer on desktop`.
- [x] B1.4 Tests: multi-question, multi-select, free-text, answered/expired states.
- [x] B1.5 Send one fenced `clarify.respond` per card, joining multiple answers in question order; missing `prompt_id` or `execution_generation` is read-only `answer on desktop`. No chat-message, legacy-id or lock fallback.
- [x] B1.6 Show accepted labels after success; errors leave the card answerable. Test duplicate suppression, one RPC per card and failure/retry.

## C. Secure entry

- [x] C1.1 A credential request renders a masked card: verbatim question text, one `enter` action opening the SDK editor with masked display, and `cancel`.
- [x] C1.2 The value is submitted only via `clarify.respond`, never retained in the transcript, draft store, Diagnostics or logcat; the card shows `•••• sent` labelled `secure entry`.
- [x] C1.3 Cancel discards editor values without sending and leaves the card answerable.
- [x] C1.4 Tests: masking, diagnostics-buffer exclusion, exact submit payload, cancelled flow sends nothing, failure/retry and multi-secret card submission.

## D. Phone-created chats get a dead id (blocking device verification, seen while testing file cards)

Evidence: a chat started from the phone showed `ERROR — Not found on the dashboard (HTTP 404)` and
`· Retry transcript` while the dashboard clearly held the session
(`20261129_125805_35a115 · "Write hello to /tmp/card-test.txt"`). So the app is requesting a different
id than the one the session ended up with: the id from `session.create` is provisional and the dashboard
settles on another (stored) id.

- [x] D1 Retain `session.create`'s provisional id and optional stored-id hint. Before opening, resolve `latest-descendant`, fall back on an empty/404 result to the newest session created at/after the create call within 15 seconds, verify its messages, and refresh the session list.
- [x] D2 On a session HTTP 404, resolve descendant then list-and-match and retry the session call once. A second failure names the attempted id and offers New chat alongside Retry transcript.
- [x] D3 Unknown provisional ids adopt the newest creation-time/profile match, not a recently active old session; debug-log verified id switches without prompt/title contents.
- [x] D4 Tests: stored-id hint and descendant adoption; empty/404 descendant list fallback; creation-time boundaries; failed verification and named errors; exactly one retry and no retry loop; resolved ids used for submit and interrupt.

## E. "Not found on the dashboard" on open — the approval sweep (diagnosed)

Evidence from logcat on 0.3.2-era flow and re-confirmed today:
`rpc approval.pending failed: code=4001 … session not found`, repeatedly, while the thread itself loads
fine. In `AppController` the approval sweep calls `approval.pending` for **every** session in
`desktopNotices + conversations + active + selected`, using `runtimeId(session)`; any session the gateway
does not know answers 4001 and the catch calls `operationFailure(error, session)`, which paints the
banner. Killing the app clears the conversation cache, so fewer stale ids are swept — hence "restart
fixes it".

- [x] E1 A 4001/`session not found` from `approval.pending` is NOT a user-facing error: treat it as "no pending approval" for that session, clear the flag, and continue silently (log at debug only).
- [x] E2 Sweep only plausible candidates: sessions in the gateway's active list (active + idle runtime) plus the currently open thread. Do not sweep the entire cached conversation history.
- [x] E3 Cap a sweep at 10 sessions per pass and skip ids already answered 4001 during this connection.
- [x] E4 Tests: 4001 produces no banner and no repeat call in the same connection; only active+selected sessions are swept; cap respected; genuine pending approvals still surface.

### E-note (confirmed after E shipped)

The banner is now rare from the sweep; the **remaining** one comes from another path, reproduced on a
brand-new phone-created chat:
- app: `ERROR — Not found on the dashboard (HTTP 404)` + `· Retry transcript` at the top of the thread,
- dashboard: session `20261129_134429_b48336 "Check card4.txt in mp containing hello"` — exists, source desktop,
- i.e. `session.create`'s returned `session_id` is not the id the transcript lives under.
So D is the real fix for new chats; E removed the ambient noise from old ones.
