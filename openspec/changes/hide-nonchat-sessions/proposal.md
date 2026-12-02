# Proposal: Session lists match the desktop's visible set

## Problem

The Light app's session lists (Sessions screen, bot/profile lists, menu) show sessions the web and
desktop UIs never display: untitled 0-message GUI drafts, oneshot runs, kanban task threads and
subagent transcripts. The desktop sidebar filters these at the API (`min_messages=1` and a broader
`exclude_sources` list); the phone only excluded `cron`, so the extra rows read as phantom entries.

## Change

- `GET /api/sessions` from the phone now sends `min_messages=1` (default) and
  `exclude_sources=acp,cron,kanban,oneshot,subagent,tool` — the desktop's
  `SIDEBAR_EXCLUDED_SOURCES` minus the external-messaging sources the phone has no separate
  section for.
- Session search sends the same `exclude_sources` (the search route has no `min_messages`).
- The session-identity resolver's list fallback keeps `exclude_sources=null` and
  `min_messages=0`: it must find a brand-new chat whose first message is not persisted yet.

## Non-goals

- No server-side changes; no archived-session UI on the phone.
- External messaging sources (signal, telegram, …) stay listed: the phone has no per-platform
  split to move them into.
