# Proposal — Reliability and polish (owner feedback on alpha8)

## Why

Owner used alpha8 on the phone for real. Ten findings, two of them data loss:

1. A take **fills up** and stops (hard 300 s cap in `Listener`/`DictationTake`), and when the cap is
   hit mid-speech the text **vanishes on release** instead of landing in the composer.
2. The partial transcript keeps typing while still listening, then disappears on release (same cause:
   the commit path after a capped/aborted take returns nothing).
3. **Messages sometimes don't arrive, and the full history isn't there** — thread completeness.
4. **Bots don't appear** in the session view; only one bot is listed, not Hermes / Chef / Forge.
5. Scrolling to the **bottom loops back to the top** and re-scrolls — focus jumps to the composer.
6. A fixed bot name appears (inherited from BrightHermes instead of resolved from profiles).
7. The composer's text area is **narrow with an odd cutoff**, the send label takes too much room.
8. Tool/thinking rows look plain — no structure, unlike a normal Hermes chat.
9. **Approvals don't appear** in the app.
10. No way to **send a log or an error to Hermes** from the app.

## What Changes

- Voice: no cap; every release commits whatever was transcribed; failures keep the partial text.
- Thread: pagination that terminates, older messages on demand, reconcile after reconnect.
- Bots: the real roster (profiles), switchable, named properly — no inherited fixed name.
- Wheel: bounded list ends; group 15 makes thread/composer exits explicit without wrap or reload.
- Composer: full-width bordered field, compact send, and a plus action for images/files.
- Tool rows: bordered, labelled blocks.
- Approvals: rendered on device as blocking rows.
- Diagnostics: in-app log plus "Send to Hermes" that files the log as a turn.

## Impact

`voice/Listener`, `voice/DictationTake`, `ui/ThreadScreen`, `ui/ComposerEditor`, `ui/ToolSummary`,
`ui/BotsScreen`, `AppController`, `net/Api` (profiles, upload, pagination), `ui/UiModels`.
No new permissions beyond what exists; storage only for the log ring buffer.
