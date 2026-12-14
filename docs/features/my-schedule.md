---
kind: reference
summary: How Android keeps My schedule: storage, migration, changes, proposals and Undo, the derived day view, the heart, Schedule tab, share.
read-when: changing My schedule, the heart, proposals or the Undo history
owns:
  - "app/src/main/java/com/arcu/attnd/domain/MySchedule.kt"
  - "app/src/main/java/com/arcu/attnd/domain/MyScheduleText.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Hearts.kt"
  - "app/src/main/java/com/arcu/attnd/data/ScheduleStore.kt"
  - "app/src/main/java/com/arcu/attnd/data/ScheduleController.kt"
  - "app/src/main/java/com/arcu/attnd/data/HeartStore.kt"
  - "app/src/main/java/com/arcu/attnd/ui/components/MyScheduleHeart.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/ScheduleShare.kt"
  - "app/src/test/java/com/arcu/attnd/unit/MyScheduleTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/MyScheduleTextTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/HeartsTest.kt"
shared:
  - shared/my-schedule.md
---
# My schedule (Android)

The rules: [`../Attnd-Web/docs/shared/my-schedule.md`](../../../Attnd-Web/docs/shared/my-schedule.md). This doc says
how Android implements them. `domain/MySchedule.kt` is a port of iOS `MySchedule.swift` with the same types and
names.

## Types

- **`domain/MySchedule.kt`** (pure Kotlin): `MySchedule` (entries, `hearts`, `add` / `remove` / `move` /
  `setReminder` / `mark`, `organizerChanges` / `keepChange` / `fillFingerprints`, `rows` / `sectionRows` / `upNext` /
  `rows(day)` / `clashes` / `span` / `suggestedTimes`, `reminders` (fire times per entry), `mealsCovered`, `absorb`,
  `proposal`, `apply`, `dayPlan`, `encode` / `decode`; companion `migrate`, `placeIds`, `date`, `nearestReminder`,
  `isFood`, `mealKind`), `ScheduleEntry` / `ScheduleEntryKind` / `ScheduleEntrySource` / `ScheduleTarget`,
  `MyScheduleRow`, `MyScheduleChange` (metric as the API-009 name string), `EntryReminder`, `SuggestedTimes`,
  `OrganizerChange`, `ScheduleProposal`, `ScheduleHistory`, `SchedulePreferences`, `Planner.propose` and
  `PlanEdit.keepingScheduleMeals`. Lenient JSON by hand on kotlinx.serialization's `JsonElement`.
- **`domain/MyScheduleText.kt`**: every word of My schedule in the UI (the heart's descriptions, reminder choices,
  "When?", the snackbars, organizer changes, "3 saved places", the walk that delays "When?"'s first time).
- **`domain/Hearts.kt`** / **`data/HeartStore.kt`**: the hearts codec and a read-only view of My schedule's hearts, so
  search's lists, the filters, the planner, the assistant and the Live Update keep reading hearts.

## Storage (`ScheduleStore`)

`DevicePrefs` (SharedPreferences, in Auto Backup), per event, kept after leaving: `my_schedule_<id>`
(`MySchedule.encode`), the hearts mirror `hearts_<id>` (written on every save, so an older build still sees them),
`schedule_history_<id>` (≤ 20 snapshots, removed when empty), `planner_prefs_<id>` (`SchedulePreferences.encode`) and
`checked_off_<id>` (comma-separated ids). An in-memory cache per event; `update(eventId, undoable)` stores only when
the entries changed and pushes the old schedule when `undoable`; `version` (a `StateFlow`) bumps on every write. No
debounced writer (`SharedPreferences.apply` is already asynchronous).

**Migration** in `ScheduleStore.load` (the first read of an event): without `my_schedule_<id>`, `MySchedule.migrate`
from `hearts_<id>`; then an older build's plan (`plan_<id>`, else `PlanCodec.newestInHistory` of
`plan_history_<id>`) is absorbed (`absorb`; preferences only when `planner_prefs_<id>` is empty; check-offs unioned),
saved, and only then `deleteLegacyPlan`. Fingerprints come from the next bundle (`ScheduleController.onBundle`, which
AppGraph calls on each bundle).

## Changes (`ScheduleController`, AppGraph)

`setLiked` (the heart: an item, or a place saved without a time), `add` (a place with a time; `source` / `reason`),
`remove`, `move`, `setReminder` (not undoable), `applyProposal`, `applyPlan` (`explicit`, `keepPreferences`, and
`reason` replacing item adds' reasons: a shared plan's "In a shared plan"), `undo`, `setCheckedOff`,
`keepOrganizerChange`, `onBundle` and `likeClash` (computed against the day view before the add). API-009 goes
through `track` (`UsageReporter.track`), skipped with `countUsage = false` (screenshot mode). `dayPlan(eventId)` is
cached per bundle identity and `contentVersion`, schedule, preferences and check-offs, and returns null for an empty
plan. The like-clash chip, `DayRoutes`, `LiveAssist` / `LiveHintRules`, `WhyNot`, `PlanShare`, the assistant's
context and the Live Update's "Leave now" read it.

**Proposals**: `AssistantController` builds every proposal kind (a new plan: `planRequest` → `PlanProposals.newPlan`,
kind `PLAN`; edits, versions, swaps, sequences, chips, shared plans) over the day view; Apply is
`ScheduleController.applyPlan` (one Undo step); "undo", the Undo pill and `plan_undo` call `undo`. Onboarding plan
chips open Ask Attnd with the proposal. An edit of the day view keeps its timed food places
(`PlanEdit.keepingScheduleMeals`, applied in `PlanEditor.preview`; a no-op for planner plans). The "Nothing fits" /
"already in your schedule" texts are `PlannerController.NOTHING_FITS` / `ALREADY_IN_SCHEDULE`.

Identifiers (`MyPlanTab`, `PlanStore`, `plan_*` actions, `planOpen`), storage keys and metric names keep "plan" /
"heart"; user-facing text says "schedule" ("Show my schedule", "Undid your last schedule change.", "My schedule for
<event>").

## UI

- **The heart**: `HeartButton` in `ui/components/MyScheduleHeart.kt` (`Favorite` / `FavoriteBorder`, primary tint
  when added; `ToggleOn` / `ToggleOff` haptics; content description "Add <name> to my schedule" / "<name>, in my
  schedule"). The outline heart calls `EventActions.onAdd` → `EventViewModel.addToSchedule` (snackbar "X added to My
  Schedule", Undo → `ScheduleController.undo`). The filled heart opens `ScheduleEntryMenu` (a `DropdownMenu`; Remind
  Me opens a sub-list with the current choice checked); "When?" is `ScheduleTimeDialog` (an `AlertDialog`; walk from
  `MyScheduleText.walkMinutes`). `EventActions` (`LocalEventActions`) carries the bundle, My schedule and these
  callbacks.
- **Schedule tab** (`ScheduleScreen`): `MyScheduleHeader`, `OrganizerChangeRow` (Find Another = `EventViewModel.
  findAnother`: a `swap <name>` turn in Ask Attnd when the plan button is there and the item isn't cancelled, else the
  search sheet), ended rows at alpha 0.5, then "Saved Places"; `showsMySchedule` from the `schedule_tab` layout. While
  My schedule is entirely empty and no search runs, one `HeartHintRow` (outline heart in the accent colour +
  `MyScheduleText.EMPTY`, API-038) sits in its place; Home's Up Next and the chat's Your Day show the same hint.
- **Share** (`MyScheduleHeader` in `ui/screens/ScheduleShare.kt`): a QR icon ("Share my schedule") when
  `scheduleShareLink()` has a link (`PlanShare.scheduleLink`); the sheet ("Share My Schedule") shows the QR, the title
  "My schedule at <event>" with "N items, read-only…", Share and Copy link (`AssistantController.shareFromBlock(
  "schedule", via)`: `share.created` target `plan`, via `share_sheet` / `copy`). The titles are in `MyScheduleText`
  (`shareTitle`, `planShareTitle` "My schedule for Saturday" for the chat's day-plan share, `shareSubtitle`).
- **Places / Map**: the "My Schedule" chip (`MySchedule.placeIds`). On the Map it is always offered (not in screenshot
  mode); on with nothing to pin, a card over the map says why.
- **Home** (`MyScheduleUpNext` in `ui/components/ComponentView.kt`, a `LazyRow` of cards): the saved places row opens
  the search sheet's Saved Places list (`EventViewModel.showSavedPlaces` → `SearchList.SAVED_PLACES`).
- **Reminders**: `LiveFollow.reminders` (≤ `MAX_REMINDERS` 40) with each entry's lead, posted by
  `LiveUpdateController` when due (inexact alarms; each shown once, `remindersShown`).
- The **Live Update** follows My schedule only (`LiveSource` HEARTS / EVENT); the `attnd-open://<e>/plan` link opens
  Ask Attnd.

## Tests

`MyScheduleTest` (the shared cases plus store / controller cases), `MyScheduleTextTest` (`heartAndMenuWords`,
`reminderChoices`, `whenOptionsMarkTheSuggestedTime`, `walkMinutesOnlyWithinWalkingRange`, `undoAndOrganizerTexts`),
`HeartsTest`, `PlanProposalTest` (`everyProposalKindPreviewsThenAppliesAsOneUndoStep`), `PlanEditingTest`,
`PlannerTest` (`dayView`), `AssistantFlowTest`.

## Differences from the shared rules

- **Screenshot mode** (debug-only store captures): My schedule lives in memory only (`ScheduleStore.useMemory`,
  `ScheduleController.useMemoryStorage`; nothing read from or written to the device). The Home, Ask Attnd and Live
  Update shots seed it (`ScreenshotRequest.seed`: the item on now and the next non-overlapping ones, three in all, plus
  two places without a time; `ScheduleController.seed`, no count, no Undo step) and show it. The tab screens' shots
  have `AppUiState.mySchedule` null so no My schedule section, Up Next or chip appears (as on iOS), and therefore the
  heart only toggles (no menu, no snackbar); iOS keeps the menu and toast in memory.
