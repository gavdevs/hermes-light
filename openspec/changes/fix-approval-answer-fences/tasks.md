## 1. Recover the fences the snapshot omits

- [x] 1.1 `GatewayEventParser.recoveredApprovals(result, sessionId)`: read an `open_requests` entry of method `approval`/`approval.request` and the `prompts` entries of kind `approval`, keeping only payloads that carry both `prompt_id` and `execution_generation`.
- [x] 1.2 Dispatch both recovered approvals and recovered clarifies from `Gateway.resumeSession`, so a cold open lands them in the same conversation state as a live event.
- [x] 1.3 `Conversation.addApproval` merges instead of replacing: a sparse replay keeps the held `prompt_id`, `execution_generation` and `request_id`, and a lower generation never replaces a newer prompt.

## 2. Never build a frame the authority refuses

- [x] 2.1 `respondParams` returns null unless both fences are present, and still refuses terminal/sending decisions and choices the payload does not offer.
- [x] 2.2 `respondApproval` reports one honest line (`Answer unavailable — reopen this chat to reload the approval`) when a pending decision cannot be built, instead of returning silently.

## 3. Regression tests

- [x] 3.1 Resume-snapshot recovery: `prompts` approval (and an `open_requests` approval) yields a request carrying both fences, renders `Yes`/`No`, and survives a second identical reduce without duplicating the row.
- [x] 3.2 Answer after recovery: the recovered decision's `respondParams` is exactly `session_id`, `execution_generation`, `prompt_id`, `choice`.
- [x] 3.3 Sparse replay merge: a fenced request followed by a fence-less replay of the same id keeps the fences; a newer generation is not rolled back by an older one.
- [x] 3.4 Fence-less decision: `respondParams` is null, and the controller records the reopen line instead of sending.

## 4. Candidate checks

- [x] 4.1 `:tool:testDebugUnitTest`, `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`, `openspec validate fix-approval-answer-fences --strict`.
