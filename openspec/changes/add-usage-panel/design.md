# Design — add-usage-panel

## Data source

One authenticated `GET {endpoint}/api/plugins/hermes-usage/quotas`, reusing the app's existing REST
client and cookie jar (`net/Http.kt`), with the same bearer/loopback handling every other `Api` call
uses. Nothing on the phone ever contacts a provider directly and no provider key is stored.

Response (contract owned by `gavdevs/hermes-usage`, replica of its `AGENTS.md`):

```json
{"fetchedAt": "...",
 "synthetic": {"ok": true, "percentRemaining": 11.9, "nextRegenAt": "...", "nextRegenPercent": 2,
               "renewsAt": "...", "remainingCredits": null, "maxCredits": null, "error": null},
 "opencode": {"ok": true, "rolling": {...}, "weekly": {...}, "monthly": {...}, "error": null}}
```

Parsing is tolerant in the same way as the rest of the app (`hermesJson`, `ignoreUnknownKeys`): an
absent meter stays absent; `ok:false` is carried through as a reason, never converted into a zero.

## Pure code

`net/Quotas.kt` holds the models and two pure helpers so the panel has no arithmetic in composables:

- `UsageText.countdown(now, target)` → `now`, `6m`, `3h 12m`, `4d 2h`;
- `UsageText.age(now, fetchedAt)` → `2m ago`;
- full-regeneration ETA = `nextRegenAt + 202min * (ceil((100 - percentRemaining) / step) - 1)` when
  the payload carries a step, otherwise omitted (never assume +2%).

Both take an injected `now`, so the tests are deterministic.

## Settings rows

`SettingsRow` gains `Usage` entries rendered inside the existing `LazyColumn`, using the existing
`SectionLabel`, `FocusRow` and rule idioms — no new composable chrome, no rounded corners, no colour
literals (the colour guard stays green).

Order inside the Usage section: Synthetic values, rule, OpenCode Go meters, rule, status line,
`Refresh usage` row. Wheel click on `Refresh usage` refetches; the section also refetches when
Settings is shown. Nothing polls; leaving the screen cancels the request.

## Cache and freshness

`Prefs` gains `usageJson: String?` and `usageFetchedAt: Long` (DataStore, same mechanism as the
existing preferences). Fresh threshold: five minutes (the endpoint itself caches for 60 s). Fresh →
values in full ink; stale → same values in secondary ink with `12m ago`; no cache → one line
`Press refresh`; failure with cache → values kept, failure reason appended to the status line.

## Failure taxonomy (one line each)

| Condition | Line |
| --- | --- |
| 404 / plugin missing | `Usage plugin not installed` |
| 401/403 | `Dashboard rejected the request` |
| network/timeout | `Dashboard unreachable` |
| `ok:false` from a provider | its short reason (`HTTP 401`, `no key`, `no weekly window`) |
| unparseable | `Unexpected usage payload` |

## Tests

- Parser: both providers healthy; Synthetic legacy credit shape; OpenCode missing meter; `ok:false`.
- `UsageText`: countdown boundaries, age formatting, full-regen ETA with and without a step.
- Freshness thresholds at 4m59s and 5m01s.
- No test performs a network request; `Api.quotaUsage` is covered by a fake-client test only if the
  existing test harness already does that for other calls.
