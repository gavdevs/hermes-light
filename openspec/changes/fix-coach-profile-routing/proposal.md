## Why

On Hermes Light 0.6.7 (130), the default profile could send, but both new and existing Coach sessions got `prompt.submit` `4001 permission_denied` after a successful resume. Resume included the session owner; submit omitted it and went to the connection's default authority, which did not own the subscription.

## What Changes

- Route canonical session commands to the non-default profile that owns the session, including after a session ID is re-resolved or another bot is opened. Keep the default send wire format and the existing retry and admission ID rules.
- Treat exact `approval.pending` `4001 not_found` as a quiet unavailable snapshot, without hiding authorization or other failures.

## Capabilities

### New Capabilities

- `session-authority-routing`: Route live session commands and read pending approvals against the session's authority.

### Modified Capabilities

None.

## Impact

Hermes Light's WebSocket session routing and approval polling. No gateway, UI, legacy attachment payload, signing, or release changes.
