# Proposal — usage panel in Settings

## Why

The two subscriptions that gate daily work are invisible from the phone. A standalone LP3 app was
built and installed (`gavdevs/light-quota`), then proved useless in practice: on 2026-12-08 the
phone resolved DNS but had no working TCP egress, so it could only print "Offline". Hermes Light
already holds an authenticated connection to a dashboard that *does* have egress and already holds
both keys. Reporting usage there costs one screen section instead of a second app, a second set of
keys on the device, and a second network path that does not exist.

## What Changes

- **New net layer** `net/Quotas.kt`: models plus a strict parser for the dashboard's quota document,
  and `Api.quotaUsage()` performing one authenticated `GET /api/plugins/hermes-usage/quotas`.
- **Settings gains a Usage section**: Synthetic (percent left, next regeneration tick, monthly reset
  renewal) and OpenCode Go (5-hour, weekly, monthly), separated by the app's rule idiom, with one
  status line carrying freshness or the failure reason, and a `Refresh usage` row.
- **Cache-first**: the last successful document and its fetch time are persisted in `Prefs`; Settings
  renders them immediately, marks them stale after five minutes, and keeps them when a refresh fails.
- **No new screen.** The six-screen cap stands; Usage lives in the Settings list.
- **No reset control anywhere**: Synthetic publishes no reset endpoint or counter, so the panel shows
  the entitlement and renewal as facts.
- **Tests** for the parser, the countdown/freshness formatting and the failure taxonomy, against
  fixtures recorded from the live endpoint.

## Capabilities

### New Capabilities

- `usage-panel`: what the Settings Usage section shows, where the numbers come from, how stale data
  and failures are presented, and the promise that no provider credential ever reaches the phone.

### Modified Capabilities

None.

## Impact

- Repo: `gavdevs/hermes-light` only (`:tool`). No SDK change, no gateway change.
- External dependency: `GET /api/plugins/hermes-usage/quotas` on the user's dashboard, served by
  `gavdevs/hermes-usage` (a separate repo and card). Until that plugin is installed the section shows
  one honest line (`Usage plugin not installed`), not an error state that hides the screen.
- Credentials: none added to the phone. The app reuses its existing dashboard session; the provider
  keys stay on the host.
- Distribution: normal Hermes Light lane (local signed build, GitHub prerelease) — unchanged by this
  change.

## Out of scope

- Any provider key, endpoint or `User-Agent` code on the phone: the app never talks to
  `api.synthetic.new` or `opencode.ai` directly.
- A reset action, a reset counter, notifications, deck tiles, or a standalone Usage screen.
- Other providers, spend history, per-model breakdown, cost estimation.
- The standalone `light-quota` app: parked, not merged.
