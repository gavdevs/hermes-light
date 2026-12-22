# BrightMarket listing

[Hermes Light on BrightMarket](https://brightmarket.gzl.dev/app/dev.loosewire.hermeslight/) is
maintained by the hourly rebuild of [`gi-os/brightmarket-index`](https://github.com/gi-os/brightmarket-index)
from this repo's **default branch** and its **newest release**. Nothing is re-submitted per release.

| | |
| --- | --- |
| package | `dev.loosewire.hermeslight` |
| name | Hermes Light |
| category | `productivity` |
| submission | [gi-os/brightmarket-index#183](https://github.com/gi-os/brightmarket-index/issues/183), PR #184 |
| signing pin | `bb818179f25b42bc9f37aee0472222c2ee51fb4dece59086305b70cf388d8723` (the dev key, `CN=Hermes Light Development`) |

## What the index reads

| the catalogue | where it comes from | what it means for us |
| --- | --- | --- |
| name, summary | `apps/dev.loosewire.hermeslight.yml` in `gi-os/brightmarket-index` (the submission left both to us, so the repo name and description were copied in at submission time) | changing the listing text needs a change to that YAML — a PR or the portal's *Your apps* tab. Also keep the GitHub repo description identical so the two never disagree |
| the APK | assets of the **newest non-draft, non-prerelease** release, after `apk_assets.pick_apk` — names containing `debug`, `unsigned`, `androidtest` or `test` are dropped, then exactly one must remain | attach exactly one release APK per tag. Two release-looking APKs refuse the app |
| versionCode | parsed out of the APK manifest (tag only as fallback) | `versionCode` in `tool/lighttool.toml` must rise on every release or the phone refuses the update |
| screenshots | `docs/screenshots/*.png|jpg|jpeg|webp` on the default branch, **sorted by filename** (`screenshots/` and `.github/screenshots/` are fallbacks) | the numeric prefix is the display order, `01-chats.png` is the cover. The directory must exist with at least one image or the listing carries none |
| icon | `docs/icon.png` in this repo, then an F-Droid fastlane path, then the APK's launcher icon | the SDK tool declares no launcher icon, so without `docs/icon.png` the tile draws a letter |

## Version scheme

Owner instruction, 2026-12-21: **plain versions, no alpha suffix.** Tag `vX.Y.Z`, `versionName = "X.Y.Z"`
in `tool/lighttool.toml`, and `versionCode` rising by one on every release (139 for `0.8.0`). The
`0.7.0-alphaNN` tag names were release-lane names only; the manifest always said `0.7.0`. A release
that BrightMarket will offer is the newest **non-prerelease** GitHub release with one APK asset.

Hermes Light is the owner's own app; releases are built and signed locally with the dev key
(`~/keys/hermes-light/hermes-light-dev.jks`, alias `hermes-light-dev`). The certificate is pinned in
the catalogue — do not change the signing key without arranging a handover first.

## Screenshots

- Live in `docs/screenshots/NN-name.png`, committed, sorted by filename.
- Captured on the LP3 AVD (`mealforge_lpi3_ui_test_v1`, 1080×1240 @ 420dpi) against the
  **sanitized demo gateway** — fake bots and chats only, never the owner's real Hermes state, tokens
  or sessions.
- Private QA captures stay in `~/Projects/light/hermes-light-audit/` and are never committed.

## Listing text

Summary (≤320 characters, consumer-facing, no telemetry claims):

> Your own Hermes assistant, built for the Light Phone III. Pick up any chat where you left off,
> move between your assistants, read replies as they arrive, and approve tool steps with the wheel.
> Connects to the Hermes gateway on your own server.

## What must not drift

- **`applicationId` is the listing's identity.** `dev.loosewire.hermeslight` — never change it; a new
  id is a second app installed alongside.
- **The signing certificate is pinned.** Every BrightMarket release has to be signed with the key
  whose certificate SHA-256 is `bb818179f25b42bc9f37aee0472222c2ee51fb4dece59086305b70cf388d8723`;
  a certificate change needs a `HANDOVERS` entry in
  the index's `scripts/build_index.py` before anything ships.
- **The newest release must stay installable.** The catalogue reads the `latest` release, so a
  broken APK or a two-APK release at the top of the list hides the app from new installs until it
  is fixed.
