# Tasks — canonical RPC conformance

- [x] 1.1 `session.create`/`session.resume` send `source: "gui"` (the canonical literal set).
- [x] 1.2 `prompt.submit` sends `submission_id`; the 4001 re-resolve retry reuses it.
- [x] 1.3 `approval.respond` sends only the canonical keys (no `request_id`, no `all`).
- [x] 1.4 Bot chat create survives `-32601` from `session.title`/`session.set_hidden`.
- [x] 2.1 Tests: create/resume source, submission id present and stable across the retry, approval
      key set, bot chat that opens with unsupported title/hidden verbs.
- [x] 2.2 Live evidence over the gateway's `/api/ws` (see `evidence.md`).
- [x] 2.3 Gates: `ktlintCheck`, `checkColorLiterals`, `:tool:testDebugUnitTest`.
- [ ] 3.1 Owner: install the rebuilt APK on the phone and confirm new chat, reply, and a tool approval.
