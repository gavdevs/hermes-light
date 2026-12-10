# Gateway transport

## ADDED Requirements

### Requirement: The app speaks the canonical gateway protocol

The client SHALL connect to `/api/ws` offering the `hermes-gateway-v1` subprotocol together with the
single-use ticket subprotocol, and SHALL NOT depend on the legacy frame dialect.

#### Scenario: Connect to a 1.0.0 owner

- **WHEN** the app connects to a dashboard that advertises `hermes-gateway-v1`
- **THEN** the negotiated subprotocol is `hermes-gateway-v1` and every frame after the handshake is
  a canonical JSON-RPC frame

#### Scenario: Owner without the canonical protocol

- **WHEN** the owner does not negotiate `hermes-gateway-v1`
- **THEN** the app reports that the dashboard is too old for this client in one line, and does not
  fall back to legacy frames

### Requirement: The client negotiates before it calls

After the handshake the client SHALL call `runtime.describe` and SHALL keep the owner's
`capabilities`, `session_create.sources` and `session_create.parameters`. It SHALL then send
`client.capabilities` declaring `server_requests: true`.

#### Scenario: Session creation uses an offered source

- **WHEN** the app creates a session
- **THEN** the `source` it sends is one of the sources `runtime.describe` listed

#### Scenario: Unoffered source

- **WHEN** the desired source is absent from `runtime.describe`
- **THEN** the app refuses locally with a stated reason and sends no `session.create`

### Requirement: The agent's questions are answered as requests

Approval, clarify, secret, vault and sudo requests SHALL be handled as JSON-RPC requests from the
owner and answered with a response bearing the same id. `request.cancel` SHALL clear only the
matching prompt, and an unimplemented method SHALL be answered `-32601`.

#### Scenario: An approval is answered

- **WHEN** the owner sends an `approval` request
- **THEN** the app answers it with a result carrying the chosen value and the same id, and the row
  clears only after the owner settles it

#### Scenario: A prompt is answered elsewhere

- **WHEN** the owner emits `request.cancel` for a prompt the app is showing
- **THEN** that prompt closes and no other prompt is affected

### Requirement: Reconnect rebuilds the live turn

On connect or reconnect the client SHALL resume the open session, render any `inflight` turn exactly
as its persisted history will read, and restore every entry in `open_requests` as a live prompt; it
SHALL replay missed events from `session.events.since`.

#### Scenario: Killed mid-turn

- **WHEN** the socket drops during a running turn and the app reconnects
- **THEN** the partial assistant text already streamed is still shown, the turn keeps streaming, and
  no duplicate user row appears

#### Scenario: Question open across a reconnect

- **WHEN** an approval was pending when the socket dropped
- **THEN** it is shown again after resume and is answerable

### Requirement: Wire types come from a pinned contract

The app SHALL pin the owner's OpenRPC catalog in the repository with the Hermes version it came from,
and SHALL generate its wire models from that file. Hand-written parameter names for a contract method
SHALL NOT be added.

#### Scenario: Regeneration

- **WHEN** the pinned catalog is replaced
- **THEN** regeneration rewrites the generated models and the app compiles without hand edits

### Requirement: Gated verbs are capability-checked

A method that the owner gates behind a capability SHALL be called only when `runtime.describe`
advertises that capability, and its absence SHALL surface as one stated line rather than a failed
turn.

#### Scenario: Missing capability

- **WHEN** a feature's capability is not advertised
- **THEN** the feature states that it is unavailable on this dashboard and the rest of the thread
  keeps working

### Requirement: Existing thread behaviour survives the transport change

Opening, sending, streaming, tool rows, reasoning, approvals, clarify, stop, queueing, model choice
and session listing SHALL behave as they do today, on the new transport.

#### Scenario: Send and stop

- **WHEN** the owner sends a prompt and then stops it
- **THEN** the assistant rows stream, the stop is accepted by the owner, and the thread settles as
  interrupted rather than completed
