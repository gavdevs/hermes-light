# Design: adopt the canonical gateway contract

## Why this is the right foundation

The owner validates every frame against `tui_gateway/contracts/*.py` **before** the handler runs. A
client built from the same catalog cannot send an unknown parameter, and a client that reads
`runtime.describe` cannot assume a source or a capability the owner does not offer. Both classes of
failure that cost this project days (`source:"desktop"`, missing `submission_id`, approval fences
discovered from a sparse `approval.pending`) become impossible by construction.

## Shape

```
Auth (unchanged)            api/auth/ws-ticket | loopback token
        │
        ▼
GwTransport  ── ws /api/ws, subprotocols ["hermes-gateway-v1", "hermes-gateway-ticket.<t>"]
        │        one reader coroutine, id→CompletableDeferred map, notifications → event bus
        ├── negotiate(): runtime.describe → RuntimeInfo(capabilities, session_create{sources,parameters})
        ├── client.capabilities {server_requests:true}
        ├── server requests: approval | clarify | secret | vault.* | sudo | connection → respond(id, result)
        └── resume(): session.resume → {inflight, open_requests}  |  session.events.since(watermarks)
        │
        ▼
CanonicalClient (typed methods from the pinned contract; one method per call site it replaces)
        │
        ▼
AppController (unchanged layering where possible: state, jobs, epochs)
```

## The pinned contract

`contracts/hermes-gateway-v1-<version>.openrpc.json` in the app repo is a byte copy of the owner's
`apps/shared/src/gateway-contract.openrpc.json` at the version the app targets, with the Hermes
commit recorded next to it. `tool/contract-gen` (a small JVM-free Python script or a Gradle task)
reads that file plus a checked-in list of the methods the app uses and emits
`net/contract/CanonicalModels.kt` (kotlinx.serialization data classes) — generated, never edited.

The method allow-list is the honest scope device: the catalog has 268 methods and 951 schemas, the
phone needs a couple of dozen. Growing the list is an explicit diff.

## Behaviour that must survive

Thread open (resume + history), send (admission id), streaming deltas, tool rows, reasoning,
approvals, clarify, stop/queue, reconnect recovery, model picker, session list. Each has an existing
test; the change keeps them and adds transport-level ones with a scripted fake socket.

## Risks and their answers

- **Owner version drift.** The pinned file names its Hermes commit; a newer owner still works because
  the client sends only declared parameters and checks capabilities first. Regeneration is a task,
  not a runtime dependency.
- **`4009 session busy`.** A truncating submit while a turn runs refuses with `4009`; the app
  interrupts and retries once, as the desktop does.
- **Half-migrated call sites.** The change lands as one branch; a call site that still needs REST
  must say so in `net/README` or be listed in the proposal's recorded split.
- **No seventh screen, no UI redesign here.** The Chats screen (`add-chats-by-bot`) is a separate
  change and reads through this client afterwards.
