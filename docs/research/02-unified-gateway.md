# The 1.0.0 unified system: one gateway contract behind TUI, web, desktop — and what Hermes Light should do about it

Research note, 2026-12-09 (rev 1). Source: `/home/gav/.hermes/hermes-agent` at `v1.0.0`
(`package.json` 1.0.0), read at the source plus its own developer docs. Everything below is
source-verified; nothing was measured against a running gateway.

## 1. What "unified" actually is

Not a shared JavaScript UI — a shared **wire contract and transport** that every host speaks:

| Layer | What it is | Where |
| --- | --- | --- |
| Method catalog | Every method, server→client request and event, declared once in Python and validated at dispatch; "a handler registered for a name that has no contract here fails at import: the wire has no undeclared surface" | `tui_gateway/contracts/*.py`, `registry.py` |
| Generated contract | The catalog rendered to TypeScript types **and to OpenRPC 1.3.2**: 268 methods, 951 schemas, 1.4 MB | `scripts/gen_gateway_contracts.py` → `apps/shared/src/gateway-contract.generated.ts`, `gateway-contract.openrpc.json` |
| Transport | JSON-RPC over WebSocket at `/api/ws`, protocol `hermes-gateway-v1`, a single-use ticket in the `hermes-gateway-ticket.<ticket>` subprotocol; stdio for the Ink TUI | `tui_gateway/ws.py`, `apps/shared/src/api/...`, `apps/desktop/src/api/canonical-protocol.ts` |
| Negotiation | `runtime.describe` after the hello: owner identity, `capabilities[]`, `session_create.sources`/`parameters`, skin. Then `client.capabilities {server_requests}` | `tui_gateway/contracts/canonical.py:424` |
| Client kit | `@hermes/shared/gateway-client` (Node): dials with a ticket, re-reads `runtime.describe` per reconnect, translates requests, reconnects with backoff, emits typed events | `apps/shared/src/node/gateway-client.ts`, `gateway-canonical.ts`, `gateway-types.ts` |
| Hosts | Ink TUI, Electron desktop, the dashboard's PTY bridge — all on the same catalog | `website/docs/developer-guide/programmatic-integration.md` |

The doc's own routing rule is the one that names Hermes Light: *"You're writing a custom desktop /
web / TUI host and want every Hermes feature → TUI gateway JSON-RPC."* The OpenAI-compatible HTTP
API and ACP are the other two doors; neither is the phone's door.

Three behaviours come free with that contract and are the reason to adopt it:

- **Undeliverable frames are impossible.** Params are pydantic-validated before the handler runs, so
  a wrong field name is a typed error, not a silent no-op.
- **Questions reach the client as requests, not by polling.** `approval`, `clarify`, `secret`,
  `vault.*`, `sudo`, `connection` are JSON-RPC **requests from the gateway to the client**, answered
  with a response bearing the same id, plus `request.cancel` when withdrawn, and `open_requests`
  replayed on resume.
- **Reconnect is defined.** `session.resume` / `session.activate` return `inflight` (the live turn,
  with `display_kind` for non-human prompts) and `open_requests`; `session.events.since` replays what
  the host missed.

## 2. Where Hermes Light stands today

Read from `tool/src/main/kotlin/dev/loosewire/hermeslight/net/`:

- `Gateway.kt` dials with `client.newWebSocket(Request.Builder().url(url).build(), …)` — **no
  subprotocol offered**, so the connection is the legacy wire (`tui_gateway/ws_legacy_fallback.py`)
  rather than `hermes-gateway-v1`.
- `sendCapabilities` sends `client.capabilities` with **`server_requests: false`** and
  `client: {name, kind: "mobile"}`. By the contract's own rule that is a client which does not answer
  server→client requests, so approvals arrive only through `approval.pending` snapshots — which is
  why `GatewayEvents.kt` (896 lines) carries approval-fence recovery, "a bare `approval.pending`
  refresh carries none of the fences the canonical authority needs".
- No `runtime.describe` anywhere: sources, parameters and capabilities are assumed, not negotiated.
- Data is split across two planes: REST (`Api.kt`, 1289 lines: `api/sessions`, `api/profiles`,
  `api/config`, `api/model/options`, `api/cron/jobs`, quota) and hand-parsed WS frames
  (`GatewayEvents.kt`), with a resolver layer (`SessionResolver.kt`, 367) reconciling the two.
- That split is the history of this project's protocol bugs: `session.create` with
  `source:"desktop"` refused with `4001 invalid_params`, `prompt.submit` without `submission_id`
  refused the same way, and a `Bot Chat`/approval fence class of problems. Each was fixed at the
  call site.

So the app is not "wrong" — it is a hand-built client of a contract that now exists in machine form,
and it pays for every hand-built assumption twice.

## 3. What a rebuild against the unified system looks like

Keep the Light SDK UI, wheel model, wheel-talk/dictation, prefs, setup, thread renderer. Replace the
data plane with one generated, negotiated client.

1. **Pin the contract into the app.** Copy `gateway-contract.openrpc.json` (the version the phone
   is built against) into the repo under a versioned path, and add a small generator that emits
   kotlinx.serialization models **for the subset of methods the phone uses** — the whole 951-schema
   catalog is far too much for a phone app, and a subset the app can grow is honest. Regeneration is
   a build task tied to a Hermes version, never a runtime fetch. Upstream could later grow a
   `--target kotlin`; until then the app owns its generator and says so.
2. **One transport.** `/api/ws` with `hermes-gateway-v1` and the ticket subprotocol, `runtime.describe`
   first, `client.capabilities {server_requests: true}`, and `session.events.since` on every
   reconnect. The ticket mint stays as it is (`api/auth/ws-ticket`, or the loopback token).
3. **Questions answered, not discovered.** `approval` / `clarify` / `secret` handled as JSON-RPC
   responses with the frame's id; `request.cancel` clears the prompt. This deletes the
   `approval.pending` fence-recovery path in `GatewayEvents.kt` instead of patching it again.
4. **Sessions read through the contract.** `session.list`, `session.history`, `session.resume`
   (with `inflight` and `open_requests`) replace the REST transcript bootstrap plus resolver
   reconciliation. REST keeps only what the contract has no verb for (auth, quota, model options are
   canonical verbs too: `model.options`, `config.get`), so this shrinks `Api.kt`.
5. **Capability-gated features.** Voice transcribe/speak stay REST (`api/audio/*`, not in the
   catalog) until a verb exists; the app checks `runtime.describe.capabilities` before using a gated
   method and degrades with a stated reason instead of a `-32601` in the middle of a turn.
6. **Acceptance.** The rebuilt client must connect to the installed 1.0.0 dashboard, create a
   session (`source` from `runtime.describe.session_create.sources`), stream a turn, answer a real
   approval as a request/response, kill the socket mid-turn and rebuild the same turn from
   `inflight`, and answer a clarify after reconnect from `open_requests`.

## 4. Sequencing against the work already specced

`add-chats-by-bot` (committed, `91a00cc`) rebuilds the Chats screen and, as written, still reads
`api/profiles/sessions`. That is fine on either order, but it is cheaper to land the transport first
and then let the screen read `session.list` through the contract. Two honest options:

- **Protocol first**, then the Chats screen on top of it (one card each; the screen's data tasks get
  rewritten when step 4 lands).
- **Chats screen first** (it is small, and it is what the owner sees), then the protocol rebuild,
  accepting that the screen's data layer is written twice.

Recommendation: protocol first. The screen is a day's work and the protocol is the foundation; doing
the screen first means writing its data layer against the plane that is about to be deleted.

## 5. What this does not claim

- No claim that the desktop, web and TUI share UI code: they share the contract, the client kit
  (`@hermes/shared`) and the transport, and each keeps its own UI.
- No claim the phone can use `@hermes/shared` directly: it is TypeScript/Node. The portable assets are
  the OpenRPC catalog, the semantics in the developer docs, and the generated-type discipline.
- `hermes gateway attach --json` is a local-machine helper; a phone reaching the owner over
  Tailscale still mints its own ticket from the dashboard.
