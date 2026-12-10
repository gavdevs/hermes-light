# Chats

## ADDED Requirements

### Requirement: History is Chats, organized by bot

The Sessions destination SHALL present itself as Chats and SHALL draw one header row per dashboard
profile, with that profile's chats nested beneath its header. Every profile the dashboard lists
SHALL appear, including a profile with no chats.

#### Scenario: Bot with no chats

- **WHEN** the dashboard lists a profile that no session row is stamped with
- **THEN** its header is drawn with a zero-chat detail line and no chat row under it

#### Scenario: Profiles carry section metadata

- **WHEN** profiles carry folder metadata in `ui_meta`
- **THEN** the screen draws bots, not folders, and no folder header appears

### Requirement: Bot rows use the dashboard's agent name

A bot header SHALL show the profile's `ui_meta["hermes-bots"].title` when it is present, and the
profile key otherwise. The client SHALL NOT invent a different name for a profile the dashboard
already names.

#### Scenario: Titled profile

- **WHEN** a profile's `hermes-bots.title` is `Wayfinder`
- **THEN** its header reads `Wayfinder`

#### Scenario: Untitled profile

- **WHEN** a profile carries no title
- **THEN** its header reads the profile key through the existing display-name fallback

### Requirement: Chats load from the cross-profile aggregate

The first page SHALL come from one `GET api/profiles/sessions` request with `profile=all`,
`order=recent`, `min_messages=1` and the existing excluded sources, and each returned row SHALL be
filed under the profile named on it. Loading more SHALL be scoped to one bot's profile.

#### Scenario: First page in one request

- **WHEN** the screen loads with sessions across several profiles
- **THEN** one aggregate request answers, and every row is filed under its own profile

#### Scenario: One bot pages further

- **WHEN** a bot has more chats than the first page carries
- **THEN** that bot's load-more request names its profile, and no other bot's rows move

### Requirement: Single-profile fallback when the aggregate is unavailable

When the aggregate request fails or is unsupported, the screen SHALL fall back to the existing
single-profile session list for the selected profile and SHALL draw that profile as the only bot. A
fallback SHALL NOT be shown as a load error unless both requests fail.

#### Scenario: Dashboard predates the aggregate

- **WHEN** `api/profiles/sessions` is refused or unsupported
- **THEN** the list renders from `api/sessions` with one bot header and the saved order is untouched

### Requirement: Opening a chat selects the bot that owns it

Opening a chat row SHALL select the profile stamped on that chat before the thread opens, so the
composer, model picker and new chat act on that profile.

#### Scenario: Chat owned by another profile

- **WHEN** a chat stamped `chef` is opened while `forge` is selected
- **THEN** `chef` becomes the selected profile and the thread opens on that session

### Requirement: A bot's own Bot Chat row is not listed

Rows whose title is exactly `Bot Chat` SHALL be omitted from the list; the bot header is that bot's
entry point, not its placeholder session.

#### Scenario: Profile with only a Bot Chat

- **WHEN** a profile's only session is titled `Bot Chat`
- **THEN** its header shows zero chats and no row is listed under it

### Requirement: Wheel focus spans bot headers and chats

Bot headers and chat rows SHALL be focus rows of one list: the wheel moves through both, a click on a
header toggles that bot's chats, and a click on a chat opens it. Each bot's expansion SHALL persist
across visits, and the destination SHALL open at its first row.

#### Scenario: Collapsing a bot

- **WHEN** the focused bot header is clicked
- **THEN** its chats hide and focus stays on the header

#### Scenario: Expansion survives a return

- **WHEN** the owner leaves Chats with a bot collapsed and returns
- **THEN** that bot is still collapsed and the list starts at its first row

### Requirement: Order mode sets the bot sequence

A bar action SHALL enter an order mode listing bot headers only, where a click lifts the focused bot,
the wheel moves it, a click drops it, and back cancels without saving. The resulting order SHALL
persist and SHALL order every later load; a profile the saved order has never seen SHALL be appended,
and no profile SHALL be hidden by a stale entry.

#### Scenario: Moving a bot

- **WHEN** the owner lifts a bot, turns the wheel and clicks
- **THEN** the bot holds the new position and the order is saved

#### Scenario: A profile the order has not seen

- **WHEN** the dashboard lists a profile absent from the saved order
- **THEN** it is drawn after the known bots, not dropped

### Requirement: Search, new chat and row actions keep working

Search SHALL keep filtering across every bot's chats, SHALL be reachable from a visible `Search chats`
row that is the first row and the first wheel stop, the New chat row SHALL follow it and
create on the focused bot's profile when a bot is focused, and rename/delete actions SHALL remain
reachable from a chat row by long-press and wheel hold.

#### Scenario: Search from the wheel or from touch

- **WHEN** the owner wheels to the first row or taps `Search chats`
- **THEN** the search screen opens with every bot's chats in scope

#### Scenario: Search across bots

- **WHEN** the owner searches a phrase only one bot's chats match
- **THEN** those chats are listed under their bot header
