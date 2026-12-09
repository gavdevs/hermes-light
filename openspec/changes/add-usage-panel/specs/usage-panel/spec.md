# Usage Panel Spec Delta

## Purpose

Show the two AI subscription limits inside Hermes Light's Settings, sourced from the dashboard that
already has internet and holds the keys, so the phone needs neither.

## ADDED Requirements

### Requirement: Settings shows both subscriptions

The Settings screen SHALL render a Usage section with a Synthetic block and an OpenCode Go block,
separated by the app's rule idiom, without adding a screen.

#### Scenario: Both providers reported

- **WHEN** the dashboard returns a quota document with both providers healthy
- **THEN** Settings shows Synthetic's percent remaining, its next regeneration tick and its monthly
  reset renewal, and OpenCode Go's 5-hour, weekly and monthly percent used with their reset times

#### Scenario: No seventh screen

- **WHEN** the user opens Usage
- **THEN** the values appear inside the existing Settings list, and the app's screen count is unchanged

### Requirement: Values come only from the dashboard

The app SHALL read usage exclusively from `GET /api/plugins/hermes-usage/quotas` with its existing
dashboard authentication, and SHALL NOT store or send any provider key.

#### Scenario: Request path

- **WHEN** the panel refreshes
- **THEN** exactly one authenticated request goes to the dashboard quota route, and no request goes
  to `api.synthetic.new` or `opencode.ai`

#### Scenario: Meter missing from the document

- **WHEN** the document omits one of the OpenCode meters
- **THEN** that row reads as unknown and no percentage is invented for it

### Requirement: Stale data is aged, never hidden

The app SHALL persist the last successful document with its fetch time, SHALL render it immediately
when Settings opens, SHALL mark it stale after five minutes in secondary ink, and SHALL keep it when a
refresh fails.

#### Scenario: Fresh cache

- **WHEN** Settings opens with a document fetched less than five minutes ago
- **THEN** the values render immediately in full ink and a refresh runs in the background

#### Scenario: Stale cache

- **WHEN** the stored document is older than five minutes
- **THEN** the values render in secondary ink with their age, and the status line says how old they are

#### Scenario: Refresh fails with cache present

- **WHEN** a refresh fails while cached values are on screen
- **THEN** the values stay and one line names the failure; no dialog and no spinner appear

### Requirement: Failures name their cause

The panel SHALL report each failure as one short line and SHALL distinguish a missing plugin, a
rejected session, an unreachable dashboard and a provider-level failure.

#### Scenario: Plugin not installed

- **WHEN** the quota route answers 404
- **THEN** the section shows `Usage plugin not installed` and the rest of Settings is unaffected

#### Scenario: Provider failure inside a healthy document

- **WHEN** the document reports one provider `ok:false` with a reason
- **THEN** that block shows the reason in place of its values and the other block renders normally

### Requirement: No reset action is offered

The panel SHALL present the Synthetic usage-reset entitlement and renewal as facts and SHALL NOT
render a reset control or a reset counter.

#### Scenario: Reset line

- **WHEN** the Synthetic block renders
- **THEN** it shows the monthly entitlement with the renewal timestamp and no control that claims to
  reset the quota

### Requirement: House rules hold

The section SHALL be wheel-scrollable with every actionable row focusable, SHALL use the existing
`SectionLabel`/`FocusRow`/rule idioms, SHALL not introduce rounded corners or colour literals, and
SHALL cancel its request when Settings leaves the screen.

#### Scenario: Wheel and exit

- **WHEN** the user turns the wheel or clicks `Refresh usage`, then leaves Settings
- **THEN** the list scrolls or refreshes as expected, and no usage request or timer continues after
  the screen is gone
