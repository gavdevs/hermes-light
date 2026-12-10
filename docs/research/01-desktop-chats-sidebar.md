# The Hermes 1.0.0 chats sidebar, and what a phone port would take

Research note, 2026-12-09 (rev 3). Source: the owner's installed desktop app,
`/home/gav/.hermes/hermes-agent` (`git describe --tags` = `v1.0.0`), read at the source on that
date, plus the owner's own profile files. Nothing here was measured from a running window: the
packaged desktop app opens no CDP port, so this is a code read, not a screenshot study.

## Decision (rev 3)

The owner has chosen the **flat** shape, on the desktop and therefore on the phone: no folder
sections — one ordered list of agents, each with its chats nested under it. Rev 2's section model is
kept below as background, because it explains what is being turned off and why it falls back cleanly.

What that means concretely:

- **Desktop:** sections are user-created and optional. Deleting the last one returns the agent list
  to its pre-sections form — `useAgentSections` returns `null` and the list renders flat
  (`app/chat/sidebar/agent-sections.ts:46-59`). Members are not deleted; they land in the unnamed
  leftover block, which stops existing as a block once no section does.
- **Desktop ordering:** agent order in that flat list is user order, persisted per machine
  (`store/portal-agent-order.ts`, key `hermes.desktop.portalSidebar.agentOrderByMachine.v1`), so the
  list is dragged into the owner's own sequence and stays there.
- **Phone:** two levels, not three — **bot → chat**, with the bot order owned by the phone (`Prefs`)
  and set through an explicit order mode (§8).

## 0. Background: the grouping this replaces (rev 2)

The sidebar's agent groups were **user-made sections** — folders the owner creates in the Bots pane
and names. The owner's sections, read from `~/.hermes/profiles/*/profile.yaml` →
`ui_meta.hermes-bots`:

| Section | id | Members |
| --- | --- | --- |
| Health | `sec-mx9banyp-g8zwy` | chef, coach |
| Dev | `sec-mx9b9xqz-z5g14` | designer (Inkwright), explorer, forge, productmanager (Wayfinder), tester (Spellbreaker) |
| Chat | `sec-mx9bbbfq-h1d7a` | the desktop's local default agent |

Defined in `apps/desktop/src/plugins/hermes-bots/user-sections.ts` and consumed by the chats sidebar
through `apps/desktop/src/app/chat/sidebar/agent-sections.ts` — one section list, one membership per
bot, shared by the Bots pane and the chat list. Rules worth knowing even after the folders go:

- Membership lives on the bot (`sectionId`, `sectionName` in its profile `ui_meta`); a bot is in at
  most one section and every row is returned exactly once.
- "Unassigned" is not a section: whatever is left, drawn last, where a deleted section's members go.
- Sections keep a stored order, are renameable, deletable with undo, and draw even when empty.
- **No sections at all = the flat list** the owner now wants (`useAgentSections` returns null).
- Section order is local to the machine that made it, never synced.

Files that decide the behaviour (all under `apps/desktop/src`):

| Concern | File |
| --- | --- |
| Section membership model | `plugins/hermes-bots/user-sections.ts` |
| Sidebar's use of sections | `app/chat/sidebar/agent-sections.ts`, `portal/portal-bot-agent-items.tsx` |
| Flat agent order (persisted) | `store/portal-agent-order.ts`, `app/chat/sidebar/use-simplified-agents.ts:253` |
| Section order, search, new chat | `app/chat/sidebar/portal/portal-sidebar.tsx` |
| Agent cards, machines, hidden agents | `app/chat/sidebar/portal/portal-agent-groups.tsx` |
| Machine × profile grouping (second axis) | `app/chat/sidebar/gateway-group-model.ts` |
| Row ink, pitch, meta font | `app/chat/sidebar/portal/portal-sidebar.css` |
| Written rules, wording table | `apps/desktop/DESIGN.md` §Information architecture, §Terminology |

## 1. What changed in 1.0: the noun, then the shape

The redesign keeps one chat surface and renames five product nouns (`DESIGN.md`, "Terminology:
classic vs redesign"). A wording layer over the same backend, not a second app:

| Classic | Redesign (1.0) |
| --- | --- |
| Sessions | **Chats** |
| Profiles / bots | **Agents** |
| Gateways | **Machines** |
| Cron | Routines |
| Artifacts | Library |

Sidebar, top to bottom: header, **New chat**, search in the header's place, Pinned shelf, the agent
list (flat, in the owner's order, once no sections exist), **Group chats**, Routines,
**Hidden agents**.

## 2. Two grouping axes, neither of which the flat port uses

- **User sections** (folders, named) — off by the decision above; the flat list is the fallback.
- **Machine × profile groups** (`gateway-group-model.ts:44`) — buckets sessions by the exact pair
  `[connectionId, profile]`, with `withEmptyProfileGroups` giving every listed profile a block even
  with zero chats. Relevant only with several gateways; the phone talks to one dashboard.

Sorting inside a bot's list is pinned-first, then activity descending, then id — the phone's own
ordering rule already matches.

## 3. Anatomy of the levels

Agent card header: colour tile/robot at 20px, **name** (from `ui_meta.hermes-bots.title` when set —
"Wayfinder", "Spellbreaker", "Inkwright" — else the profile's display name), a second line that is
`N projects · M chats`, or the agent's description, or "no chats", then hover/focus affordances:
`+` new chat with this agent, collapse caret, `…` menu (New chat, Open agent, Hide).

Nested chat rows: 40px tall, as wide as the card, the state dot 24px in, the title 22px after it,
the age 14px from the row's end; a 1px 20% indentation guide centred under the avatar, 36px from the
edge; titles align with agent names at 54px (`DESIGN.md:129-130`, `portal-sidebar.css:1649-1697`).

Selection is **ink only**: the open chat's name brightens and goes semibold, no filled selection
card (`DESIGN.md:121`, `portal-sidebar.css:855-868`). Unread and hovered rows brighten the name too.

## 4. States a row can carry

`portal-sidebar.css:973-1012`, `DESIGN.md:162-167`:

- settled → no leading glyph at all; live/running → spinner or dotted ring; draft → hollow dot;
  idle → filled dot; unread → filled dot plus full-ink name.
- attention priority, highest first: **approval, input, failure, running, unread**.
- Meta (age, status, branch tag) is the mono signal font, uppercase for machine status, natural
  case for timestamps, tabular figures, max 50% of the row.

## 5. Where the data comes from

- `GET /api/profiles` — the roster. Each row carries `ui_meta` (only the `hermes-bots` slice:
  `title`, `sectionId`, `sectionName`, `pinned`, `groups`) — `hermes_cli/profiles.py:885-904`,
  `hermes_cli/web_routers/profiles.py:105`. Even with sections gone, `title` still matters: it is
  how "Wayfinder" replaces "productmanager".
- `GET /api/profiles/sessions` (`web_routers/profiles.py:570`) — the **aggregate**: fans out over
  every profile's `state.db`, tags each row with its owning `profile`, returns `profile_totals` and
  per-profile `errors`, `limit` up to **500**, `order=recent`, `profile=all` by default,
  `min_messages`, `exclude_sources`, `archived`, `search`.
- `GET /api/sessions` (`web_routers/sessions.py:290`) — **one profile only** (no `profile` means the
  serving process's own), `limit` capped at **100**. This is what the phone calls today.
- Section order and `ui_meta` have **no REST write route** (`PUT` covers description / model / soul
  only); the desktop writes both through the gateway's profiles RPC and plugin storage.

`/api/profiles/sessions` exists in the installed v1.0.0 tree; a live probe answers 401 on every path
of 9119/9120 (auth middleware runs before routing), so it is source-verified, not request-verified.

## 6. What Hermes Light does today

- `ui/SessionsScreen.kt` — one flat list titled "Sessions", `SEARCH` bar button, a "New session" row
  above the list (focus index -1), rows showing `SOURCE · age · ● live · current`, footer "Bots",
  end-of-list hint. Focus is a single int with sentinels (-2 search, -1 new) driving `WheelScroll`.
- `ui/BotsScreen.kt` — the roster; tapping a bot calls `openBotSessions`, which sets
  `sessionsBotProfile` and reloads `profile=<name>` (change `add-bot-profile-session-list`). That is
  the only per-bot view the app has.
- `net/Api.kt:293` — `sessions()` hits `api/sessions`, `limit ≤ 100`, `min_messages=1`,
  `order=recent`, `exclude_sources=acp,cron,kanban,oneshot,subagent,tool`.
- `net/Api.kt:219` — `profiles()` already maps `api/profiles`, but `DashboardProfile` keeps only
  name/default/model/gateway/description/canonical session: `ui_meta` is read past and dropped.
- `ProfileRoster.kt:10` — bot names are the profile key title-cased ("Productmanager"), so the
  desktop's real names (Wayfinder, Spellbreaker, Inkwright) never reach the phone.
- `data/Models.kt:66` — `SessionSummary` already carries `profile`, so aggregate rows group without a
  new model. `Prefs.kt` is the existing place for phone-local list preferences.
- `BotSessions.kt` — each profile's "Bot Chat" session is found/created and (best-effort) hidden; the
  canonical authority no longer serves `session.set_hidden`, so these rows can still appear in a list
  (known trade-off).

## 7. A shape that ports honestly

House rules first (`AGENTS.md`): six screens, so this is a **rebuild of Sessions**, not a seventh
destination; SDK chrome only, square corners, no emoji, every row reachable by the wheel.

1. **Rename the destination to Chats** (Menu row, title, empty text, "New chat").
2. **Two levels: bot → chat.** One flat list of bots in the phone's own order; every listed bot
   drawn even with zero chats, its chats nested under it — the shape the desktop shows with the
   sections deleted. No section headers, no folders, nothing to collapse into.
3. **Names from `ui_meta.title`**, else the profile key: Wayfinder, Spellbreaker, Inkwright, Forge,
   Chef, Coach, Explorer. One bot per row, so who you are talking to is the row you opened.
4. **Counts**: `N chats` from the aggregate's rows per bot (cross-checked against `profile_totals`);
   never an invented number.
5. **Data**: one `GET /api/profiles/sessions?profile=all&limit=100&order=recent&min_messages=1`
   replaces the per-profile call; group rows by `profile`. Per-bot "load more" is a `profile=<name>`
   request, so paging stays per bot rather than global.
6. **Wheel model**: bot headers and chat rows are focus rows in one flat index list. Click on a bot
   header toggles its chats; click on a chat opens the thread and selects that bot's profile so
   composer, model picker and new-chat creation route there. Per-bot expansion persists in `Prefs`.
7. **Bot Chat rows**: hide each bot's own `Bot Chat` row (title is already a constant) so the screen
   shows real conversations only. The desktop opens a bot by its canonical chat; the phone's bot
   header is a collapse toggle instead, which is the one deliberate divergence.
8. **Keep Search and New chat** where they are — bar button + first focus row — with "New chat"
   scoped to the focused bot when one is focused, else the selected profile.

## 8. Ordering agents on a wheel-only panel

The desktop drags agent cards and persists the order per machine. The phone has no drag and no
long-press, so the honest equivalent is an explicit mode:

- `ORDER` in the right bar button (beside `SEARCH`) puts the screen in **order mode**: bot headers
  only, chats hidden, each row numbered in its current position.
- Click **lifts** the focused row (reverse-ink row, the app's existing selected style), wheel moves
  it, click **drops**, `Back` cancels and restores.
- Persist in `Prefs`: `chatBotOrder: List<String>` (bot profile names, in order). Bots the phone has
  never placed append in dashboard order, and a stale entry never drops a row — the merge rule the
  desktop's `mergeVisibleReorder` uses.
- Order is phone-local by design: the desktop's agent order is its own per-machine preference and
  the gateway exposes no cross-client ordering field. One shared order would be a new synced field,
  not this change.

## 9. Deliberately not in this pass

- **Group chats (rooms).** A separate backend surface (`gateway/hosted_rooms_*`,
  `hosted_room_router.py`, Bot-Mode plugin store); the phone has no client for it.
- **Sections**: not read, not drawn, not written. If the owner ever wants folders back, §0 is the map.
- **The machine × profile axis.** Meaningful only with several gateways.
- Pins, drag, hover menus, project/worktree nesting.

## 10. The desktop cleanup this implies

Deleting the sections is a UI action in the Bots pane (section menu → Delete; members fall to
"Unassigned" and no bot is touched), after which the chat list returns to its flat pre-sections form
and the per-machine agent order carries the layout. Two clicks per section by hand; by script it
would mean rewriting `ui_meta` across each profile and leaving the desktop's own section list
(`bot-sections-v1`) behind, so the UI path is the correct one.
