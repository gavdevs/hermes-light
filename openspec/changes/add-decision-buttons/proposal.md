# Answers to an agent's question read as buttons

## Why

Owner report: on the phone, an approval's `Yes` / `No` (and every other answer Hermes asks for) drew
as ordinary transcript text — a `·`-prefixed line at the same weight as everything above it. Nothing
on screen said "this is a control you press". On a 411 dp dark panel with a wheel, the answer rows
have to be the most obviously pressable thing in the thread, and they have to be worth a thumb: the
text line was well under a 44 dp touch target.

The same rows are used for every question the agent asks — approval choices, clarify options
(single and multi), and a tool result's question card — because `readerRows()` expands each choice
into its own row. One rendering serves them all, so it is the right place to fix.

## What Changes

- A choice row is a full-width squared frame: 1 dp rule, ≥ 44 dp tall, label at `Detail`, drawn from
  the theme's `content` ink at partial alpha so it reads as a button without glowing. No fill, no
  rounded corner, no new colour literal — it uses the one frame constant and `RectangleShape` the
  rest of the app already uses.
- Focus stays the reader's: while a row is focused the idle frame is dropped, because `FocusRow`
  doubles the rule and washes the surface. Nothing shifts, since a border draws inside its bounds.
- An option the payload does not offer stays inert and is drawn dimmer: the frame never advertises
  an answer that cannot be sent.
- The approval's own request now sits in the same squared frame as a clarify question, so the
  question and its buttons read as one card instead of loose lines.
- The legacy `pending_approval` resume alias is recovered next to `prompts`/`open_requests`,
  still only when it carries both answer fences, so a waiting approval from that projection is
  answerable too.

## Capabilities

### New Capabilities

- `decision-controls`: how a question's answer rows are drawn and focused.

### Modified Capabilities

None.

## Impact

`ui/common/DecisionButton.kt` (new), `ui/common/ThreadReader.kt` (choice row and the approval
card), `net/GatewayEvents.kt` (`pending_approval` recovery) plus tests and this OpenSpec change.
No state machine, wire, capture or release-mechanism change.
