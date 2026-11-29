# Tasks — add-navigation-and-preferences

Two runs: (A) navigation, bots and counts; (B) settings and startup preference. Gates after every
group: ktlint, colour guard, `scripts/check-square-corners.sh`, unit tests, assembleDebug.

## A1. One thread identity

- [x] A1.1 The thread's top bar left control is **Menu** on every arrival path — from Home, from Sessions, from a bot, from a decision. No back chevron on a thread.
- [x] A1.2 Hardware Back from a thread returns to Sessions; long-back opens Menu. Nothing changes identity because of the route taken.
- [x] A1.3 Test: the top bar's left action resolves to Menu for the thread regardless of how it was opened.

## A2. Menu rows

- [ ] A2.1 Menu rows: **Sessions** (was History), **Bots**, **Cron**, **Settings**, **About**, each with a live count.
- [ ] A2.2 Sessions opens the session list (unchanged content, new label everywhere its name appears).

## A3. Bots as a place (web-UI parity)

- [ ] A3.1 The Bots page lists every profile with its model and gateway state.
- [ ] A3.2 Choosing a bot opens that bot's **main session**: its newest non-empty session for that profile, resolved via the session list filtered by profile; if the bot has no sessions, create one and open it.
- [ ] A3.3 Long-press a bot opens that bot's session list (filtered to the profile).
- [ ] A3.4 Tests: main-session resolution (newest, skips empty, creates when none), long-press route.

## A4. Counts that don't flash

- [ ] A4.1 Counts (sessions, bots, cron) persist locally and render immediately on open — no "unavailable" flash, no placeholder that flips to a number.
- [ ] A4.2 Refresh happens in the background on open and at most once every 5 minutes; a failed refresh keeps the last known value and does not clear it.
- [ ] A4.3 Tests: cached-first render, throttle, failure keeps cache.

## B1. Settings and startup destination

- [ ] B1.1 Settings page: endpoint + credentials summary, providers/models, and **Startup** with four choices — New session / Bot profile session (with a bot picker) / Last used session / Sessions list.
- [ ] B1.2 The choice persists and is honoured on cold start (and after a reconnect that restarts the app surface).
- [ ] B1.3 Tests: each startup mode routes to the right surface, unknown value falls back to Sessions list.
