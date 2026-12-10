# Proposal: Sessions becomes Chats, one ordered list of bots with their chats nested

## Problem

The phone's history screen is a flat list of sessions from a single profile. Nothing on a row says
which bot owns the conversation, and reaching another bot's chats means leaving the screen for Bots
and coming back with the list reloaded. The desktop's 1.0 chats sidebar gives the owner the opposite:
one chat list where each agent is a row, its chats nested under it, in the owner's own order.

Forge's research note (`docs/research/01-desktop-chats-sidebar.md`, rev 3) records that shape and the
dashboard contract behind it. The owner has decided the desktop drops its folder sections, so the
phone must not carry a section level either.

## Change

- The destination renames to **Chats** and draws two levels: a bot header row per dashboard profile,
  then that bot's chats. Every listed profile gets a header, even with no chats.
- Names come from `ui_meta["hermes-bots"].title` (Wayfinder, Spellbreaker, Inkwright) and fall back
  to the profile key. `ui_meta` already rides `GET api/profiles`, which the app fetches today.
- The first page comes from one aggregate request, `GET api/profiles/sessions?profile=all`, whose
  rows are stamped with their owning `profile`. Per-bot paging is a request scoped to that profile.
  If the aggregate is unsupported or refuses, the screen falls back to today's `api/sessions` list
  and names the selected profile as the only bot.
- Opening a chat selects its bot first, so the composer, model picker and new chat act on that
  profile.
- A `Bot Chat` row is not listed: the header is the bot's entry point.
- Bot headers and chats are one wheel focus list; clicking a header toggles that bot's chats, and the
  expansion state persists.
- `ORDER` (bar action beside `SEARCH`) enters an order mode: headers only, click to lift, wheel to
  move, click to drop, back cancels. The order persists in `Prefs`, unseen bots append, and a stale
  entry never hides a bot.

## Non-goals

- No section/folder level, now or as an option: the desktop's sections are being removed, and the
  phone reads no `sectionId`.
- No group chats (gateway rooms), no machine level, no server-side changes.
- No writing of `ui_meta` from the phone: membership and titles are read-only here.
- No seventh screen: this rebuilds the existing Sessions destination, route key included.

## Impact

- `ui/SessionsScreen.kt`, `ui/UiModels.kt`, `AppController.kt` (list state, paging, selection),
  `net/Api.kt` (aggregate request), `data/Models.kt` + `data/Prefs.kt` (title, order, expansion).
- Existing tests that assert "Sessions" wording, a single flat list, or the footer-only bot entry
  need to move to the two-level model.
- `openspec/specs/chats/spec.md` is the new capability of record; `connection-and-scroll` keeps
  owning entry/scroll behavior.

## Acceptance example

The dashboard lists seven profiles. Opening Chats shows seven headers in the saved order — Forge,
Wayfinder, Chef, Coach, Explorer, Inkwright, Spellbreaker — each with its chats underneath, no
folder headers anywhere. Turning the wheel past a bot's last chat reaches the next bot's header.
Opening a `chef` chat switches the selected profile to `chef`, and New chat then creates there.
`ORDER` moves Spellbreaker above Forge; after leaving and returning, Spellbreaker is still second.
