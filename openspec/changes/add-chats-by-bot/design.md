# Design: Chats by bot

## Shape

Two levels, no folders:

```
[ bot header ]   Forge · 12 chats
    chat row     Fix the gateway fence · 4m · ● live
    chat row     Chats screen plan · 2h
[ bot header ]   Wayfinder · 3 chats
    chat row     Fellowship intake · Tue
```

The desktop's own fallback defines this shape: with no sections, `useAgentSections` returns null and
the chat list renders one agent card per profile with its chats nested. The phone copies that, not
the folder version.

## Why the aggregate endpoint

`GET api/profiles/sessions` (`hermes_cli/web_routers/profiles.py:570`) fans out over every profile's
`state.db`, stamps each row with its owning `profile`, and takes `profile=all`, `order`, `search`,
`min_messages`, `exclude_sources`, `limit` up to 500. One request gives the whole first page and the
per-profile totals; grouping is client-side. The single-profile `api/sessions` route cannot answer
for seven profiles without seven round trips, and its limit is 100.

Fallback matters: the phone must keep working against a dashboard that predates the aggregate. One
`api/sessions` request for the selected profile, one header, no error shown unless both fail.

## Why order mode instead of drag

The panel is 411×472dp with a wheel; there is no drag and no long-press, and the app has no reorder
precedent. An explicit mode — headers only, click to lift, wheel to move, click to drop, back to
cancel — is the only interaction the hardware supports without inventing a gesture. It also makes
the save point obvious.

## Persistence

`Prefs` already rides the encrypted profile's atomic write, so the bot order
(`chatBotOrder: List<String>` of profile names) and the collapse set
(`chatCollapsedBots: List<String>`) live there. Merge rule: saved order first, then any profile the
saved order has never seen in dashboard order; unknown saved names are kept but draw nothing.

## What is deliberately absent

- Section metadata: not read, not drawn, not written. `ui_meta.sectionId` is ignored; `title` is used.
- Group chats (rooms): separate backend surface, no phone client.
- Machine level: one dashboard.

## Risks

- A dashboard without the aggregate: covered by the fallback requirement.
- `Bot Chat` title is a technical contract (`BotSessions.kt`); the list filters by exact title, never
  by a display-name guess.
- Profile selection currently drives model and composer routing; opening a chat must set it before
  the thread loads, or the first send can go to the wrong profile.
