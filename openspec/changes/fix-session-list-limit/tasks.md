# Tasks

- [x] Reproduce the failure shape in tests: `GET /api/sessions?limit=500` → 422, while existing
      threads still open.
- [x] Add `Api.SESSION_LIST_MAX = 100` and use it in `SessionResolver.listRecent`.
- [x] Keep transcript page caps at `Api.MAX_PAGE_SIZE = 500`.
- [x] Default the local endpoint to 9120 (the gateway listener).
- [x] Run `ktlintCheck`, `checkColorLiterals`, `scripts/check-square-corners.sh`,
      `:tool:testDebugUnitTest`, `:tool:assembleDebug`.
- [x] Build the next local alpha APK and record its digest.

## Delivery

- [ ] Owner installs the APK and confirms New chat against
      `https://the-forge.chameleon-chimaera.ts.net:9120`.
- [ ] Decide whether the standalone 9119 dashboard service is still needed.
