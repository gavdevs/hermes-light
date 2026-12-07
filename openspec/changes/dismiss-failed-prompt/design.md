# Design — dismiss a failed prompt row

## Where the row lives

`PendingPrompt` rows live in `AppState.conversations[session].prompts` only. The persisted
`Profile` (endpoint, credentials, read positions, prefs, menu counts) has no conversation or prompt
field, and nothing in `AppController.resume()`/`connectProfile()` seeds conversations from disk.
Consequently:

- Every reopen, reconnect, and foreground-return reads the same in-memory state.
- A dismissal applied through `updateConversation` is therefore durable for the app's lifetime in
  every path the owner reported, without new persistence.
- Startup is a fresh process: the failure row never existed on disk to begin with.

This matches the card's constraint (`UI/state fix only`): no new durable surface, no schema change.

## Gate: what may be deleted

`PendingPrompt.dismissal()` returns a marker when deletable, or `null` with a one-line reason.

Deletable exactly when `status == FAILED && !outcomeUnknown && rejectionCode != SESSION_CONFLICT_CODE`.
This covers the reported rows — `QUEUED_START_FAILURE` failures, rejected submits and attachment
bind failures — all of which were refused before the gateway ever started a turn. A row that was
once admitted and later received a rejected receipt is also `FAILED` with a known outcome, so it is
deletable too: the rejected receipt is proof the gateway refused it.

Withheld, with reason:
- `outcomeUnknown` (`UNKNOWN`) → "outcome unknown — reconcile before deleting".
- `rejectionCode == SESSION_CONFLICT_CODE` (4090) → "this send was refused because the chat is
  open in another window — start a new chat to resend".
- every other status (queued, accepted, started, preparing, cancelling) → "this message may still
  reach the chat".

`Conversation.deleteFailedPrompt(id)` removes the row only when `dismissal() != null`, so the gate
is enforced in state, not only in UI. `reconcile()` is untouched: deleted rows cannot match user
transcript rows, and a live row still proving its delivery prunes normally.

## UI surface

- `ThreadMessageUi.promptLongPress: Boolean` — set on the failed row's state line only. The reader
  maps it to a synthetic `"actions:prompt:<id>"` activation so the existing wheel click path opens
  the sheet (`activate()` already routes through `message.action`).
- Touch long-press: `ThreadMessageRow` uses `lightTapAndLongPress` for rows with `promptLongPress`
  (the `SessionsScreen` pattern); every other row keeps `FocusRow`'s `lightClickable` unchanged.
- `PromptActionsSheet` (new, `ui/PromptActionsSheet.kt`) copies the `AttachmentSheet` skeleton:
  `WheelScroll` + `LightTopBar` + `FocusRow` entries, square corners, no emoji, no new frame
  constants. Entries: `Delete message` (when deletable), `Retry` (only when the row already shows
  Retry, never for 4090), `Cancel`. A withheld delete shows the one-line reason instead of the
  entry, mirroring `SessionActionsSheet`'s copy-first pattern.
- Mounting: `MainActivity` holds the selected prompt id in the same overlay block as
  `attaching`/`choosingModel`; the sheet actions call `controller.activate(session, action)`, so
  all behavior stays behind the app layer. `ThreadScreen`/`HomeScreen` get `onLongPress(message)`
  plumbing; hold-wheel (`onHoldStart`/`onHoldEnd`) wiring is untouched.
- `ThreadReader` gains a long-press callback; the touch long-press focuses the row first, matching
  tap behaviour, so the sheet's identity is always the focused row's.

## Controller action

One new branch inside `AppController.activate()` — `"dismissFailed:<id>"` — validates the gate
against the current conversation, drops the row, and records nothing else. No edits to
`bindAttachments`, `prepareAttachments`, or `sessionRequest` (the parallel card owns those).

## Risk

The synthetic action string flows through `blockingDecisionFocusId()` (only approval/clarify
prefixes count) and `loadFailureRows` (distinct prefix) — no interference. A sheet open while the
row's status changes (e.g. a late reconciliation) is closed by the gate: `activate` re-validates
and silently drops the action if the row is no longer deletable.
