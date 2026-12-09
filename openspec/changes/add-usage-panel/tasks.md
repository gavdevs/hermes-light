# Tasks — add-usage-panel

Gates at every commit (JDK 21, SDK path explicit because this runs in a worktree):

```bash
export ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk
export JAVA_HOME=$HOME/.local/opt/temurin21
export PATH="$JAVA_HOME/bin:/usr/sbin:/usr/bin:$PATH"
./gradlew -PlightSdk.path=/home/gav/Projects/light/light-sdk :tool:testDebugUnitTest :tool:assembleDebug
./gradlew -PlightSdk.path=/home/gav/Projects/light/light-sdk ktlintCheck checkColorLiterals
./gradlew -PlightSdk.path=/home/gav/Projects/light/light-sdk :tool:lightSdkValidateDependencies
scripts/check-square-corners.sh
PATH=/usr/sbin:/usr/bin:$PATH npx -y @fission-ai/openspec validate --all --strict
```

## 1. Models and pure helpers

- [ ] 1.1 `net/Quotas.kt`: tolerant models for the envelope, both providers and the three Go meters.
- [ ] 1.2 Parser: `ok:false` carried as a reason; absent meter stays absent; unparseable → typed error.
- [ ] 1.3 `UsageText.countdown`, `UsageText.age` and the full-regeneration ETA (202-minute ticks; no
       assumed step when the payload is silent), all with an injected `now`.

## 2. Fetch and cache

- [ ] 2.1 `Api.quotaUsage()`: one authenticated GET on the existing client; 404, 401/403, timeout and
      parse failure mapped to the panel's failure taxonomy.
- [ ] 2.2 `Prefs`: `usageJson` + `usageFetchedAt` persisted and read through the existing store.
- [ ] 2.3 Freshness: 5-minute threshold as tested pure code; stale rendering decided from it.

## 3. Settings UI

- [ ] 3.1 `SettingsRow` entries for the Usage section (Synthetic block, rule, Go block, rule, status
      line, `Refresh usage`), rendered with the existing `SectionLabel`/`FocusRow` idioms.
- [ ] 3.2 Refresh on Settings show and on the `Refresh usage` row; request cancelled when the screen
      leaves; no polling.
- [ ] 3.3 Failure lines exactly as the design table; cached values kept on failure.
- [ ] 3.4 No reset control; entitlement and renewal shown as facts only.

## 4. Tests

- [ ] 4.1 Parser fixtures: both providers healthy, Synthetic legacy credit shape, missing Go meter,
      one provider `ok:false`.
- [ ] 4.2 `UsageText` boundaries and the freshness threshold on both sides.
- [ ] 4.3 No network in tests; no instrumentation test claimed.

## 5. Evidence

- [ ] 5.1 Report test totals, the assembleDebug result and the lint/colour/square-corner gate results
      in the verdict.
- [ ] 5.2 State plainly that the live end-to-end check needs the `hermes-usage` plugin installed and
      the gateway restarted, and that the emulator/phone check of the section is a human step.
