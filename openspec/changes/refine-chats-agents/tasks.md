# Tasks: chats own the agents

Read first: `proposal.md` and `design.md` in this change, plus `AGENTS.md` (wheel-first, SDK chrome,
square corners, no emoji, no seventh screen) and `openspec/specs/chats/spec.md`.

## 1. New chat lands in the agent

- [ ] 1.1 `SessionsScreen`: remember the last bot the owner focused **or** tapped for this visit.
- [ ] 1.2 New chat row: label `New chat in <agent>` when an agent is in context, `New chat`
      otherwise, and create on that agent either way.
- [ ] 1.3 Bot header: trailing `ADD` icon (SDK `LightIcons.ADD`) that creates on that agent, sets the
      remembered agent, and does not toggle the header.
- [ ] 1.4 Unit tests: `ChatsRowAction.NewChat` resolves to the remembered agent; no context means the
      default agent; the icon action is a create, not a toggle.

## 2. Agents collapsed by default

- [ ] 2.1 `Prefs`: `chatCollapsedBots` becomes `chatExpandedBots` (allow list); absent means collapsed.
- [ ] 2.2 `chatBotGroups()`: collapse is `profile !in expanded`, in both the aggregate and the
      single-profile fallback.
- [ ] 2.3 `toggleChatBot` writes the expanded set.
- [ ] 2.4 Unit tests: unseen agent is collapsed, expanding persists, collapsing again removes it.

## 3. Order mode stays open

- [ ] 3.1 A drop saves the order and rebuilds the draft from it instead of closing the mode.
- [ ] 3.2 The bar's right action reads `DONE` and leaves the mode; Back still leaves.
- [ ] 3.3 Unit test: two drops in one draft both persist, in order.

## 4. Delete the Bots page

- [ ] 4.1 Remove `Route.Bots`, `ui/BotsScreen.kt`, the menu entry, the Chats footer row,
      `ChatsFocusStop.BotsFooter`, `ChatsRowAction.Bots` and `SessionsActions.onOpenBots`.
- [ ] 4.2 Remove the controller's bots loading/hidden hooks that only served that route.
- [ ] 4.3 Update `NavigationTest` and `ChatsTest` for the removed route and focus stop.

## 5. Gates

- [ ] 5.1 `./gradlew :tool:testDebugUnitTest`
- [ ] 5.2 `./gradlew ktlintCheck checkColorLiterals` and `scripts/check-square-corners.sh`
- [ ] 5.3 `openspec validate refine-chats-agents --strict`
- [ ] 5.4 Debug build measured on the LP3-shaped AVD: headers collapsed, ADD per header, order page
      stays after a drop, `New chat in <agent>` names its agent.
