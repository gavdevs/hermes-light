# Decision: night rebuild of Hermes Light, 2026-12-09 → 10

**Owner instruction, 2026-12-09 ~23:30 MST, before going to bed**, in his words: rebuild the Light
app on the unified system ("protocol first, chats behind it"), orchestrate the agents, and *"keep it
running until the Hermes Lite application is rebuilt with the new protocol, with the new UI, and the
latest build is published on GitHub."*

## Scope authorised for this window

1. `adopt-canonical-gateway-contract` — the transport rebuild (card 1).
2. `add-chats-by-bot` — Sessions becomes Chats: one ordered list of bots, chats nested (card 2,
   created after card 1 merges, pinned to the post-merge HEAD).
3. A GitHub **prerelease** carrying the release APK built from the merged main.

## What the delegation does and does not cover

- **Merging is delegated for these two cards only**, and only when all of these hold: the lane's
  review verdict is APPROVE, the gate commands are re-run by the orchestrator in the worktree and
  pass, the diff is confined to the card's stated surface, and `openspec validate <change> --strict`
  is green.
- **Publishing** is authorised as a GitHub prerelease (the alpha lane this repo already uses), from a
  pushed commit, with a signed `assembleRelease` APK. Stable release, phone installation and any
  Light dashboard/library submission remain owner decisions and are **not** covered.
- Nothing else may be merged, pushed, deployed or deleted. If a card is blocked or its verdict is
  not APPROVE, work stops at that point with the reason recorded on the board and in this note's
  sibling (`docs/decisions/` is the audit trail).

## Known at the start of the window

- Transport today: legacy wire, no `hermes-gateway-v1` subprotocol, `client.capabilities` with
  `server_requests: false`, no `runtime.describe`, REST + hand-parsed frames split.
- Desktop sections (`Dev`, `Health`, `Chat`) were removed on the owner's word before the window
  started; every profile is unfiled, so both surfaces are flat agent lists by design.
- Repo-wide `openspec validate --all --strict` is red on older changes unrelated to these two cards;
  the per-change gate is the one that counts.
