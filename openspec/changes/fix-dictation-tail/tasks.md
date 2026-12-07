## 1. Final-window reconciliation

- [ ] 1.1 Make a `final` window's text unconditional in the dashboard/text path: exact anchor, else the longest consistent suffix/prefix run, else the whole tail with an immediately repeated run collapsed. Never throw for a final window.
- [ ] 1.2 Make the timestamped path's final window fall back to the words at or after its ownership boundary when the anchor is missing or ambiguous, instead of aborting.
- [ ] 1.3 Keep required mid-take windows strict: a missing or ambiguous anchor still aborts the take with the prefix kept (existing behaviour and tests unchanged).

## 2. Regression tests

- [ ] 2.1 Red test first: an unreconcilable final tail on a 28 s+ take sends the committed prefix plus the tail words (`State.TextKept` is no longer the outcome when the tail decodes).
- [ ] 2.2 A final seam that matches twice takes the longest match and appends the rest; a final window with no overlap at all appends its whole text without duplicating the repeated run.
- [ ] 2.3 A take whose final window genuinely fails to decode (exception/timeout) still commits the prefix only — leniency must not invent text.
- [ ] 2.4 Keep the existing 3-minute and 10-minute take tests green; they must still commit exactly once.

## 3. Candidate checks

- [ ] 3.1 Pass ktlint, colour and square-corner guards, `:tool:testDebugUnitTest`, and strict validation of this OpenSpec change.
