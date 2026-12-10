# Decision Controls Spec Delta

## ADDED Requirements

### Requirement: Choice rows are buttons

Every answer the agent offers — an approval choice, a clarify option, a tool question's option —
SHALL draw as a full-width squared frame with a 1 dp rule and a touch target of at least 44 dp, never
as a plain transcript line. The frame SHALL use the app's single frame constant and the theme's
content ink; it SHALL NOT fill, round or introduce a colour literal.

#### Scenario: An approval offers two buttons

- **WHEN** an approval with `once` and `deny` renders in the thread
- **THEN** `Yes` and `No` each draw as a framed button at least 44 dp tall
- **AND** the request sits in the same squared frame as a clarify question

#### Scenario: A clarify and a tool question use the same control

- **WHEN** a clarify prompt or a tool result's question card renders its options
- **THEN** each option draws with the same framed button as an approval choice

### Requirement: Focus and unavailability stay readable

A focused choice SHALL show the reader's focus treatment (doubled rule and surface wash) and MUST NOT
also draw the idle frame. An option the payload does not offer SHALL stay inert and draw dimmer than
an available one.

#### Scenario: Focus replaces the idle frame

- **WHEN** wheel focus lands on a choice
- **THEN** the row shows the doubled rule and wash without a second, inner frame

#### Scenario: An unoffered option cannot be pressed

- **WHEN** a choice has no action because the payload did not offer it
- **THEN** it draws dimmer, keeps no press behaviour, and no frame implies it is available
