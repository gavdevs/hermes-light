# A proven-never-started prompt row must be dismissible

## Why

A queued send that fails to start leaves a permanent failure group at the bottom of the thread:
the state line (`could not start — retry: <text>`, from `QueuedPromptDelivery.markFailed` /
`deliverDirect`'s rejection path), its error line and the Retry row. The `PendingPrompt` stays in
`Conversation.prompts`, `liveRows()` re-renders it on every open, and there is no action to remove
it — the owner must look at the dead row forever.

The row is honest in what it claims: `QUEUED_START_FAILURE` is only ever applied after the gateway
answered, and the answer proved the queued admission never started (cancelled receipt + one direct
resend that was refused) or was rejected outright. Unlike an unknown-outcome row, nothing is in
flight: no turn, no admission, no queued delivery watch (the `QueuedPromptDelivery` job has exited
once the row is terminal). Deleting it from the phone's chat view cannot hide real activity.

## What changes

- Long-pressing a failed prompt row (touch, `lightTapAndLongPress`) opens a small actions sheet in
  the existing sheet style: `Delete message` where the row is deletable, `Retry` where the row
  already offers it, `Cancel`.
- Wheel parity: with a deletable failed row focused, a wheel click opens the same sheet instead of
  doing nothing. The wheel's hold stays `WheelTalk` push-to-talk.
- `Delete message` removes the whole group (state line, error line, Retry row, attachment chips)
  by dropping the `PendingPrompt` from the conversation's in-memory state. Reopen, reconnect and
  foreground-return all render from that same state, so the row stays gone. The app never restores
  prompts from disk — the encrypted profile stores endpoint/auth/read positions/prefs only — so no
  new persisted surface is added and nothing is seeded at startup.
- The delete is gated: only a row whose status is `FAILED`, whose outcome is provably known
  (`!outcomeUnknown`), and that was not refused for another-window ownership (`4090`) may be
  deleted. Unknown-outcome rows keep their reconcile guidance, 4090 rows keep new-chat recovery,
  and every live row (queued, accepted, started, preparing, cancelling) keeps its existing
  behaviour — no delete is offered for any non-failed row.
- The sheet explains a withheld delete in one line and never claims anything about the server.

## Verification

Hermetic unit tests in `:tool` cover the gate (FAILED deletable, UNKNOWN/QUEUED/STARTED/4090 not),
removal of the group, independence of a second failed row, the reader's wheel-click path, and the
controller-level action. Gates: ktlintCheck, checkColorLiterals, scripts/check-square-corners.sh,
`:tool:testDebugUnitTest`, `:tool:assembleDebug`, `openspec validate --strict`.
