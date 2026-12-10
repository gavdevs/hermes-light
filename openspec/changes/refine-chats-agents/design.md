# Design: chats own the agents

## Where a new chat lands

The bug is a focus bug, not a routing bug: `createChatSession(profileKey)` already selects the
profile before creating, but the caller supplied `focusedBotProfile()`, which is non-null only while
the *wheel* stands on a bot header. Touch never moves focus, so every tap on `New chat` — and every
tap on a header followed by `New chat` — passed `null` and created on the default profile.

The fix makes the target explicit instead of implicit:

- A bot header carries a trailing `ADD` icon. Tapping it creates on that agent, always.
- The New chat row renders the remembered agent (`New chat in Wayfinder`) and creates there. The
  memory is `remember`ed per screen visit, set by focusing **or** tapping a header, so the wheel path
  (focus a header, wheel up to New chat, click) resolves to the agent the owner just touched.
- With no agent in context the row reads `New chat` and the default agent is the target — the truth,
  stated, rather than a silent default.

The icon is a touch target inside a focus row; the row's own click still toggles the agent. This does
not violate wheel-first: the header is the focus stop, and the action is reachable from the wheel
through the New chat row, which now carries the same target.

## Collapsed by default

`Prefs.chatCollapsedBots` shipped as a **deny** list, so an unseen agent is expanded. Defaulting to
collapsed means the stored set must become an **allow** list of agents the owner expanded:
`chatExpandedBots`. An agent absent from it is collapsed. The old field is dropped; the profile is
JSON with unknown keys ignored, so an old blob loads with every agent collapsed — which is the new
default anyway, and the owner loses nothing he can still do in one click.

## Order mode stays

A drop saves and, instead of closing the mode, rebuilds the draft from the order just saved. The mode
is therefore idempotent across drops and a visit can reorder several agents. `Back` leaves; the bar's
right action becomes `DONE`, because after a drop there is nothing left to cancel.

## Deleting Bots

`Route.Bots`, `BotsScreen`, its menu entry, the Chats footer row and `SessionsActions.onOpenBots` all
go. The route enum keeps its parent chain intact for the remaining destinations; the navigation test
that opens Bots is rewritten to prove the route no longer exists rather than merely unreferenced.
