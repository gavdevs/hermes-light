## 1. The button

- [x] 1.1 `ui/common/DecisionButton.kt`: a full-width squared frame, 1 dp rule in the theme's content ink, ≥ 44 dp minimum height, `Role.Button` semantics, label at `Detail` with a single line and ellipsis.
- [x] 1.2 Idle frame is dropped while focused so the reader's doubled rule and wash are the only focus signal; an unoffered option draws dimmer and stays inert.
- [x] 1.3 `ThreadReader` renders a `decisionOption` row through the button and keeps every non-decision `System` row as the `·` transcript line; an approval's request renders in the same squared frame as a clarify question.

## 2. One control for every question

- [x] 2.1 Confirm the shared expansion (`readerRows()`) puts approval choices, clarify options and tool-question options through the same row, with no per-kind override left in the UI.
- [x] 2.2 Recover the legacy `pending_approval` resume alias next to `prompts` and `open_requests`, only when it carries both answer fences.
- [x] 2.3 Confirm a fence-less tool-question card still refuses the press and says `answer on desktop` (existing gate, unchanged).

## 3. Regression tests

- [x] 3.1 A `pending_approval` alias with both fences recovers into an answerable decision; the legacy fence-less alias recovers nothing.
- [x] 3.2 Existing row tests still see one `Yes` / `No` row per choice with its action intact, and a choice the payload did not offer keeps a null action.

## 4. Candidate checks

- [x] 4.1 `:tool:testDebugUnitTest`, `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `openspec validate add-decision-buttons --strict`.
- [ ] 4.2 Emulator pass with a waiting approval on screen: screenshot plus `uiautomator dump` bounds for the two buttons (≥ 44 dp) and the focused state.
