## Why

Owner report from the phone: dictating a message longer than one chunk loses the last piece — speech that passes the chunk boundary but is too short to fill a chunk never makes it into the transcript. The audio is captured; the text is dropped.

`DictationTake` already drains the tail: after `endCapture()` the remaining audio is emitted as one `final` window. The loss happens one step later. `settle()`/`Stitcher.text()`/`TextStitcher.text()` reconcile every required window against the previous window's last words, and a missing, changed or ambiguous anchor throws. `Listener.drain()` catches that exception in `keepWindowText()` and commits the stitched prefix instead (`State.TextKept`), so the tail is discarded silently. A tail window is 1-6 s long and starts mid-sentence, exactly the input where ASR does not reproduce the previous window's closing words verbatim, so the strict rule fires on the one window that has no following window to protect.

## What Changes

- A `final` window always contributes its text. Strict reconciliation stays for required mid-take windows, where a wrong seam corrupts every later window; the final window has no later window, so a lenient join is safe and a discarded tail is not.
- Final-window reconciliation order: exact anchor as today; otherwise the longest consistent suffix/prefix match; otherwise the whole tail transcript with only an immediately repeated word run collapsed. Ambiguity no longer aborts.
- The timestamped path (`Stitcher`) gets the same final-window fallback: when the anchor cannot be found or is ambiguous, include every word at or after the window's ownership boundary instead of throwing.
- Mid-take behaviour, the strict-abort tests, the buffer ceiling, cancel semantics and the wire format are unchanged.

## Capabilities

### New Capabilities

- `dictation-tail-retention`: A take's final short window contributes its transcript instead of being dropped when its ASR text cannot be reconciled word-for-word with the previous window.

### Modified Capabilities

None.

## Impact

`voice/DictationTake.kt` (`Stitcher`, `TextStitcher`, final-window call sites) plus tests. No capture, buffer, decoder, UI, gateway or release changes.
