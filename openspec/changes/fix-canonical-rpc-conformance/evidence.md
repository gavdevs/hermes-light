# Evidence — canonical RPC conformance

## 1. The contract refuses the old params (server-side, read-only)

```python
from tui_gateway.contracts.registry import CANONICAL_METHODS, canonical_param_problems as c
c(CANONICAL_METHODS['session.create'], {'source': 'desktop'})        # -> ['source']
c(CANONICAL_METHODS['session.create'], {'source': 'gui'})            # -> []
c(CANONICAL_METHODS['approval.respond'], {..., 'request_id': 'r', 'all': False})  # -> ['request_id', 'all']
```

## 2. Live gateway `/api/ws` (2026-12-02, authority_epoch 8, Hermes f3ebe9029b7)

A local client opened the gateway socket with a one-use gateway ticket
(`hermes gateway tickets --serve`, purpose `interactive`, presented in the
`hermes-gateway-ticket.<t>` subprotocol — the `?ticket=` query form only accepts a dashboard
login ticket) and issued the app's exact frames:

```
session.create {"source":"desktop"}                 -> error 4001 invalid_params {"fields":["source"]}
session.create {"source":"desktop","title":"…"}     -> error 4001 invalid_params {"fields":["source"]}
session.create {"source":"gui","title":"…"}         -> result {"session_id":"local-dfa2361…"}
session.resume {"session_id":"<real>","source":"desktop","omit_messages":true} -> result (ok)
prompt.submit  {"session_id":"local-dfa2361…","text":"…"}                       -> error 4001 invalid_params
prompt.submit  {"session_id":"local-dfa2361…","text":"…","submission_id":"forge-probe-1"}
                                                -> result {"admission_id":"a443a73f…","status":"queued"}
session.title / session.set_hidden / session.delete -> error -32601 unknown method
```

The same socket served `session.list`, `session.active_list`, `session.info` and `profiles.list`
normally, which is why the phone could browse threads while every create/send failed.

Two probe sessions (`forge repro`, `forge repro 2`) and the queued probe admission were removed
afterwards with `hermes sessions delete`; the list is back to the owner's own threads.

## 3. Repo gates

```
./gradlew ktlintCheck checkColorLiterals :tool:testDebugUnitTest   -> BUILD SUCCESSFUL
678 → 679 tests, 0 failed
```

New/updated tests: create/resume `source == "gui"`; `prompt.submit` carries a nonblank
`submission_id` and reuses it across the one 4001 re-resolve; `approval.respond` key set is exactly
the canonical four; a bot chat whose `session.title`/`session.set_hidden` are refused still opens.

## 4. Artifact

`release/hermes-light-0.6.7-alpha29.apk` — `versionCode 130`, `versionName 0.6.7`,
v2-only signature (`CN=Hermes Light Development`, SHA-256 `bb818179…8723`), no
`application-debuggable`. Not yet installed on the phone.
