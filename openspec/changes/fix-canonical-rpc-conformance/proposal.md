# Fix the app's RPC wire against the canonical authority backend

## Problem

Hermes Light talks to a Hermes build whose WebSocket requests are served by the gateway's
**session-authority dispatcher**, which validates every call against the canonical wire contracts
(`tui_gateway/contracts/canonical*.py`) and refuses anything outside them with JSON-RPC `4001`.
Four of the app's calls were written against the older dashboard sidecar and the dispatcher now
refuses them, so the phone could list sessions but not start or continue one:

| Call | What the app sent | What the backend refused | Effect on the phone |
| --- | --- | --- | --- |
| `session.create` | `source: "desktop"` | `4001 invalid_params` `fields:["source"]` (the closed set is `cli, tui, gui, acp, tool, oneshot`) | every new chat failed |
| `prompt.submit` | `{session_id, text[, queued]}` | `4001 invalid_params` (`submission()` requires a `submission_id`) | every send in any thread failed |
| `approval.respond` | also `request_id`, `all` | `4001 invalid_params` (unknown keys) | approving a tool card failed |
| `session.title` / `session.set_hidden` | legacy verbs | `-32601 unknown method` | creating a bot chat failed after the session already existed |

Reproduced against the live gateway over `/api/ws` with a gateway ticket:
`session.create{source:"desktop"}` → `4001 fields:["source"]`; the same call with `source:"gui"`
succeeded; `prompt.submit{session_id,text}` → `4001`; the same call plus `submission_id`
returned a queued admission.

## Change

- `session.create` (and the resume marker) declare `source: "gui"` — the contract's own literal for
  a graphical client, so a phone session is accepted and labelled honestly.
- `prompt.submit` always carries `submission_id`: a per-send id, reused unchanged by the existing
  one-shot 4001 re-resolve, so a retried admission stays the same admission.
- `approval.respond` sends exactly `session_id`, `execution_generation`, `prompt_id`, `choice`.
- A bot chat's `session.title`/`session.set_hidden` follow-up is best-effort: the create already
  carries the title, so an unsupported verb can never turn a usable chat into an error.

## Out of scope

- No server change: the canonical contracts are the backend's declared wire, and `hermes update`
  owns that tree.
- No migration of title/visibility to `session.mutate` (revision-fenced); the bot chat keeps its
  create-time title and is visible in the session list.
- Resend-after-unknown still mints a new submission id, as it already created a new prompt row.
