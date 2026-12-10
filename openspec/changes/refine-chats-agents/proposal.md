# Proposal: chats own the agents — new chat lands in the agent, one order visit, no Bots page

## Problem

Four things the owner hit on the device, all of them in the Chats destination:

1. **New chat ignores the agent.** The New chat row passes whatever the *wheel focus* happens to be
   on, and a tap never moves focus — so a tap on New chat, or a tap on a bot header followed by New
   chat, creates the session on the default profile. The chat he asked for under Wayfinder opens
   under the main agent, and there is no visible control anywhere that says which agent a new chat
   will belong to.
2. **Bots is a page for information Chats already shows.** `Bots` (menu entry and Chats footer row)
   draws a roster of profiles and chat counts — the same headers Chats draws, in a second place.
   Reaching it also means leaving Chats and coming back with the list reloaded.
3. **Order mode is one-shot.** A drop saves the order and closes the mode, so ordering several
   agents means re-entering ORDER, lifting, dropping, again and again.
4. **Every agent starts expanded.** With ten agents the screen opens as a wall of chats and the
   agent names are the minority of the rows.

## Change

- Each bot header carries a trailing `ADD` icon that creates a chat **on that agent**, and the New
  chat row names the agent it will use (`New chat in Wayfinder`), because the last agent focused or
  tapped is remembered for the visit. No agent in context means the default agent, said plainly.
- Agents render **collapsed by default**; expansion is what persists, per agent.
- **Order mode stays open** after a drop: the order is saved and the list remains, so several agents
  can be ordered in one visit. `DONE` (or Back) leaves.
- **The Bots page is deleted** — route, screen, menu entry and the Chats footer row. Agents are
  headers in Chats, nowhere else.

## Non-goals

- No new screen: this removes one and changes rows in an existing one.
- No server change: the agent name, order and collapse state stay phone-owned, and names still come
  from `ui_meta["hermes-bots"].title`.
- No change to chat rows, search, rename/delete, approvals or the thread.
