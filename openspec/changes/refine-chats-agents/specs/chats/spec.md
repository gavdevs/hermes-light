# Chats

## MODIFIED Requirements

### Requirement: Wheel focus spans bot headers and chats

Bot headers and chat rows SHALL be focus rows of one list: the wheel moves through both, a click on a
header toggles that bot's chats, and a click on a chat opens it. An agent SHALL start collapsed until
the owner expands it, and that expansion SHALL persist across visits. The destination SHALL open at
its first row.

#### Scenario: A fresh list opens collapsed

- **WHEN** the destination loads an agent the owner has never expanded
- **THEN** only its header is drawn, with its chat count, and no chat row under it

#### Scenario: Collapsing a bot

- **WHEN** the focused bot header is clicked
- **THEN** its chats hide and focus stays on the header

#### Scenario: Expansion survives a return

- **WHEN** the owner leaves Chats with a bot expanded and returns
- **THEN** that bot is still expanded and the list starts at its first row

### Requirement: Order mode sets the bot sequence

A bar action SHALL enter an order mode listing bot headers only, where a click lifts the focused bot,
the wheel moves it, a click drops it and saves. A drop SHALL leave the mode open on the new order so
several agents can be ordered in one visit; `DONE` or back SHALL leave it. The resulting order SHALL
persist and SHALL order every later load; a profile the saved order has never seen SHALL be appended,
and no profile SHALL be hidden by a stale entry.

#### Scenario: Moving a bot

- **WHEN** the owner lifts a bot, turns the wheel and clicks
- **THEN** the bot holds the new position, the order is saved, and the order list stays on screen

#### Scenario: Ordering several agents in one visit

- **WHEN** the owner drops a second bot without leaving the mode
- **THEN** both moves are saved in the order they were made

#### Scenario: A profile the order has not seen

- **WHEN** the dashboard lists a profile absent from the saved order
- **THEN** it is drawn after the known bots, not dropped

### Requirement: Search, new chat and row actions keep working

Search SHALL keep filtering across every bot's chats and SHALL be reachable from a visible `Search
chats` row that is the first row and the first wheel stop. New chat SHALL create on the agent the
owner last focused or tapped, and its row SHALL name that agent; with no agent in context it SHALL
create on the default agent and say so. Rename/delete SHALL remain reachable from a chat row by
long-press and wheel hold.

#### Scenario: Tapping the header's add icon

- **WHEN** the owner taps the `ADD` icon on a bot header
- **THEN** a chat is created on that agent's profile and opened

#### Scenario: New chat names its agent

- **WHEN** a bot header has been focused or tapped and the owner wheels to the New chat row
- **THEN** the row reads `New chat in <agent>` and creates there

#### Scenario: Search from the wheel or from touch

- **WHEN** the owner wheels to the first row or taps `Search chats`
- **THEN** the search screen opens with every bot's chats in scope

#### Scenario: Search across bots

- **WHEN** the owner searches a phrase only one bot's chats match
- **THEN** those chats are listed under their bot header

## REMOVED Requirements

### Requirement: Bots is a separate destination

**Reason**: the Bots page drew the same headers Chats draws, in a second place, and reaching it left
Chats and reloaded the list. Agents are headers in Chats and nowhere else, so the roster page, its
menu entry and the Chats footer row are deleted. The replacement is the header itself, which carries
the agent name, its chat count and the `ADD` icon that creates a chat on it.
