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

- [ ] B1.1 Render every question in `responses[]` in order, each labelled by its `qid`, with `choices_offered` as rows (verbatim labels, `(Recommended)` kept as shown), honouring `multi_select` (toggles + `done`).
- [ ] B1.2 A question with no choices opens the SDK editor for a typed answer; the answer is submitted as that question's `answer`.
- [ ] B1.3 `status: answered` renders the chosen labels, no rows; `outcome` undelivered/expired disables the card with `expired — answer on desktop`.
- [ ] B1.4 Tests: multi-question, multi-select, free-text, answered/expired states.

## C. Secure entry

- [ ] C1.1 A credential request renders a masked card: `password`/`token` question text, one `enter` action opening the SDK editor with masked display, `cancel` beside it.
- [ ] C1.2 The value is submitted via `clarify.respond` and never rendered, logged, or included in Diagnostics; the transcript shows `•••• sent`.
- [ ] C1.3 Tests: masking, no-leak assertion over the diagnostics buffer, submit payload, cancel discards.
