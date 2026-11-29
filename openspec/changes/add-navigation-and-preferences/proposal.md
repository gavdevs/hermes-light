# Proposal — Navigation model, bot-first browsing, cached counts, startup preference

## Why

Owner, after living in the app: a session page has **two identities** depending on how you got there
(Home → menu button; Menu → History → back button), and it shouldn't. Bots should behave like the web
UI — a bot is a place you open, landing on that bot's main session — not a filter over history. And the
menu's counts visibly flash "unavailable → 4 bots → unavailable → 825 sessions", which reads as a bug.

## What Changes

- **One identity for the thread.** Its left control is always **Menu**; it is a top-level page, not a
  nested child of Settings. Hardware Back still walks Thread → Sessions, long-back opens Menu.
- **Menu rows are Sessions and Bots** (Sessions replaces "History"), then Cron / Settings / About.
- **Bots is a place, not a filter.** The Bots page lists profiles with model and description.
  Choosing one resolves its canonical **Bot Chat** every time, including hidden rows; no session-id
  pin or recency selection. Resolve by WS `session.list` with the exact title, profile and hidden rows
  (limit 200), never REST filtering or a registry id shortcut. Missing chats use `session.create`,
  `session.title`, then `session.set_hidden` unless already hidden, before opening the stored id.
  Per-bot resolution is single-flight; failures name the failed RPC on the bot row with retry.
  There is no per-bot session browser; long-press does nothing.
- **Counts are cached and quiet.** The menu renders last-known counts immediately, refreshes in the
  background on open and at most every few minutes, and never shows placeholders that flip to numbers.
- **Startup destination is a setting.** New session / bot-profile session / last used session /
  sessions list, chosen in Settings, saved immediately and honoured on cold start (including after
  process death). Unknown choices and deleted last-used sessions fall back to Sessions; ordinary
  foreground reconnects retain navigation. Connection editing reuses Setup; Settings includes app info.

## Capabilities

### New Capabilities

- `navigation`: one thread identity, Sessions and Bots as the two browsing surfaces.
- `startup-preference`: the user's chosen landing page.

### Modified Capabilities

- `menu-page`: rows renamed, counts cached, no flashing.
- `bots`: a bot opens its canonical `Bot Chat`; no per-bot session browser.

## Impact

`ui/MenuScreen`, `ui/SessionsScreen`, `ui/BotsScreen`, `ui/ThreadScreen` (top bar), `AppController`
(startup routing, count caching, bot → canonical chat), `Prefs` (startup destination), `SettingsScreen`
(new).
