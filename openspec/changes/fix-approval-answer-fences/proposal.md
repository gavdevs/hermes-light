# An approval restored by a reconnect must be answerable

## Why

Owner report from the phone: an approval card is showing, `Yes` and `No` are pressed, and nothing
happens — the turn stays parked. Reproduced against the live gateway: the press does send, and the
authority refuses it with `4001 invalid_params`, because the frame carried only
`{session_id, choice}`.

The canonical `approval.respond` contract requires exactly `session_id`, `execution_generation`,
`prompt_id` and `choice`. The app builds that frame from the request it holds — and an approval it
learned from the `approval.pending` snapshot cannot hold those fences: that projection returns
`{request_id, command, description, choices, allow_permanent}` and nothing else. The fences exist
one call away in the same session: `session.resume` returns a `prompts` array whose approval entries
carry `prompt_id` and `execution_generation`, which is where the app already recovers a waiting
clarify from.

So the phone can only answer an approval whose live `approval.request` event it saw. Close the app,
come back, and the card is permanently inert: every press is refused, `addApproval` has replaced the
fenced request with the sparse replay, and `respondParams` keeps building a frame the dispatcher
rejects. The old rows are not a safety gap — the answer never reaches the gate at all.

## What Changes

- Recover approvals from the `session.resume` snapshot, next to the existing clarify recovery: the
  `prompts` entries of kind `approval` and an `open_requests` entry of method `approval`, kept only
  when the payload carries both `prompt_id` and an `execution_generation`. That is the same source
  and the same rule the clarify recovery uses.
- A replay that omits the fences no longer erases them: `addApproval` keeps the `prompt_id`,
  `execution_generation` and `request_id` an earlier event supplied, and a lower generation never
  rolls a newer prompt back. This is the merge `addClarify` already does.
- `respondParams` no longer builds a fence-less frame. Without both fences it returns null, and the
  press reports one honest line (`Answer unavailable — reopen this chat to reload the approval`)
  instead of an inert no-op; reopening the chat is what resumes the session and recovers the fences.
- The wire stays exactly `session_id`, `execution_generation`, `prompt_id`, `choice` — no
  `request_id`, no `all`, no new verb. Nothing is answered automatically, and a settled or expired
  decision still refuses input.
- No gateway change is assumed: the app reads what `session.resume` already returns today.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `approvals`: the answer frame is the canonical four-key frame, a restored approval is answerable,
  and a press that cannot be answered says so.

## Impact

`net/GatewayEvents.kt` (`recoveredApprovals`), `net/Gateway.kt` (`resumeSession` recovery dispatch),
`Conversation.kt` (`addApproval` merge, `respondParams` fence rule), `AppController.kt`
(`respondApproval`'s honest refusal) plus unit tests and this OpenSpec change. No layout, capture,
voice or release-mechanism change.
