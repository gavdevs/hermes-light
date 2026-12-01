## 2026-11-30 — queued-prompt resend silently dropped attachments

Local lane; package `dev.loosewire.hermeslight`, version **0.6.1 / code 124** unchanged. No release
built, signed or published; the owner publishes after review.

### Production symptom

Seven phone photo sends (17:56–19:07) uploaded the file into the dashboard's profile images
directory but stored text-only rows, and the turns ran without vision. A web-UI send at 19:12 stored
the image inline and ran vision.

### Exact path that dropped it

`QueuedPromptDelivery.monitorQueued` promoted an idle queue in place and called
`deliverDirect(id, text)`; `AppController.startQueuedCheck` supplied

```kotlin
submit = { text ->
    val attachments = …prompts.firstOrNull { it.id == id }?.attachments.orEmpty()
    submitAttached(runtime, session, text, queued = false, attachments = attachments, promptId = id)
}
```

`submitAttached` only ran `prepareAttachments` (the `image.attach` / `file.attach` step) inside the
live `submitPrompt` closure's `prepare`; on this path `prepare` was `null`, so the row's attachments
were passed in and never bound. `prompt.submit` then carried the bare `text`: the upload had already
stored the file, so nothing failed visibly, and the row reconciled against the text-only transcript.

### Fix

- `AttachmentSubmission.prepareAttachments` now accepts `upload` + `onPath` and raises
  `AttachmentBindException` for every unbound item instead of skipping it; a missing path is uploaded
  again from the row's source.
- `QueuedPromptDelivery` takes `prepare(row)` and `submit(row)`, binds before submitting, and marks
  `attachment not sent: <item>: <reason>` with the normal Retry action when binding fails. Binding
  happens before `prompt.submit`, so a failure is provably "nothing submitted" and is never labelled
  an unknown outcome.
- `AppController.bindAttachments` binds through one runtime target, records `wireText`, keeps a
  newly uploaded path on the row, shows `uploading` on the item, and hands the exact binding to the
  submit, so a runtime-id refresh re-binds instead of re-attaching twice (`AttachmentBinding`).
- Retry of a failed row and create-and-resubmit recovery pass `rebind = true`, so an owned item that
  is no longer `ready` is uploaded and bound rather than refused.
- `ConversationRows.promptRow` keeps the attachment chip on queued/failed rows and appends
  `uploading`; the failure state renders `attachment not sent`.

No dedupe against the transcript was added.

### Tests (`:tool:testDebugUnitTest`)

`QueuedPromptDeliveryTest`: rebind-before-submit with the prepared text, the real `image.attach` then
`prompt.submit` sequence against `SessionRuntime`, missing-path upload retry and path retention,
attach rejection stopping the send with the row error and no submit, no unknown outcome on a bind
failure, a restored row rebinding after promotion, a promoted row not resending on resume, and an
attachment-free row still binding once.

`ComposerAttachmentTest`: upload retry reports the new path, upload failure and a pathless item with
no source both raise `AttachmentBindException`, and a live send never uploads.

`ConversationRowsTest`: the chip shows `queued`/`uploading`/delivered and the bind failure names the
item with a Retry action and no delivered user row.

### Result

`scripts/check-square-corners.sh` ok; `ktlintCheck`, `checkColorLiterals`, `:tool:testDebugUnitTest`
(**675 tests, 0 failures/errors/skips**) and `:tool:assembleDebug` green in one run after the last
edit. APK installed on `emulator-5554` (`Tern_LP3_API34`, 1080×1240 @ 480 dpi): app connects and the
Attach sheet renders square and wheel-first. Screenshots in `hermes-light-audit/` (private).

Not verified: a live-gateway queued photo send, which would write a real turn to the owner's
profile. The seven production sends cannot be replayed against the dashboard from here, so the
claim is limited to the code path: the promoted resend was the only submit that passed attachments
to a `prepare`-less `runtime.submit`, and it no longer can.
