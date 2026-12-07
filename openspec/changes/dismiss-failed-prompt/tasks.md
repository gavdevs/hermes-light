# Tasks — dismiss-failed-prompt

## A. State gate

- [ ] A1.1 `PendingPrompt` exposes `dismissalWithheldReason()`/`deletable`: deletable exactly for `FAILED && !outcomeUnknown && rejectionCode != SESSION_CONFLICT_CODE`; every withheld case carries a one-line reason.
- [ ] A1.2 `Conversation.deleteFailedPrompt(id)` drops the row only when the gate allows, and clears the conversation error when it carried the row's message; otherwise the conversation is unchanged.

## B. Transcript rows

- [ ] B1.1 The failed row's state line carries a long-press marker; the error line, Retry row and attachment chips stay as they are and disappear together with the row.

## C. Reader and sheets

- [ ] C1.1 `ThreadReader.activate()` routes a focused long-press row to a prompt-actions action; touch long-press does the same via `lightTapAndLongPress`; `WheelTalk` hold wiring is untouched.
- [ ] C1.2 `PromptActionsSheet` offers `Delete message`, `Retry` (only where the row already offers Retry) and `Cancel`, with the withheld reason inline; square corners, SDK components, no emoji.
- [ ] C1.3 `MainActivity` mounts the sheet with the other overlays; the delete goes through `AppController.activate()`.

## D. Controller

- [ ] D1.1 `activate("dismissFailed:<id>")` re-validates the gate and drops the row from the conversation state; no edits to `bindAttachments`, `prepareAttachments` or `sessionRequest`.

## E. Verification

- [ ] E1.1 Unit tests: gate cases (FAILED deletable; UNKNOWN, QUEUED, STARTED, 4090 withheld with reasons), group removal incl. the stale conversation error, second failed row intact and retryable, reader wheel-click opens the sheet, controller action. Persistence is covered by the simulated-restart fixture: prompts are process-local (nothing restores them from disk), so the restored conversation starts without the deleted row.
- [ ] E1.2 Gates: `ktlintCheck checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:testDebugUnitTest`, `:tool:assembleDebug`, `openspec validate --strict`.
- [ ] E1.3 On-device long-press and wheel-click acceptance on the LP3 AVD (needs the owner; visual only, no behavior risk beyond the tested state machine).
