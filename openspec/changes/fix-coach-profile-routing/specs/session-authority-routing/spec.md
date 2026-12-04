## Purpose

Keep live commands and approval snapshots on the Hermes authority that owns the session, even when the user navigates to a different profile.

## ADDED Requirements

### Requirement: Commands follow the owning profile

Hermes Light SHALL route canonical commands for a non-default session to its owner, not the currently visible bot. Default and unscoped sends SHALL keep their existing wire format.

#### Scenario: Non-default session sends after another bot opens
- **WHEN** the client resumes a Coach session and submits to it after opening the default bot
- **THEN** the submit names Coach and the runtime returned under that authority

#### Scenario: A definite stale-session refusal triggers re-resolution
- **WHEN** a submit is explicitly rejected as a missing session and the stored session resolves to a new tip
- **THEN** the client resumes and submits under the same profile, using the new runtime and the original submission ID

#### Scenario: Default session sends
- **WHEN** the client submits to a default session
- **THEN** it sends the existing admission fields without a profile override

### Requirement: Missing approval snapshots are quiet

The approval sweep SHALL handle a rejected `approval.pending` with code `4001` and message `not_found` as unavailable, without showing an error. Other errors SHALL remain visible except the existing legacy `4001 session not found` absence response.

#### Scenario: The snapshot target is unavailable
- **WHEN** `approval.pending` returns exact `4001 not_found`
- **THEN** the sweep reconciles it as absent without an error banner and continues checking other sessions

#### Scenario: Authorization or another RPC error
- **WHEN** the snapshot is refused with `4001 permission_denied`, another rejection message or a different code
- **THEN** the error remains visible and the runtime is not cached as unavailable
