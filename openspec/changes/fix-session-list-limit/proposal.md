# Fix new-session 422: dashboard session-list cap

## Problem

The dashboard's REST route `GET /api/sessions` is bounded with `le=100`. Hermes Light's
create-recovery fallback (`SessionResolver.listRecent`) asked for 500 rows (`Api.MAX_PAGE_SIZE`
is the transcript cap), so the fallback itself returned a FastAPI **HTTP 422**. Existing threads
opened normally because their descendant lookup found a stored id; a new chat whose provisional id
had no descendant fell through to the list and failed with `Dashboard returned HTTP 422`.

## Change

- Add `Api.SESSION_LIST_MAX = 100` for `GET /api/sessions`; keep `MAX_PAGE_SIZE = 500` for transcript
  routes (`messages`, `around`, `timeline`) whose server bounds are different.
- Use `SESSION_LIST_MAX` in `SessionResolver.listRecent`.
- Default the local endpoint constant to `https://127.0.0.1:9120/` (the gateway listener) instead of
  9119 (the standalone dashboard). The saved setup address still wins.
- Add a regression fixture that rejects `limit > 100` with 422, matching the live dashboard, and
  assert the resolver requests exactly 100 rows.

## Out of scope

- No change to the dashboard server cap.
- No change to the `session.create` RPC or the 4001 error envelope.
- No retirement of the 9119 service; that is an owner decision after client inventory.
