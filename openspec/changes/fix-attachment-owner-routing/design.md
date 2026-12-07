## Context

`bindAttachments` sends `image.attach` / `file.attach` through `sessionRequest(..., routeProfile =
false)`, so a runtime id that lives on a non-default authority is attached against the launch
authority the ws ticket is scoped to. `fix-coach-profile-routing` deliberately left these legacy
verbs unrouted; the dispatcher does accept an extra `profile` param on any verb
(`_explicit_profile_request` runs before per-method validation, per-verb handlers ignore it).

The attach path's only session recovery today is `retrySession404` (HTTP-style 404). A gateway
that reaped the runtime answers `4001 session not found` (`SessionRuntime.submit` already
treats exactly that as recoverable for submits via `GatewayRpcException.isSessionNotFound()`).

## Goals / Non-Goals

- Attachment binds land on the owning authority with the same envelope as submit/resume.
- One bounded recovery for a stale runtime id on the bind path; never a silent text-only send.
- Keep default-profile wire format byte-identical (no `profile` key), keep submission_id, keep the
  queued resend / missing-path / chip contracts.

Non-goals: routing REST history or uploads (already owner-scoped elsewhere), broadening the
submit retry predicate, any UI change.

## Decisions

- Route binds at the same controller boundary: pass `routeProfile = true` (the default) for the
  attachment verbs so `withAuthorityProfile(owner)` applies, exactly as for canonical commands.
  `sessionRequest`'s existing per-call 404 recovery and runtime-id substitution keep working
  unchanged for them.
- Recover the attach-path 4001 in `bindAttachments`: wrap the `prepareAttachments` call so that
  `GatewayRpcException.isSessionNotFound()` invalidates the cached runtime, resumes the stored
  session on the owner authority once, and re-runs the bind against the fresh runtime id. The
  item names and paths already reported through `onPath` stay on the row; a second refusal
  propagates as `AttachmentBindException` via the existing `attachmentsUploadFailure` handling.
- `SessionRuntime` gains no knowledge of attachment verbs: `resume(storedId)` and the existing
  alias tables are the recovery primitives; `forgetRuntime` clears the stale id before resuming.

## Risks / Trade-offs

- A gateway that rejects every attach with 4001 would now cost one extra resolve+resume before the
  final `AttachmentBindException`; bounded at one retry, same as the submit path.
- Routing a legacy verb adds a `profile` field to the wire for non-default sessions only; the
  strict fake asserts the default wire stays key-exact.
