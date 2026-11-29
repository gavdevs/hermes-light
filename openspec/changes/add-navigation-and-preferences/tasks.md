# Tasks — add-navigation-and-preferences

Two runs: (A) navigation, bots and counts; (B) settings and startup preference. Gates after every
group: ktlint, colour guard, `scripts/check-square-corners.sh`, unit tests, assembleDebug.

## A1. One thread identity

- [x] A1.1 The thread's top bar left control is **Menu** on every arrival path — from Home, from Sessions, from a bot, from a decision. No back chevron on a thread.
- [x] A1.2 Hardware Back from a thread returns to Sessions; long-back opens Menu. Nothing changes identity because of the route taken.
- [x] A1.3 Test: the top bar's left action resolves to Menu for the thread regardless of how it was opened.

## A2. Menu rows

- [x] A2.1 Menu rows: **Sessions** (was History), **Bots**, **Cron**, **Settings**, **About**, each with a live count.
- [x] A2.2 Sessions opens the session list (unchanged content, new label everywhere its name appears).

## A3. Bots as a place (web-UI parity)

- [x] A3.1 Corrected roster: profiles with name, model and description; no session counts or history scan.
- [x] A3.2 Resolve on selection and bot startup by WS `session.list` (exact `Bot Chat`, profile, include_hidden, limit 200); no REST scan, canonical-id shortcut or recency fallback. Missing → `session.create` → `session.title` → `session.set_hidden` → existing thread path, preferring stored ids including `session_key`. Single-flight per bot; retain thread identity until resolution succeeds, named row errors with retry.
- [x] A3.3 Delete the per-bot session browser and its tests; touch long-press and wheel hold do nothing.
- [x] A3.4 Tests: title-filter RPC, exact identity, ordered creation/title/hide/open, stored-id preference, double-tap single-flight, named RPC failures, no draft mutation/navigation before resolution and hide acknowledgement, no REST scan/recency fallback, inert long-press.

## A4. Counts that don't flash

- [x] A4.1 Counts (sessions, bots, cron) persist locally and render immediately on open — no "unavailable" flash, no placeholder that flips to a number.
- [x] A4.2 Refresh happens in the background on open and at most once every 5 minutes; a failed refresh keeps the last known value and does not clear it.
- [x] A4.3 Tests: cached-first render, throttle, failure keeps cache.

## B1. Settings and startup destination

- [x] B1.1 Settings page: connection host/profile/token-presence summary with Edit connection reusing Setup; Startup choices — New session / Bot profile session (inline profile picker) / Last used session / Sessions list; app name/version.
- [x] B1.2 Persist immediately in Prefs and honour on cold start, including foreground after process death. Bot startup shares canonical Bot Chat resolution; missing last-used session and unknown values fall back to Sessions. Ordinary foreground reconnects keep the current page.
- [x] B1.3 Tests: each startup mode, missing last-used session, unknown-value fallback, and Prefs round-trip.
