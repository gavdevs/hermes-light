# Proposal — attachment binds route to the session owner

## Why

On 2026-12-06 (Hermes Light 0.6.8, rid `hl-130`) a Coach photo send uploaded the image, then bound
it twice against the launch authority and never sent a prompt: the ws ticket is scoped to the
default profile, but `image.attach` / `file.attach` were the only session-scoped commands left
unrouted by `fix-coach-profile-routing`, so the bind reached the wrong authority for a coach-owned
runtime id and answered `4001 session not found`.

## What Changes

- Route legacy attachment binds (`image.attach`, `file.attach`) through the same owner-profile
  envelope as submit/resume/model/clarify, so they reach the authority that owns the session.
  Payloads keep their existing fields; a default-profile session keeps a wire with no `profile`
  key.
- Recover a reaped/detached runtime on the bind path: an explicit `4001 session not found` answer
  to an attach re-resolves and resumes the stored session on the owner authority once and retries
  the bind with the fresh runtime id. A second refusal still raises `AttachmentBindException`
  naming the item, and no prompt is submitted (the existing "no silent text-only send" rule).
- Keep every guarantee from `fix-queued-prompt-attachments` (queued resend rebinds, missing-path
  re-upload, retry path, chip lifecycle) and `fix-coach-profile-routing` (default wire format
  unchanged, submission_id preserved).

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `session-authority-routing` (new capability, seeded by `fix-coach-profile-routing`): Attachment
  binds follow the session owner and recover one reaped-runtime refusal.

## Impact

`AppController`'s attachment bind path only. No gateway, UI, upload, signing, or release changes.
