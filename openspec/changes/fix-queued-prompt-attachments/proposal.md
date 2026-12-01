# Queued resend must re-bind its attachments

## Why

Seven photo sends from the phone (2026-11-30, 17:56–19:07) uploaded successfully — the files are in
the dashboard's profile images directory — yet every stored row was text-only and no turn received
an image. A web-UI send at 19:12 stored the image inline and ran vision, so the upload path is fine.
The image was lost between attach and submit on the queued-promotion path.

## Root cause

`PendingPrompt` carried `attachments`, but `QueuedPromptDelivery`'s promoted direct send called its
`submit` callback with the row's `text` only:

```kotlin
submit = { text -> … runtime.submit(session, text, queued = false) … }
```

`prepareAttachments` (the `image.attach` / `file.attach` step) was only wired into the live
`AppController.submitAttached` closure, which the resend never re-entered. A queued send that was
cancelled and promoted therefore submitted bare text, silently.

## What changes

- `prepareAttachments` now uploads a missing path through an injected `upload` and reports the new
  path back; any item it cannot bind raises `AttachmentBindException`. Nothing is skipped.
- `QueuedPromptDelivery` takes `prepare` + `submit(row)` and always binds before submitting. A bind
  failure marks the row `attachment not sent: <item>: <reason>` with the ordinary Retry action — the
  text and attachments stay on the row and no text-only prompt is sent.
- `AppController` uploads a missing path from the still-open picker source on resend/retry, keeps the
  path on the row, and re-binds (never re-uploads) when the runtime id changed under it.
- Retry of a failed row and create-and-resubmit recovery bind attachments too, instead of refusing a
  row whose item is no longer `ready`.
- The queued row's attachment chip shows `uploading` while a rebind runs and clears only when the
  resend completes.

No dedupe against the transcript is added: resending identical text on purpose stays supported.

## Verification

Unit tests in `:tool` cover rebind-before-submit, upload retry for a missing path, attach rejection
stopping the send, the unchanged direct send, and a row surviving a simulated restart.
