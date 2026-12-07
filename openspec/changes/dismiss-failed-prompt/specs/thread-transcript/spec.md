# Thread Transcript Spec Delta

## ADDED Requirements

### Requirement: Dismissable failed prompt rows

A failed local prompt row whose outcome is provably known SHALL offer a delete action. The action
SHALL be reachable by long-pressing the row on the touch surface and by a wheel click while the row
is focused. The actions sheet SHALL offer `Delete message`, the row's existing `Retry` action where
the row already offers it, and `Cancel`; it SHALL NOT claim any server-side effect.

#### Scenario: A proven-never-started row is deleted

- **WHEN** a queued send failed to start (`could not start — retry`) and the owner long-presses the row
- **THEN** the sheet offers `Delete message` and `Retry`
- **AND** confirming the delete removes the state line, the error line and the Retry row

#### Scenario: The deletion survives reopen and reconnect

- **WHEN** a deleted failed row's thread is reopened, reconnected, or returned to from another screen
- **THEN** the row, its error line and its Retry row stay gone
- **AND** the encrypted profile stores no prompt rows and startup seeds none

#### Scenario: Wheel parity

- **WHEN** a deletable failed row has wheel focus and the wheel is clicked
- **THEN** the same actions sheet opens instead of the click doing nothing
- **AND** the wheel's hold gesture remains voice push-to-talk

### Requirement: Failed prompt delete gate

A row SHALL NOT be deletable when its outcome is unknown (`outcome unknown — reconcile before
resending`), when it was rejected because the session is open in another window (`4090`), or while
its delivery is still live (queued, accepted, started, preparing, cancelling). When delete is
withheld the sheet SHALL say why in one short line and keep the row's existing actions. The gate
SHALL be enforced in conversation state, so a delete confirmed through any surface cannot remove a
withheld row.

#### Scenario: Unknown outcome is not deletable

- **WHEN** the row's submit outcome is unknown (`outcome unknown — reconcile before resending`)
- **THEN** the sheet offers no `Delete message` and explains that the outcome must be reconciled first

#### Scenario: Live and conflict rows are not deletable

- **WHEN** the row is queued, started, cancelling, or a 4090 another-window rejection
- **THEN** the sheet offers no `Delete message` and names the reason in one line

#### Scenario: Second failed row survives

- **WHEN** two failed rows exist and the owner deletes one
- **THEN** the other row, its Retry action and its error line remain intact and retryable
