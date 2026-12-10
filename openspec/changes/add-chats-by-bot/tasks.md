# Tasks: Chats by bot

Read first: `openspec/changes/add-chats-by-bot/proposal.md` and `design.md`, plus
`docs/research/01-desktop-chats-sidebar.md` rev 3. Non-negotiables are in `AGENTS.md`: SDK chrome
only, square corners (`RectangleShape` via `common/FramedBlock.kt`), no emoji, wheel-first, no seventh
screen, voice never regresses.

## 1. Data: profiles carry the agent name

- [ ] 1.1 Extend the profile mapping in `net/Api.kt` with `ui_meta["hermes-bots"].title` and keep
      `DashboardProfile`'s existing fields; tolerate a missing or malformed `ui_meta`.
- [ ] 1.2 `ProfileRoster.profileDisplayName`/`profileBots` prefer the dashboard title over the
      title-cased key; the existing fallback stays for untitled profiles.
- [ ] 1.3 Unit tests: titled profile renders its title, untitled renders the current fallback, an
      absent `ui_meta` at all renders the fallback.

## 2. Data: one aggregate request, per-bot paging

- [ ] 2.1 `net/Api.kt` gains the aggregate request against `api/profiles/sessions` with
      `profile=all`, `order=recent`, `min_messages=1`, `exclude_sources=<existing set>`, `limit`,
      `offset`, and optional `search`; decode rows through the existing session projection so
      `profile` lands on `SessionSummary`.
- [ ] 2.2 Fallback: when the aggregate answers unsupported or fails, request `api/sessions` for the
      selected profile exactly as today and mark the result single-bot. Both failing stays a load
      error.
- [ ] 2.3 `AppController` groups rows by `profile`: aggregate page first, then any per-bot page
      requested later, deduplicated by id and ordered pinned-first then activity descending then id.
- [ ] 2.4 Per-bot load-more requests that bot's profile and merges only into that bot.
- [ ] 2.5 Tests: grouping across profiles, per-bot paging isolation, fallback path, both-fail error,
      and that a `Bot Chat` row is excluded by exact title.

## 3. UI: two levels on the existing destination

- [ ] 3.1 `SessionsUi`/`SessionsActions` carry bot blocks (name, chat count, collapsed flag) and the
      flattened focus list; keep `SessionRowUi` fields for chat rows.
- [ ] 3.2 Rename the destination label to `Chats` everywhere it is user-visible: top bar, Menu row,
      empty text, New chat row, status/hint lines. The internal route key may keep its name.
- [ ] 3.3 Draw a bot header row (name, `N chats`, collapsed marker) above its chats; nested chat rows
      keep today's two-line design and detail line.
- [ ] 3.4 Wheel focus moves through headers and chats as one list; click on a header toggles,
      click on a chat opens. `Home`/`Menu` return to index 0 as today.
- [ ] 3.5 Opening a chat sets that bot's profile before the thread opens (`AppController.openSession`
      path), so composer, model picker and New chat follow.
- [ ] 3.6 Keep the `Bots` footer entry, search bar action, sanity: no section header anywhere even
      when `ui_meta.sectionId` is present.

## 4. Order mode and persistence

- [ ] 4.1 `Prefs` gains `chatBotOrder: List<String>` (profile names) and `chatCollapsedBots:
      List<String>`; merge rule = saved order, then unseen profiles in dashboard order; stale names
      draw nothing and hide nothing.
- [ ] 4.2 `ORDER` bar action beside `SEARCH`: order mode lists bot headers only, numbered; click
      lifts (existing selected-row style, reverse ink), wheel moves, click drops, back cancels and
      restores.
- [ ] 4.3 Saving writes the new order; leaving and returning keeps it. Collapsing a bot writes to
      `chatCollapsedBots`.
- [ ] 4.4 Tests: lift/move/drop reorders and saves, back restores, unseen profile appends, stale name
      is ignored, collapse persists.

## 5. Gates

- [ ] 5.1 `export ANDROID_HOME=$HOME/.local/share/light-tern-toolchain/android-sdk; export
      JAVA_HOME=$HOME/.local/opt/temurin21`
- [ ] 5.2 `./gradlew :tool:assembleDebug -PlightSdk.path=/home/gav/Projects/light/light-sdk`
- [ ] 5.3 `./gradlew ktlintCheck checkColorLiterals
      -PlightSdk.path=/home/gav/Projects/light/light-sdk` and
      `scripts/check-square-corners.sh`
- [ ] 5.4 `./gradlew :tool:testDebugUnitTest -PlightSdk.path=/home/gav/Projects/light/light-sdk`
- [ ] 5.5 `npx -y @fission-ai/openspec validate --all --strict`

## 6. Report in the verdict (do not edit this change's frozen files)

- [ ] 6.1 Name the files touched, the aggregate request shape used, the fallback proof (a test that
      forces the unsupported path), and the gate commands with their real exit status.
- [ ] 6.2 State explicitly what was not verified: LP3 emulator visuals and physical wheel are the
      owner's acceptance step, not this run's.
