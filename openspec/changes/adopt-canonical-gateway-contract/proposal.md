# Proposal: Hermes Light speaks the canonical gateway contract

## Problem

Hermes 1.0.0 closed the wire: `tui_gateway/contracts/*.py` declares every method, server→client
request and event, validates each call before its handler runs, and renders that catalog to OpenRPC
(`apps/shared/src/gateway-contract.openrpc.json`: 268 methods, 951 schemas). The Ink TUI, the Electron
desktop and the dashboard PTY bridge all speak it over one transport: `/api/ws`, protocol
`hermes-gateway-v1`, a single-use ticket in the subprotocol.

Hermes Light is still a client of the *legacy* wire. It dials with no subprotocol, sends
`client.capabilities` with `server_requests: false`, never calls `runtime.describe`, and splits the
data plane between REST (`Api.kt`) and hand-parsed frames (`GatewayEvents.kt`), with
`SessionResolver` reconciling the two. Every protocol bug this project has shipped — `session.create`
with `source:"desktop"`, `prompt.submit` without `submission_id`, approvals learned from
`approval.pending` without their fences — was a hand-built guess about a contract that exists in
machine form.

## Change

- **One transport.** `/api/ws` with the `hermes-gateway-v1` subprotocol and the ticket subprotocol;
  no legacy frames. `docs/research/02-unified-gateway.md` is the map.
- **Negotiate first.** `runtime.describe` after `gateway.ready`, then `client.capabilities` with
  `server_requests: true`. Sources, parameters and capabilities come from the owner, not from a
  constant in the app.
- **Answer the agent's questions.** `approval`, `clarify`, `secret`, `vault.code`, `vault.unlock_prompt`,
  `sudo` are JSON-RPC **requests** answered with the frame's id; `request.cancel` clears the matching
  prompt; `-32601` for anything the host does not implement.
- **Reconnect is defined.** `session.resume` supplies `inflight` (the live turn, including
  `display_kind`) and `open_requests`; `session.events.since` replays the gap.
- **A pinned, generated contract.** The owner's OpenRPC file is copied into the repo at a versioned
  path and a small generator emits kotlinx.serialization models for the methods the app uses. No
  parameter name is typed by hand against the wire; regeneration is a build task tied to a Hermes
  version.
- **Capability-gated features.** A gated verb is called only when `runtime.describe` advertises it;
  otherwise the app states what is unavailable in one line instead of failing mid-turn.
- **What stays REST:** auth and the ticket mint, `api/audio/transcribe` and `api/audio/speak` (no
  catalog verbs), the quota document, and the **cross-profile session aggregate**
  (`api/profiles/sessions`) — the catalog's `session.list` is per profile and has no offset, so the
  merged, paged list the UI needs stays a REST read, and this proposal records that split rather
  than pretending the catalog covers it.

## Non-goals

- No change to the Light SDK UI, wheel model, wheel-talk/dictation, setup flow, prefs or screen
  count.
- No new Hermes-side feature, no patch to the installed Hermes tree; the app adapts to the owner.
- No drop of existing behaviour: a thread that opens, sends, streams, stops and answers approvals
  today must do all of it after the change.

## Impact

- `net/Gateway.kt`, `net/GatewayEvents.kt`, `net/Api.kt`, `net/SessionResolver.kt`,
  `net/SessionRuntime.kt`, `AppController.kt` call sites.
- New: a pinned contract file plus its generator and generated models (build-time only).
- `openspec/specs/gateway-transport/spec.md` becomes the transport record of truth.

## Acceptance example

On the installed 1.0.0 dashboard the app connects with `hermes-gateway-v1`, reads
`runtime.describe`, creates a session using a source the owner lists, streams a turn, answers a real
approval as a request/response pair, is killed mid-turn, reconnects, rebuilds the same turn from
`inflight`, and answers a clarify that was open across the reconnect. No REST transcript bootstrap is
involved, and no frame is refused with `4001`.
