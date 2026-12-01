# Explicit session ordering and refresh on return

## Scope

Keep Hermes Light 0.6.1 / code 124. Sort Sessions after every first-page replacement and pagination merge: pinned first, latest activity descending, id descending for ties. Prefer `last_activity_at`, falling back to start time when activity is absent; retain legacy dashboard field support. Fresh rows replace overlapping page entries so timestamps and pins never become cached sort keys. Bots retain roster order.

Reload the first Sessions page when its SDK screen is shown, including a return from Thread. Foreground reconnect already loads that page; the screen-show hook must not duplicate it. Preserve index-zero list entry. Refresh an active search as well, rather than hiding fresh rows behind an old search snapshot.

## Verification

Cover merged pagination, pins, changing activity, absent activity/start fallback, deterministic ties, exactly one first-page refresh after Thread, foreground Sessions, and unchanged bot order. Run the requested ktlint, color/square guards, unit tests and debug build with the supplied JDKs. No adb, emulator or push; rendered LP3 and physical-wheel acceptance remain unverified. Append results to the existing reliability evidence and sync the implemented specification.
