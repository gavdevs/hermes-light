# Tasks: adopt the canonical gateway contract

Read first: `proposal.md`, `design.md`, `docs/research/02-unified-gateway.md`, and the owner's
`website/docs/developer-guide/programmatic-integration.md` in `/home/gav/.hermes/hermes-agent`.
Non-negotiables: `AGENTS.md` (SDK chrome, square corners, no emoji, wheel-first, six screens, voice
never regresses). Do not edit any file under `openspec/changes/` — `tasks.md` checkbox marks only —
and do not touch `openspec/changes/add-chats-by-bot/`, which is a later card.

The owner ships one client, not a rewrite of the UI: `ui/`, `AppController` layering and every
user-visible behaviour stay; the wire changes underneath.

## 1. Pin the contract and generate the models

- [x] 1.1 Copy `/home/gav/.hermes/hermes-agent/apps/shared/src/gateway-contract.openrpc.json` (from
      the installed `v1.0.0`, commit `2e0157dd930`) to `tool/src/main/resources/contract/` as
      `hermes-gateway-v1-v1.0.0.openrpc.json`, plus a `PROVENANCE.md` naming version and commit.
- [x] 1.2 Add `scripts/gen-canonical-models.py`: reads the pinned catalog and a checked-in
      `contracts/canonical-methods.txt` allow-list, emits
      `tool/src/main/kotlin/dev/loosewire/hermeslight/net/contract/CanonicalModels.kt` with
      kotlinx.serialization `@Serializable` data classes (params + results) and a header saying it is
      generated.
- [x] 1.3 Allow-list starts with: `runtime.describe`, `client.capabilities`, `client.hello`,
      `session.create`, `session.list`, `session.resume`, `session.history`, `session.status`,
      `session.events.since`, `session.interrupt`, `session.steer`, `prompt.submit`, `prompt.answer`,
      `approval.respond`, `clarify.respond`, `model.options`, `config.get`, `profiles.list`,
      `commands.catalog`, `session.mutate`.
- [x] 1.4 A unit test decodes a sample payload per generated model, so a stale generation fails the
      build rather than the phone.

## 2. Transport

- [x] 2.1 Replace the dial in `net/Gateway.kt`: `Request.Builder().url(...)` with
      `protocols = listOf("hermes-gateway-v1", "hermes-gateway-ticket.<ticket>")` from the existing
      ticket mint; a negotiated protocol other than `hermes-gateway-v1` fails with one stated line
      ("dashboard is older than this client") and no legacy dial.
- [x] 2.2 One reader coroutine: responses routed by id to a `CompletableDeferred` map, notifications
      to the event bus, server→client requests to a handler table. Unknown ids are dropped with a
      diagnostic line, never a crash.
- [x] 2.3 Keep the existing transport recovery ladders (backoff, sign-in retry, foreground retry) but
      re-mint the ticket on every dial; never reuse one.
- [x] 2.4 Tests with a scripted fake socket: id routing, out-of-order responses, unknown id,
      notification fan-out, a rejected protocol.

## 3. Negotiation

- [x] 3.1 On ready, call `runtime.describe`; store `capabilities`, `session_create.sources`,
      `session_create.parameters`, `profile_id`, `authority_epoch`.
- [x] 3.2 Send `client.capabilities {server_requests: true, client: {name, kind}}`; keep the same
      `CLIENT_NAME` identity used today.
- [x] 3.3 Route every `session.create` through a helper that picks a source from the owner's list and
      strips parameters the owner did not declare (mirror of `apps/shared/src/gateway-canonical.ts`
      `canonicalRequest`).
- [x] 3.4 No call may be sent before negotiation completes; a queued call waits or fails with a
      stated reason.

## 4. The agent's questions as requests

- [x] 4.1 Handle `approval`, `clarify`, `secret`, `vault.code`, `vault.unlock_prompt`, `sudo` as
      requests; answer with a result frame bearing the frame id; answer `-32601` for anything else.
- [x] 4.2 `request.cancel` clears only the matching prompt (by id/method).
- [x] 4.3 Remove the `approval.pending` fence-recovery path in `net/GatewayEvents.kt` and the
      "learned only from approval.pending" branches, since approvals now arrive with their fences.
      Keep the rest of `approval.pending` handling only if a test proves a live case; state which.
- [x] 4.4 Tests: answer a request, answer an unknown method, cancel one of two prompts, an approval
      whose row must not clear until the owner settles it.

## 5. Resume, replay and the live turn

- [x] 5.1 Open a thread with `session.resume`; render `inflight` (user text, streamed assistant text,
      `streaming`, error fields, and `display_kind`/`display_metadata` when present) as the tail of
      the transcript.
- [x] 5.2 Restore `open_requests` as live prompts; replay with `session.events.since` using per-session
      watermarks (or `client.hello` where advertised).
- [ ] 5.3 Delete the REST transcript bootstrap from the open path (`SessionResolver` reconciliation)
      where `session.history` now answers; keep any remaining REST read and say why in `net/README`.
- [ ] 5.4 Tests: reconnect mid-turn rebuilds the same turn, an approval open across a reconnect is
      answerable, a clarify open across a reconnect is answerable.

## 6. Migrate the call sites

- [ ] 6.1 Sessions list (this card: keep the current single-profile list semantics; the Chats card
      changes what is listed) via `session.list`.
- [x] 6.2 Send, stop, steer, queue and model change through `prompt.submit` / `session.interrupt` /
      `session.steer` / `commands.catalog` + `command.dispatch` or `session.mutate` as the catalog
      serves them; every `prompt.submit` carries a `submission_id`.
- [ ] 6.3 Keep REST only for: auth and ticket mint, `api/audio/transcribe`, `api/audio/speak`, the
      quota document, and the cross-profile session aggregate (`api/profiles/sessions` — the
      catalog's `session.list` is per profile and has no offset). Record that split in `net/README`
      in one table.
- [x] 6.4 No behaviour change in `ui/` beyond strings that must name a real state.

## 7. Gates

- [x] 7.1 `export ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk;
      export JAVA_HOME=$HOME/.local/opt/temurin21`
- [x] 7.2 `./gradlew :tool:assembleDebug -PlightSdk.path=/home/gav/Projects/light/light-sdk`
- [x] 7.3 `./gradlew ktlintCheck checkColorLiterals -PlightSdk.path=/home/gav/Projects/light/light-sdk`
      and `scripts/check-square-corners.sh`
- [x] 7.4 `./gradlew :tool:testDebugUnitTest -PlightSdk.path=/home/gav/Projects/light/light-sdk`
- [x] 7.5 `npx -y @fission-ai/openspec validate adopt-canonical-gateway-contract --strict` (the
      repo-wide `--all` run is red on older changes unrelated to this card; do not fix those and do
      not treat them as this card's failure)

## 8. Report in the verdict

- [x] 8.1 Files added/removed, the final REST split table, the generated-model provenance (Hermes
      commit), and each gate command with its real exit status.
- [x] 8.2 What is NOT verified here: a live 1.0.0 owner round trip and LP3 device acceptance are the
      owner's morning check; say so plainly instead of claiming them.
