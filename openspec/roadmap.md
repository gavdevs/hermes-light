# Roadmap

Owns delivery sequencing for Hermes Light. Milestones are judged on the LP3-shaped emulator and,
at each milestone's end, on the real Light Phone III.

## M0 — Skeleton that boots and talks (first change: add-hermes-light-foundation)

New repository scaffold on the Light SDK: activity, theme, setup screen (endpoint + sign-in/token),
connectivity state machine, session list and read-only thread against the live dashboard. Voice and
deck arrive later; M0 proves the data plane and the wheel.

## M1 — Thread that behaves

Send, streaming render, tool one-liners, reasoning collapse, approvals and clarify as blocking
Light-native rows, queue/stop, reconnect honesty. M1.4 uses dashboard-backed voice: `WheelTalk`
hold/release/turn-to-cancel, `DictationTake` overlapping windows with conservative word-anchor
stitching, and `Listener` AudioRecord capture. The existing 300-second cap remains. Home/Thread
release inserts a draft; M1.5 extends that review-before-send rule to the SDK editor. M1.5 adds a
full-area listening/transcribing panel with live levels and stitched text, plus an SDK Message field
and adjacent Send action. M1.6 reconciles gateway activity before sending and checks idle queued
prompts for one cancellation-safe direct promotion, with an explicit retryable start failure instead
of a silent queue. M1.7 creates desktop-surface chats on the phone and offers explicit
create-and-resubmit recovery for another-window (`4090`) prompt rejection without losing the draft.
On-device recognition is future work (arm64-only sherpa-onnx and approximately 120 MB Parakeet model).

## M2 — Deck that earns its keep

Strip content from live data: running turns, pending approvals, cron fired/unread. One line, zero height
when idle. No tiles, no permanent header.

## M3 — Daily-driver polish

Long-thread paging, search over sessions, notification of replies while backgrounded (if LightOS
policy allows), setup hardening (password + token modes), install/release path (own keystore,
sideload via the owner's tools).

`add-history-management` adds server-wide search (two-character minimum, loaded-history fallback)
and snapshot-fenced, confirmed-only rename/deletion for 0.2.4 / code 108. Actions stay inside
Sessions; no seventh navigation destination. Alpha8 device testing confirmed search/sheet/error
interaction but exposed unfenced mutation rejection and page-local search. Task group 5 addresses
those contracts; new live-dashboard and LP3 acceptance remain pending (no adb/emulator in this task).

`add-reliability-and-polish` group 12 delivers composer v4 in 0.3.2 / code 112: drawn monochrome
controls, separate Stop and queue-capable Send, a compact session-model picker within the composer,
and a single-row 44 dp header. The picker is an overlay, not a seventh destination. Model changes
use the dashboard's session authority rather than modifying the global default. LP3 visual and
physical-wheel acceptance remain separate from local build/unit-test evidence; no adb/emulator
is allowed in this implementation run.

Group 14 follows in **0.3.3 / code 113**: recovered/live decisions lead with their caption in view
and first option selected, even when later prose is newer. Undelivered tool decisions remain
disabled but gain attention and a Home `1 decision` strip. Device visual acceptance is still pending.

Group 15 keeps **0.3.3 / code 113** and restores the two-zone wheel route: newest message down to
composer, composer up to newest message, with older loading only at the oldest boundary.
The composer shares the row focus mark; opening the SDK keyboard retains wheel state. The synthetic
Message controls reader row is superseded by direct composer access. Group 14 decision attention
remains unchanged. No adb/emulator is allowed; physical-wheel and visual acceptance remain pending.

`fix-reconnect-and-scroll` delivers **0.6.1 / code 124**, reconnect recovery before scroll entry:
heartbeat and bounded sign-in retries, fresh credentials, foreground/default-network recovery,
explicit Reconnect, thread entry at latest, detached jump-to-latest, and Sessions/Bots entry at
the first row. Host gates pass (654 tests). Default-network delivery uses an additive local SDK
callback API; LP3 visual/physical-wheel and Android callback acceptance remain unverified
(no adb/emulator in this task).

`add-session-ordering-and-return-refresh` follows without a version bump (**0.6.1 / code 124**):
explicit pinned/activity/id ordering across merged Sessions pages, first-page refresh on Thread
return and foreground Sessions, and fresh index-zero entry after replacement. Bots keep roster
order. LP3 visual and physical-wheel acceptance remain excluded by the no-adb/no-emulator rule.

`add-chats-by-bot` rebuilds Sessions as **Chats**: one ordered list of bots, each with its chats
nested, names taken from `ui_meta["hermes-bots"].title`, the first page from one
`GET api/profiles/sessions?profile=all` request with a single-profile fallback, `Bot Chat` rows
filtered out, per-bot expansion, and a wheel-native ORDER mode persisted in `Prefs`. No folder
sections: the desktop's sections are being removed and the phone reads none of them. Version bump
happens at release; LP3 visual and physical-wheel acceptance remain pending.

## Standing constraints

- Six screens maximum: Home (conditional strip + thread), Menu (status + destinations + recents),
  Sessions, Thread, Bots, Setup; approvals stay inline. Menu v2 supersedes the alpha2 no-menu
  decision. Cron and About expand within Menu; no drawer or tabs. Back: Thread → Sessions → Menu →
  Home. A page whose content fills under half the viewport does not ship.
- Admin surfaces (kanban board, files, MCP, skills, logs, config editors) are out of scope forever;
  they live on the desktop client and in the Hermes Mobile fork.
- Never auto-approve; never fabricate `done`.
