# The wire: `hermes-gateway-v1` on the socket, REST only where the catalog is silent

`Gateway.kt` dials `/api/ws` offering `hermes-gateway-v1` plus
`hermes-gateway-ticket.<ticket>`. A dashboard that selects another protocol is reported as older
than this client in one line; there is no legacy dial. After `gateway.ready` the client calls
`runtime.describe`, keeps its `capabilities`, `session_create.sources` and
`session_create.parameters`, then declares `client.capabilities {server_requests:true}`. No command
is sent before that negotiation settles.

Wire types come from the pinned catalog (`tool/src/main/resources/contract/`) and the generated
`contract/CanonicalModels.kt`; regenerate with `./gradlew genCanonicalModels`, verify with
`checkCanonicalModels`.

## REST split

| Read / write | Transport | Why |
| --- | --- | --- |
| Sign-in providers, password sign-in, `api/auth/ws-ticket`, loopback token | REST (`Auth.kt`) | No catalog verb; the ticket is an auth artefact, re-minted on every dial. |
| `api/audio/transcribe` (and `speak` if ever used) | REST | No catalog verb. |
| Quota document | REST (`api/.../quota`) | No catalog verb in the pinned allow-list. |
| `api/profiles/sessions` cross-profile aggregate, paging, search | REST | `session.list` is per profile, cursor-paged, and has no offset; the merged first page is the one list read the catalog cannot answer. |
| `api/profiles` roster | REST | The catalog's `profiles.list` row has no `gateway_running`; the Bots roster still needs that flag. |
| `api/sessions/{id}/messages`, `/messages/around` | REST | `session.history` returns the stored transcript whole; row-window paging is not a catalog verb. |
| `api/sessions/{id}/latest-descendant` | REST | Stored-tip identity resolution; canonical `session.resume` returns `stored_session_id`, but bot/root aliases still resolve here. |
| `session.create`, `session.resume`, `session.events.since`, `session.interrupt`, `session.mutate` (model), `prompt.submit`, `prompt.cancel`, `approval.respond`, `clarify.respond` | Socket | Canonical methods; `session.create` uses only an owner-offered source and strips undeclared parameters, `prompt.submit` carries `input_id`, `session.interrupt` carries the resume fence. |
| Approval / clarify / secret / vault / sudo questions | Socket | Server→client requests answered with the same frame id; methods this host does not implement are refused `-32601`, never silently dropped. |

Rename/delete still use the fenced REST mutation path in `SessionManagement`/`Api`; moving them to
`session.mutate` is the remaining call-site diff.

## Behaviour kept

Streaming deltas, tool rows, reasoning, approvals, clarify, stop, queueing, model choice and the
session list all keep their existing renderers. `SessionRuntime` only changed the admission key
(`input_id`); `AppController` answers an owner request directly when its frame id is open and falls
back to the catalog method for a prompt it learned from a resume snapshot.
