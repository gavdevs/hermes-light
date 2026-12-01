# Connection and scroll

## ADDED Requirements

### Requirement: Explicit session ordering

Sessions SHALL sort complete first-page snapshots and merged pagination results client-side: pinned rows first, activity descending, then id descending for ties. Activity SHALL prefer `last_activity_at` and fall back to `started_at` only when activity is absent; legacy dashboard activity/start fields remain supported. Incoming overlapping page rows SHALL replace previous rows before sorting. Refresh SHALL use current timestamps and pins, never cached sort keys. Search snapshots SHALL use the same ordering. Bots SHALL retain roster order, independent of session activity.

### Requirement: Refresh on Sessions return

When the SDK shows Sessions after Thread or another destination, the client SHALL reload the first page. Foreground return on Sessions SHALL reload the first page through the existing reconnect path without a second screen-show request. Returning from Thread SHALL issue exactly one first-page reload. An active search SHALL be refreshed on stack return so an old search snapshot cannot hide new ordering. Sessions SHALL open at index zero and apply that policy again when the refreshed first page arrives, rather than retaining an old row by key. Pagination SHALL not reset the viewport.
