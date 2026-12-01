# Tasks — fix-queued-prompt-attachments

## A. Persist and re-bind

- [x] A1.1 `PendingPrompt` already owns `attachments`; keep every item's id, name, MIME type, photo flag, upload state and path on the row through queue, promotion, restart and recovery.
- [x] A1.2 `prepareAttachments` takes an injected `upload` so a missing path is uploaded again, reports the new path through `onPath`, and raises `AttachmentBindException` for anything it cannot bind (never skips).
- [x] A1.3 `QueuedPromptDelivery` takes `prepare(row)` + `submit(row)` and binds before every promoted submit; the submit never falls back to bare text.

## B. Never send text-only

- [x] B1.1 A bind failure stops the resend with `attachment not sent: <item>: <reason>` on the row, the ordinary Retry action, and no `prompt.submit` call.
- [x] B1.2 A bind failure is not an unknown outcome: the row keeps `outcomeUnknown = false` and no admission id.
- [x] B1.3 No transcript dedupe is added; identical text remains resendable.
- [x] B1.4 Retry and create-and-resubmit recovery bind their attachments instead of refusing a row whose item is no longer `ready`.

## C. UI

- [x] C1.1 The queued/failed row shows its attachment chip, with `uploading` while a rebind runs; the chip clears only when the resend takes the row.

## D. Verification

- [x] D1.1 `./gradlew ktlintCheck checkColorLiterals`, `scripts/check-square-corners.sh`, `:tool:testDebugUnitTest`, `:tool:assembleDebug`.
- [x] D1.2 Tests: rebind-before-submit, missing-path upload retry, attach rejection, unchanged direct send, restart survival, chip lifecycle.
- [ ] D1.3 Live-gateway queued photo send against the owner's dashboard (needs the owner; a real turn would be written to their profile).
