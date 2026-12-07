# Sending Spec Delta — session-authority-routing

## ADDED Requirements

### Requirement: Attachment binds follow the owning profile

Attachment binds (`image.attach` / `file.attach`) SHALL be routed to the authority that owns the
session, exactly like submit, resume and model commands. Bind payloads SHALL keep their existing
fields and SHALL carry the owner only as the routing envelope; a default-profile session's bind
SHALL carry no `profile` key.

#### Scenario: Photo bind on a coach-owned session
- **WHEN** the client binds an uploaded photo to a runtime that lives on the `coach` authority
- **THEN** `image.attach` is sent with `profile=coach` and the existing payload fields
- **AND** the bind succeeds instead of being refused by the launch authority

#### Scenario: Default-profile attachment keeps its wire
- **WHEN** the client binds an attachment to a session owned by the default profile
- **THEN** the attach call carries no `profile` key

#### Scenario: File bind follows the same rule
- **WHEN** the client binds an uploaded file to a coach-owned runtime
- **THEN** `file.attach` is routed exactly like `image.attach`

### Requirement: Reaped runtime recovery on the bind path

An attachment bind refused with the canonical missing-session rejection (`4001 session not
found`) SHALL be recovered once: the client SHALL invalidate the cached runtime, resume the
stored session under its owner, and retry the bind against the fresh runtime id. A second
refusal SHALL stop the send with `AttachmentBindException` naming the item, and no prompt SHALL
be submitted.

#### Scenario: A reaped runtime is recovered once on the bind path
- **WHEN** the first `image.attach` is refused with `4001 session not found`
- **THEN** the client resumes the stored session on its owner and retries the bind with the fresh runtime id
- **AND** the prompt is submitted with the attachment bound

#### Scenario: Two missing-session refusals stop the send
- **WHEN** the bind is refused with `4001 session not found` again after the one recovery
- **THEN** the send stops with `attachment not sent` naming the item, no `prompt.submit` is sent
- **AND** the row keeps its text, its attachment chip and a readable failure
