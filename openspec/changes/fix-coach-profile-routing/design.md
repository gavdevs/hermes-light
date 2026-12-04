## Context

`SessionRuntime` keeps stored-to-runtime aliases. The controller already binds stored sessions and descendants to their owner for transcript reads and resume. The dispatcher uses an explicit `profile` to choose the authority before validating canonical method parameters.

## Goals / Non-Goals

- Use the same owner for resolution, resume and canonical runtime commands while keeping default sends unchanged.
- Keep the existing transport-unknown, legacy 404 and submission ID semantics. Do not introduce a fallback that replays a possibly admitted send.
- Do not migrate attachment verbs or REST history and model-fence endpoints as part of this WebSocket fix.

## Decisions

- Apply routing at the controller's session RPC boundary, using stored identity rather than the visible bot. Capture the owner before retrying a 404 and send the resolved tip when resuming. This avoids adding profile state to `SessionRuntime` or the transport.
- Use the same profile envelope for canonical model mutation, stop, cancellation and decision replies. Clarification keeps its existing no-retry behavior. Legacy attachment binds keep their existing payloads and recovery.
- Handle exact approval snapshot absence in the sweep only. Do not broaden the submit retry predicate to canonical `not_found`.

## Risks / Trade-offs

- A session ID in another authority is not enough to route a request. The strict fake requires both an owner-scoped resume and the matching submit profile; it changes the tip on retry to verify both fields are retained correctly.
- The approval absence cache stays scoped to one connection and keyed by runtime ID; event revision checks still prevent an earlier snapshot from clearing a newer prompt.
