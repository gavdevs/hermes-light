# Decision: BrightMarket listing cleanup — plain versions, screenshots, real summary (2026-12-21)

**Owner instruction, 2026-12-21**, in his words: Hermes Light is on BrightMarket but "none of my
screenshots are showing up", "the description is very minimal", and "the version is like a V0.7
whatever alpha. I want to remove the alpha tag from the version and just do simple versions like
V0.8 point whatever." He asked for the changes, a fresh build of the latest app version with the
screenshots in the repo, and an update to the description BrightMarket pulls.

## What changed

1. **Plain versions.** `tool/lighttool.toml`: `versionName = "0.8.0"`, `versionCode = 139` (was
   `0.7.0` / 138; the `-alphaNN` suffix only ever lived in the tag and release name). From now on:
   tag `vX.Y.Z`, manifest `X.Y.Z`, `versionCode` +1 per release.
2. **Screenshots in the repo.** New `docs/screenshots/` with four images captured on the LP3 AVD
   (`mealforge_lpi3_ui_test_v1`) against a **sanitized demo gateway** (fake bots/chats, no owner
   data, no tokens): `01-chats.png`, `02-thread.png`, `03-menu.png`, `04-about.png`. The private
   audit directory (`~/Projects/light/hermes-light-audit/`) keeps its role and stays uncommitted.
3. **Summary.** BrightMarket's index reads `apps/dev.loosewire.hermeslight.yml` in
   `gi-os/brightmarket-index` (the original submission left the summary to the repo, so the old
   one-line description was copied in). New consumer-facing summary (243 chars) is in
   `docs/brightmarket.md`; the GitHub repo description is updated to match and a PR to
   `gi-os/brightmarket-index` updates the YAML. Until that PR merges, the listing keeps the old
   one-liner.
4. **Release `v0.8.0`.** Signed locally with the dev key (`CN=Hermes Light Development`, certificate
   SHA-256 `bb818179…8723` — the pinned certificate), one APK asset `hermes-light-0.8.0.apk`,
   published as a **non-prerelease** so the catalogue's "newest release" picks it up.

## Not done

- No `docs/icon.png` yet: the listing tile draws a letter because the SDK tool has no launcher icon.
  Adding a 1024 px square mark (`docs/icon.png`) is the one-file change if the owner wants an icon.
- Nothing was submitted to the Light Tool Library; BrightMarket listing updates come from the repo
  and the index YAML only.

## Verification

- `./gradlew ktlintCheck checkColorLiterals :tool:testDebugUnitTest :tool:assembleRelease --rerun-tasks`
  → BUILD SUCCESSFUL, 766 tests, 0 failures; `scripts/check-square-corners.sh` ok.
- `apksigner verify --print-certs` → v2 scheme, `CN=Hermes Light Development`, not debuggable;
  `aapt2 dump badging` → `versionCode='139' versionName='0.8.0'`.
- App driven on the LP3 AVD against the demo gateway: Setup (password sign-in) → Chats → thread →
  Menu → About showing `v0.8.0`; the screenshots in `docs/screenshots/` are those captures.
