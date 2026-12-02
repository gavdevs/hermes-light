# Proposal: Bot/profile picker opens that profile's session list

## Problem

The Bots screen treats every profile row as a direct Bot Chat launcher. That hides the other
sessions belonging to that profile and makes Forge/Chef unusable as a per-profile session browser.

## Change

- Add `openBotSessions(source)` to the controller: select the profile, then load the session list
  filtered by `profile=<name>` using the existing `GET /api/sessions` support for `profile`.
- Rename the Bots action to `onOpenBotSessions` so the UI explicitly shows the list, not the chat.
- Keep ordinary bot-thread startup on its existing unscoped list lookup; only the explicit profile
  picker applies the filter.

## Non-goals

- No new dashboard endpoints and no server-side model fallback changes.
- No change to the profile's canonical Bot Chat resolution used elsewhere.
