# Evidence

- Query-shape proof: `ApiTest` now asserts `min_messages=1` on the visible-list call and
  `exclude_sources=Api.SESSION_LIST_EXCLUDE_SOURCES` on search; `SessionResolverTest` asserts the
  identity fallback keeps `exclude_sources` unset and `min_messages=0`.
- Server-side confirmation of the mismatch: the forge profile store alone holds 43 kanban rows,
  5 untitled oneshot rows and 3 empty `gui` rows; the desktop sidebar excludes those sources and
  requests `min_messages=1` (`apps/desktop/src/app/session/hooks/use-session-list-actions.ts`,
  `SIDEBAR_EXCLUDED_SOURCES`; `apps/desktop/src/api/sessions.ts`).
- Gates: `:tool:testDebugUnitTest`, root `ktlintCheck`, `checkColorLiterals`,
  `scripts/check-square-corners.sh`, `:tool:assembleRelease` all pass.
- Artifact: `release/hermes-light-0.6.6-alpha28.apk`, versionCode 129 / versionName 0.6.6,
  v2-signed (same dev cert `bb818179…`), SHA-256
  `113a2989df17562b9a616192b49788d780bfd8c6d994b1433908736c8d2fd7b5`.
- Not verified on a device yet.
