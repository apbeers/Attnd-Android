---
kind: plan
summary: The parity plan, part 2: the phased implementation order and its status, phase details, risks, what needs a device.
read-when: picking up remaining Android parity work
owns:
---

# Android ↔ iOS parity plan: phases

Part 1 (gap table, architecture mapping, foldables, what is left out): [`ios-parity-plan.md`](ios-parity-plan.md).

## 5. Phased implementation order

Rules for every phase:
- It ships on its own; `./gradlew testDebugUnitTest lintDebug assembleDebug` stays green.
- Screenshot mode keeps working (`ScreenshotRequestTest`).
- Each phase updates the Android `CLAUDE.md` sections it changes.
- Commit straight to `develop` with the tracker ID when there is one (`API-024: …`).
- After shipping an API entry, tick its Android column in attnd-web `API_CHANGES.md`.

Phase 0 (toolchain and dependencies, minSdk 36) runs elsewhere. When it lands, phases may also drop the
`Build.VERSION.SDK_INT < 36` branches they touch (Live Updates, AppFunctions).

### Summary

| # | Phase | Size | Depends on |
|---|---|---|---|
| 1 | Data layer catch-up: decoding, network tidy-ups, offline queue, device id | M | 0 |
| 2 | Removals (follow iOS) + `EventViewModel` split | M | 0 |
| 3a | My schedule: domain + storage + migration (+ `TabLayout` pure port) | M | 1 |
| 3b | My schedule UI | M | 2, 3a, 4 |
| 4 | Tabs, navigation, Options, search sheet, banners, Permissions | L | 2, 3a |
| 5a | Server-driven screens + component catalogue: domain | L | 1 |
| 5b | Component renderer, details, Home, event info, Options rows, context / Apple Music / photo credit | L | 4, 5a |
| 5c | Catalogue-2 tab screens, Updates groups, onboarding layout | M | 5b |
| 6a | Assistant domain: memory, router grammar, budget, tool protocol, sequences | L | 3a, 5a |
| 6b | My plan chat UI + model tool loop (done Nov 25, 2026) | L | 4, 5b, 6a |
| 7 | API-023 themes | S–M | 1 |
| 8 | Live Update + reminders parity | M | 3a, 5a (`LiveActivitySettings`), 7 for colour |
| 9 | API-026 preview phones + `jitter_ms` | S–M | 1 |
| 10a | Foldables: continuity + adaptive layouts | M | 4, 5b |
| 10b | Foldables: differentiated features + checklist + store screenshots | L | 6b, 10a |
| 11 | Performance, hang detector, logging names, server switch (done Nov 25, 2026) | M | 4 |
| 12 | Tracker ticks + optional API-021 / API-025 (API-025 done Nov 25, 2026) | S | — |

### Phase details

**Phase 1 — Data layer catch-up (M)**
- **Scope:**
  - lenient DTOs and domain fields: `event.context` / `locations[].context` / `schedule[].context` (API-018, incl.
    `performers[].apple_music_url` API-030); `event.theme` (API-023); `locations[].image_credit` /
    `image_attribution_url` (API-022/031); `bundle.live_activity`; `bundle.layout` kept raw (`JsonElement`) for 5a;
    `display.tabs` accepting `home`;
  - FCM `jitter_ms`;
  - live place photos excluded from `ImageCachePlan`;
  - network tidy-ups (app-status hourly, devices on change, the 15 s refresh skip, the 15 s retry);
  - `pendingLeaves` + `retryPendingServerWork`;
  - Block Store device id;
  - tick API-013 / API-014 in attnd-web (docs only).
  - Not yet: sending `X-Attnd-Sections` (wait for 5b: sending it makes the server return Home in `display.tabs`).
- **Files:** A`data/api/ApiDtos.kt`, `ApiMapper.kt`, `AttndApi.kt`, A`domain/Models.kt`, `LiveUpdates.kt`,
  `ImageCachePlan.kt`, new `DeviceIdentity.kt`, A`data/EventRepository.kt`, `prefs/DevicePrefs.kt`,
  `ImageDiskCache.kt`, `push/AttndMessagingService.kt`, `AttndApplication.kt` (device id resolve only), `build.gradle`
  (blockstore).
- **Tests:** `ContextDecodingTest` (iOS 7), `ApiMapperTest` additions (from `ModelDecodingTests`), `LiveUpdatesTest`
  (jitter, tidy-up policies), `DeviceIdentityTest`, `ImageCachePlanTest` (live photos).

**Phase 2 — Removals + ViewModel split (M)**
- **Scope:**
  - delete the widget, AppFunctions + shortcuts (+ KSP plugin and dependency, manifest service, xml), calendar
    (domain, UI, action → `neverAvailable` like iOS), the venue geofence, "Ask about this", the Demo pill and the Live
    Update Heart action;
  - split `EventViewModel` into `NavigationState`, `ScheduleController` (a stub around `HeartStore` for now),
    `PermissionsState`, keeping behaviour identical otherwise.
- **Files:** A`widget/*`, A`assistant/*`, `AttndApplication.kt` (AppGraph), `MainActivity.kt`, A`ui/EventViewModel.kt`
  (+ new controllers), A`domain/CalendarEntries.kt`, `AssistantActions.kt` (calendar), `ui/assistant/AssistantIntents.kt`,
  `live/LiveNotifications.kt` / `LiveUpdateReceiver.kt` / `VenueGeofence.kt`, manifest, `build.gradle`, `res/xml`.
- **Tests:** remove the widget / calendar cases from `AssistantFlowTest` / `AssistantExtrasTest` the way iOS did;
  everything else green.

**Phase 3a — My schedule: domain + storage + migration (M)**
- **Scope:**
  - `MySchedule.kt`;
  - the per-event personal JSON with its debounced writer, plus migration;
  - `ScheduleController` real implementation (add with Undo, API-009 metric on membership changes only);
  - planner must-includes from My schedule and its wording;
  - `MySchedule.apply(plan)` on every `PlanStore.applyPlan` / undo;
  - `reconcile`;
  - also the pure `TabLayout.kt` port (no UI yet).
- **Files:** A`domain/MySchedule.kt`, `Hearts.kt` (mirror), `Planner.kt` (reasons), `TabLayout.kt` (new),
  A`data/ScheduleStore.kt` (new), `HeartStore.kt`, `PlanStore.kt`, `prefs/DevicePrefs.kt`, `ScheduleController.kt`.
- **Tests:** `MyScheduleTest` (8), `PlannerTest` re-synced (reason wording), `HeartsTest`, `TabLayoutTest` (11),
  `UsageReportingTest` (metric only on membership changes).

**Phase 4 — Tabs, navigation, Options, search, banners, Permissions (L)** — ✅ done (Nov 22, 2026)
- **Shipped:** `TabLayout` in the shell (`DisplayConfig.layout` / `legacyLayout`, `NavigationController` on `EventTab`;
  Explore, `exploreView` and the My plan tab deleted); Home placeholder (`HomeScreen.kt`, today's essentials); the
  search sheet (`SearchSheet.kt`) or the My plan button (§4.3 states) as the floating button; My plan as a full-screen
  destination; the gear on `optionsTab`'s root; `domain/Banners.kt` (`SwipeDismissRule`, `StatusBadges`, `InAppBanner`)
  + `SwipeUpToDismiss`, Options → Status; the in-app organizer-update banner; Options → Permissions
  (`domain/PermissionRules.kt`) and the join rule; Follow default on. Tests `BannersTest`, `PlanTabTest` tab cases,
  `NavigationControllerTest`. Navigation 3 was not adopted (state stays in `NavState`).
- **Deferred:** Home's urgent card with sideways swipe + Undo and a set of dismissed urgent ids (5b with Home's
  sections); hiding the planner / onboarding plan card without the model (6b: until then Home's My plan card keeps the
  planner on every phone, as the lead asked); distance + arrow on the sheet's place results.
- **Scope:**
  - iOS `TabLayout` in the shell; Home tab placeholder (built-in sections only until 5b; Home is always on);
  - Explore and the My plan tab gone;
  - the floating My plan FAB (with the model; it opens the existing plan UI until 6b) or the search FAB + search sheet;
  - Options gear on `optionsTab` only;
  - status pills with swipe-dismiss, Options → Status;
  - the in-app update banner;
  - Permissions section;
  - Follow default on;
  - the assistant gated on AVAILABLE + quiet download (per §4.3's answer);
  - screenshot mode unchanged (`legacy`).
- **Files:** A`ui/AttndApp.kt`, `ui/MapTab.kt` (rail / FAB placement only), A`ui/screens/OptionsScreen.kt`,
  `SearchScreen.kt`, `ui/components/Common.kt` / `Glance.kt` (banners), A`domain/PlanTab.kt` (`EventTabModel` removal),
  new `domain/Banners.kt`, `NavigationState.kt`, `push/PushNotifications.kt`.
- **Tests:** `PlanTabTest` tab cases → `TabLayoutTest`; `SwipeDismissRule` cases; `ScreenshotRequestTest`.

**Phase 3b — My schedule UI (M)** — ✅ done (Nov 22, 2026)
- **Shipped:** the heart (`ui/components/MyScheduleHeart.kt`: outline = add at once with a haptic and the Undo
  snackbar "X added to My Schedule", a place saved without a time; filled = a menu: Set a Time… / Change Time… (places,
  "When?" with today's times and the Suggested one, Just Save It), Remind Me (5 / 10 / 15 / 30 min / 1 hour / Off),
  Remove from My Schedule (Undo snackbar too)); the Schedule tab's "My Schedule" section (organizer changes "X moved to
  8:00 PM." · Keep / Remove / Find Another (a `swap` turn in Ask Attnd, else the search sheet), timed entries, ended
  ones dimmed) and "Saved Places", honouring the `schedule_tab` layout's `my_schedule` flag, hidden while searching; the
  Liked chip gone from Schedule; Places / Map "My Schedule" chip with the places of My schedule's items; Home's "3 saved
  places" row → the search sheet's Saved Places list (`SearchList`); "like" wording gone from the UI (peek, chips, empty
  states, onboarding, channel descriptions, the assistant's like / unlike replies). Pure words in
  `domain/MyScheduleText.kt` (`MyScheduleTextTest`). Per-entry reminders were already posted by phase 8.
- **Done Nov 25, 2026:** the Schedule section's Share (QR) button and the Map's empty-state card. **Deferred (was):** the Share button; an empty-state
  overlay on the Map for an empty My Schedule chip (the chip shows once My schedule has a place; 10a owns the map).
- **Scope:**
  - heart semantics and menu;
  - the "When?" time dialog for places (suggested times);
  - Remind me;
  - Undo snackbar;
  - Schedule tab sections + organizer changes;
  - Places / Map "My Schedule" chip, Liked chip removed from Schedule;
  - reminders per entry scheduled through `LiveUpdateController` (the shared reminder part of phase 8; move the
    `ReminderPlanner` port here if 8 runs later).
- **Files:** A`ui/components/Glance.kt` (`HeartButton`, `PeekSheet`), A`ui/screens/ScheduleScreen.kt`,
  `LocationsScreen.kt`, `MapScreen.kt`, `ScheduleController.kt`.
- **Tests:** domain covered in 3a; add `suggestedTimes` cases if not yet ported.

**Phase 5a — Server-driven screens + component catalogue, domain (L)**
- **Scope:** port `ScreenLayout`, `Component`, `ScreenFacts`, `TabListLayout`, `UpdatesLayout`, `OnboardingLayout`,
  `LiveActivitySettings`, `DetailColumns`, `HomeColumns`, `HomeColumnWidths`, `TabletopSplit`, `AboutText`, `FoldRules`.
  Pure, no UI.
- **Files:** A`domain/ScreenLayout.kt`, `Component.kt`, `FoldRules.kt`, `AssistantBlocks.kt` (`Component` block).
- **Tests:** `ScreenLayoutTest` (37), `ComponentTest` (6).

**Phase 5b — Renderer, details, Home, context (L)** — ✅ done (Nov 22, 2026)
- **Shipped:** `X-Attnd-Sections: 2` + `EventBundle.layout` (saved ETag per catalogue); `ComponentView` (the one renderer,
  chat blocks + screen components; `ComponentBlock` in chat answers); Home from the `home` layout (two columns ≥ 700 dp);
  place / item details, event info, Options' event rows and the map overlay from their layouts (details in
  `LocationDetail.kt` / `ScheduleDetail.kt`, two columns ≥ 700 dp); API-018 sections, Listen on Apple Music (API-030),
  the photo credit with live attribution (API-031); Home's urgent card with sideways swipe + Undo; the Places "3 events"
  disclosure and the place walk map. Tests `ScreenPartsTest` (PlaceEvents, PlaceWalkMap, photo attribution, Home header
  and urgent, saved ETag, a server layout round trip), `AttndApiClientTest` (header).
- **Deferred:** Home's fold-aware column widths (10a); `PlaceWalkMap.region` (the lite map fits its own bounds); the
  "3 saved places" row opens nothing yet (3b's saved-places list); the remaining `DisplayLogic` cases (map clustering
  overlap, `filterRegion`) go with 10a / 11's map work.
- **Scope:**
  - `ComponentView` and one composable per section type;
  - item / place detail, event info, Options' event rows and the map overlay drawn from the layout;
  - the Home tab drawn from the layout;
  - context sections (API-018), Listen on Apple Music (API-030), photo credit (API-022/031);
  - `PlaceEvents` disclosure and the `PlaceWalkMap` card;
  - **turn on `X-Attnd-Sections: 2`** (needs 5c's screens to fall back to built-in; they do by rule).
- **Files:** new A`ui/components/ComponentView.kt` + `ui/sections/*.kt`, `ui/screens/HomeScreen.kt`, details in
  `LocationsScreen.kt` / `ScheduleScreen.kt`, `ui/components/EventInfo.kt`, `OptionsScreen.kt` (event rows only),
  `MapScreen.kt` (overlay flags), `ui/assistant/AssistantBlocksUi.kt` (shared pieces), `AttndApi.kt` (header).
- **Tests:** `DisplayLogic` cases for `PlaceEvents` / `PlaceWalkMap`; a decoding round trip of a server layout.

**Phase 5c — Catalogue-2 tab screens (M)** — ✅ done (Nov 22, 2026)
- **Shipped:** Schedule / Places tabs from `schedule_tab` / `places_tab` (`TabListLayout`: style, featured first),
  Updates in `UpdatesLayout.groups` (with FAQ / getting there cards, jumps into groups), onboarding cards from
  `onboarding` (welcome with image, `lock_screen` → Follow on Lock Screen), `update_banner` as a Home section (the
  fixed banner stays away then), `status` draws nothing; `rememberLayoutSections`. Domain tests were 5a's
  (`ScreenLayoutTest`: `tabListLayout`, `updatesLayoutEachOnceNewestFirst`, `onboardingLayout`, catalogue 2 decoding).
- **Deferred:** `TabListLayout.showsMySchedule` has nothing to hide until the Schedule tab gets its My schedule section
  (phase 3b / one list); row parts (`show`) are not drawn (iOS neither).
- **Scope:** `schedule_tab`, `places_tab` and `updates_tab` from `TabListLayout` / `UpdatesLayout` (featured, pinned,
  groups); `onboarding` from `OnboardingLayout` (welcome, lock_screen cards); `update_banner` as a section on Home.
- **Files:** `ScheduleScreen.kt`, `LocationsScreen.kt`, `NotificationsScreen.kt`, `OnboardingScreen.kt`.
- **Tests:** in 5a's `ScreenLayoutTest`.

**Phase 6a — Assistant domain (L)** — ✅ done (Nov 22, 2026)
- **Shipped:** everything below except the `PlanDock` rules (`addToPlan` / `planAround` / `summaryLine`: deferred, the
  one-list spec (attnd-web `docs/shared/my-schedule.md`) turns them into My schedule proposals). Tests:
  `ConversationContextTest` (10, iOS's 11 minus the sequence case, which is in `PlanProposalTest`),
  `AssistantToolsTest` (6), `AssistantRouterTest` (32 cases, iOS's), `PlanProposalTest`; the assistant eval
  (`AssistantEvalTest`: catalogue + 50 critical questions in every run; the full router run with `-PassistantEval`):
  **245/247** (iOS 242/247; Android passes "is the beer cold?", "cheapest food" and "bbq pitt lane" through the
  no-AI keyword search, and fails "what did I miss this morning" and "resttoom", as iOS). The `TODO(one-list)` items
  (`PlanCommands.sequence` building a Plan, the controller's SEQUENCE apply, the router's `plan_edit` commands) are
  resolved by the one-list change below.

**One-list change (owner-approved, attnd-web `docs/shared/my-schedule.md`)** — ✅ done (Nov 22, 2026)
- **Shipped:** My schedule is the only stored list (iOS `2b6114b`). Entries get `source` / `reason`;
  `SchedulePreferences` and the check-off set per event; no stored Plan (`PlanStore` keeps none; `applyPlan`, reconcile,
  `MySchedule.apply(plan, previous)`, `PlanHistory`, re-plan / keep / clear and "Your plan changed" removed);
  `Planner.propose` → `ScheduleProposal` (removes only `planner` entries unless asked); one flow (new plans now preview
  as a `PLAN` proposal; edits, versions, swaps, sequences, shared plans and chips) → Apply → one Undo history over My
  schedule (≤ 20, hearts included); the day view (`MySchedule.dayPlan` / `Planner.dayView`) derived for the timeline,
  routes, live hints, WhyNot, sharing and the Live Update (no plan source); the one-time idempotent migration of the old
  `plan_<id>` / `plan_history_<id>` keys (deleted after); "My plan" → **Ask Attnd** in the UI. Tests: `MyScheduleTest`
  (migration, codecs, proposals, history, day view), `PlanProposalTest` (every kind previews, then one Undo step),
  `PlanEditingTest`, `PlannerTest` (`dayView`), `LiveFollowTest`, `AssistantFlowTest`; eval router 245/247, critical
  50/50.
- **For 3b / 6b:** the heart's Undo snackbar can call `ScheduleController.undo` (the add is already a history step);
  the chat's proposal card applies through `AssistantController.applyProposal`.
- **Scope:**
  - `ConversationContext`;
  - the router's My schedule grammar + `schedule_*` actions + app-settings commands (confirm chips);
  - `TokenBudget`, `assemble` / `answerText` / `namedEntities`;
  - the JSON tool protocol (`AssistantTools`: schema text, parse, validate through `ActionRegistry.check`, ≤ 4 rounds,
    two errors stop a tool);
  - sequences, `SwapCommand`, `PlanDock` rules;
  - `ChatTranscript`, `doneLine`, `looksForeign`;
  - `PlanTab.kt` renamed `PlanProposal.kt`.
- **Files:** A`domain/ConversationContext.kt` (new), `AssistantRouter.kt`, `AssistantActions.kt`, `AssistantModel.kt`,
  `AssistantFlow.kt`, `AssistantPrompt.kt` (context feeds retrieval), `PlanTab.kt` → `PlanProposal.kt`, new
  `AssistantTools.kt`.
- **Tests:** `ConversationContextTest` (11); `AssistantRouterTest`, `AssistantFlowTest` and `PlanTabTest` →
  `PlanProposalTest` re-synced to iOS; `PlanDockTest` (7); tool-protocol parser cases (new; mirror the iOS tool
  semantics).

**Phase 6b — My plan chat (L)**
- **Scope:**
  - the chat screen (bubbles, working line, done line, inline components, chips, proposal card, Undo card, Your Day);
  - transcript storage in files;
  - the model turn = the tool loop on `OnDeviceAssistant` (non-streaming `generateContent`), router fallback;
  - shared `/p/` plans as proposal cards;
  - live hints in the chat;
  - retire `MyPlanTab`, the dock, the answer card and `AssistantBarOverlay`.
- **Files:** A`ui/assistant/PlanChat.kt` (new), `PlanTab.kt` (deleted), `AssistantController.kt`, `AssistantBlocksUi.kt`,
  A`data/OnDeviceAssistant.kt`, A`data/PlanStore.kt` (files).
- **Tests:** domain covered; a controller test with a fake model (a JVM test of `AssistantController`'s turn path if it
  stays Android-free; else keep the logic in domain).

**Phase 7 — Themes, API-023 (S–M)**
- **Scope:** `ThemePalette` → Material colour schemes; dark / light by system; screenshot mode keeps the brand purple;
  `LiveThemeMapping` for the Live Update.
- **Files:** A`ui/theme/Theme.kt`, `Color.kt`, new `domain/Theme.kt`, `ui/AttndApp.kt` (one line: the theme passed in),
  `live/LiveNotifications.kt` (colour).
- **Tests:** theme decoding / derivation cases from iOS.

**Phase 8 — Live Update + reminders (M)** — ✅ done (Nov 22, 2026)
- **Scope:**
  - port `LiveActivityPlanner` (follow day with timed places, Now / Next always filled with event fallbacks, free
    until, gates, empty hint, no user position, relative countdowns > 1 h);
  - `live_activity` follows / buttons / stale text;
  - start on join (foreground);
  - Skip + Map + Dismiss actions;
  - `ReminderPlanner` (if not done in 3b).
- **Files:** A`domain/LiveFollow.kt`, A`live/LiveUpdateController.kt`, `LiveNotifications.kt`, `LiveUpdateReceiver.kt`.
- **Tests:** `LiveFollowTest` re-synced to the iOS 26 cases.
- **Built:** `domain/LiveFollow.kt` rewritten as iOS's `LiveActivityPlanner` (`followDay` with `FollowPlace`, `inputs`
  for `live_activity.follows`, `decision`, `content`, `decorate` (buttons, stale text, empty hint, Leave now), `staleAt`,
  `urgent`, `endedToday`) + `render` (the notification texts) + `nextWake` + per-entry `reminders`; the controller
  follows My schedule (`ScheduleController`), posts at once in the foreground, uses no position for the content;
  `PlanStore.follows` defaults on. `LiveFollowTest`: 24 tests (iOS cases that apply + Android's texts). Not drawn:
  `stale_text` (see CLAUDE.md, divergences).

**Phase 9 — Preview phones + jitter, API-026 (S–M)** — ✅ done (Nov 22, 2026)
- **Scope:**
  - `preview` kept by `JoinLinks` (App Links, QR, code field);
  - `preview_token` on join (redacted);
  - `preview` in the join answer → `DevicePrefs.previewEventId`;
  - `PreviewPoller` (`changes/` long-poll while started, `retry_after`, 15 s on errors, stops on `preview: false`,
    leave or switch);
  - never in screenshot mode.
- **Files:** A`domain/JoinLinks.kt`, `LogRedaction.kt`, A`data/api/AttndApi.kt` / `ApiDtos.kt`, new
  `data/PreviewPoller.kt`, `MainActivity.kt`, `EventRepository.kt`.
- **Tests:** `JoinLinksTest` (preview kept), a poll-policy test (pure), `LogRedactionTest` (token never logged).
- **Built:** `JoinLinks.previewToken` (join links only, iOS's token alphabet, ≤ 512), `PreviewPoll` (`next`, `runs`,
  `showsCapsule`, `afterJoin`) in `domain/PreviewPhone.kt`, `JoinRequest.previewToken`, `StatusResponseDto.preview`,
  `AttndApi.changes`, `EventRepository.previewEventId` (`DevicePrefs.previewEventId` in the non-backed-up device file;
  cleared by leave / switch / 404 / `preview: false`), `PreviewPoller` (started from `MainActivity`'s RESUMED block via
  `EventViewModel.previewSync`), the green "Instant updates on" pill in `EventStatusPills`; `Redact` masks
  `preview=` / `preview_token=`. Tests: `PreviewPhoneTest` (iOS's `testPreviewPoll` / `testPreviewToken_LinksAndJoinBody`
  cases + Android's).

**Phase 10a — Foldables: continuity + layouts (M)** — ✅ done (Nov 22, 2026)
- **Scope:**
  - `configChanges`;
  - one map instance; pane leads, map trails;
  - `MapUiState`;
  - Home two columns + key-based scroll restore;
  - detail two columns;
  - `FoldAwareSplit.splitAt` into domain;
  - the Undo toast pane;
  - tabletop Home split (glance + list, no At the Event mode yet).
- **Files:** manifest, `ui/MapTab.kt`, `MapScreen.kt`, `HomeScreen.kt`, the detail screens,
  `ui/components/FoldAwareSplit.kt`, `domain/FoldRules.kt`.
- **Tests:** `FoldRules`, `HomeColumnWidths`, `DetailColumns`, `TabletopSplit` (from 5a), `splitAt`.
- **Built:** `configChanges` on `MainActivity` (no size qualifiers exist; noted in `CLAUDE.md`); `MapTab` as one
  custom `Layout` with the optional pane in slot 1 and `EventMap` always in slot 2 (pane leads, map trails, on the
  hinge via `MapPaneLayout`; tabletop map top / pane bottom via `FoldSplit`), so one `GoogleMap` survives every
  posture. The **stable-slot layout was chosen over `movableContentOf`**: it needs no special API, and with
  `configChanges` the composition itself survives a fold; neither could be checked on a hinge here. `MapUiState`
  (saveable: selected pin, category, Liked; a pane tap selects and centres the pin). `FoldAwareBox` (window hinges
  → the container's `FoldPosture`); Home's columns meet at the reported vertical hinge, the tabletop glance on the
  top half (`TabletopGlanceView`, `TabletopGlance`: event, clock, urgent, Now + progress, Next + live countdown) and
  the rest below; Home's top section kept by key across one column / two columns / tabletop. Detail columns on the
  hinge (24 dp each side), one readable ≤ 680 dp column otherwise. `PaneSnackbarHost` + `trackTouches`: the Undo
  toast in the tapped pane (else the primary: the map on the Map tab). Pure: `FoldPosture`, `FoldSplit`
  (`FoldAwareSplit.splitAt` moved), `MapPaneLayout` in `FoldRules.kt`; `UndoToastPane`, `TabletopGlance` in
  `FoldFeatures.kt` (phase 10b extends it). Tests: `FoldRulesTest` (iOS `testFoldPosture`,
  `testUndoToastStaysInOnePane`, the two tabletop glance tests, + Android hinge / split / pane cases).
  **Deferred to 10b:** At the Event mode + offer card, linked panes (schedule pane → pin), and everything else
  listed there; the schedule pane's taps still open the item's detail.

**Phase 10b — Foldables: differentiated features (L)**
- **Scope:**
  - At the Event mode + offer card;
  - time-travel map; linked panes;
  - stage vs stage; planning board;
  - drag and drop;
  - flyer + map with ML Kit text recognition;
  - `docs/FOLDABLE_CHECKLIST.md` from the current adaptive tiers;
  - foldable screenshots in `store-screenshots.yml`.
- **Files:** new A`ui/fold/*.kt`, `domain/FoldFeatures.kt`, `FlyerScreen.kt`, `MapScreen.kt`, `ScheduleScreen.kt`
  (detail pane), `PlanChat.kt` (board pane), `build.gradle` (text-recognition), `scripts/ci/screenshots.sh`.
- **Tests:** `FoldFeaturesTest` (iOS `DuoFeaturesTests` 13).

**Phase 11 — Performance, logging, server switch (M)**
- **Scope:**
  - `uiState` and search index on `Dispatchers.Default`;
  - the main-thread hang detector (`perf.hang`, DEV builds) + optional JankStats;
  - Trace sections;
  - the missing `LogEvent` names emitted at their sites;
  - `BuildConfig.UPLOAD_LOGS` (debug builds stop uploading);
  - the dev-build server switch;
  - map polish (cluster radius, follow modes, chip refit);
  - optional Baseline Profile.
- **Files:** `EventViewModel.kt`, `domain/LogEvents.kt`, `data/log/*`, `build.gradle`, `OptionsScreen.kt` (switch),
  `MapScreen.kt`.
- **Tests:** `LoggingTest` (names), a pure server-switch rule test.

**Phase 12 — Tracker and optional entries (S)**
- **Scope:**
  - tick API-018, 022, 023, 024, 026, 027, 030 and 031 as they ship (each phase does its own);
  - optional, only if the lead wants Android ahead of iOS: API-025 `event_full_free` message (tiny) and API-021
    `plan_suggestions` in onboarding / the empty chat.

### Parallel tracks (no shared files)

- **Wave 1:** **Phase 1 ∥ Phase 2.**
  - Both touch `build.gradle` and `AttndApplication.kt`, but in different blocks (1 adds a dependency and the device-id
    resolve; 2 removes dependencies and AppGraph entries).
  - If the agents can't rebase, run 2 first; it is mostly deletions.
- **Wave 2:**
  - Track A: Phase 3a ∥ Phase 5a (domain only, different files: 3a touches `MySchedule` / `Planner` / `Hearts` /
    `TabLayout`, 5a touches `ScreenLayout` / `Component` / `FoldRules` / `AssistantBlocks`).
  - In parallel with Phase 7 (theme files) and Phase 9 (join links, poller, API).
  - Phases 7 and 9 both touch `AttndApi.kt` / `ApiDtos.kt` only if 7 needs DTO work. It doesn't: phase 1 decodes the
    theme, so 7 is UI only.
- **Wave 3:**
  - Phase 4 (UI shell; needs 2 + 3a) ∥ Phase 6a (domain; needs 3a + 5a) ∥ Phase 8 (`live/` + `LiveFollow.kt`; needs 3a,
    and 5a for `LiveActivitySettings`).
  - 6a and 8 don't share files. 8 must not touch `MySchedule.kt` beyond reading it.
- **Wave 4:**
  - Phase 3b (schedule / places / map screens, heart button) ∥ Phase 5b (new sections, details, Home).
  - These overlap in `LocationsScreen.kt` / `ScheduleScreen.kt`: 3b owns the lists, 5b the detail panes. Split the
    detail composables into their own files (`LocationDetail.kt`, `ScheduleDetail.kt`) at the start of 5b, or run them
    one after the other.
- **Wave 5:** Phase 5c ∥ Phase 6b ∥ Phase 11 (11 avoids `MapScreen.kt` until 10a is done, or does its map polish last).
- **Wave 6:** Phase 10a, then 10b (both touch `MapScreen` / `MapTab` / `HomeScreen`).

**Critical path:** 2 → 3a → 4 → 5b → 6b → 10a → 10b, roughly 6–8 weeks of agent time if serial; less with the tracks
above.

---

## 6. Risks, and what needs a device

### Risks

1. **Gemini Nano limits.**
   - Input < 4,000 tokens per Google's docs; the beta may differ, so measure with `countTokens` if exposed.
   - AICore enforces a per-app inference quota and busy errors; every model failure must fall back to the router.
   - With iOS's 4,096-token window budget, Android's budget is tighter (no session reuse, the conversation is re-sent
     every tool round).
   - Tool rounds multiply latency (Nano ~1–3 s per call on a Pixel). Cap rounds at 4 and keep the working line honest.
   - Function calling exists only through the alpha `genai-schema`; our JSON protocol avoids it, but quality must be
     measured on a device.
2. **Few Android phones get the assistant** once it is hidden without Gemini Nano (§4.3). The planner, chat and
   onboarding plan card disappear for most attendees. Expected by the owner's rule; the lead should say so.
3. **Live Update promotion.**
   - Android 16 promotes ongoing notifications only if they meet its criteria: ongoing, a title, not colourised, no
     custom views; the user can turn promotion off per app.
   - Posting days ahead on join (the iOS "starts on join" rule) may be shown un-promoted or demoted by the system; check
     on a device.
   - Inexact `setWindow` alarms can be minutes late; Doze can defer further.
4. **Block Store.**
   - Data survives an uninstall / reinstall on the same device only while Play services keeps it.
   - Device-to-device restore needs a Google Account transfer.
   - `setShouldBackupToCloud(false)` mirrors iOS's this-device-only, so a new phone gets a new id, as on iOS. Check the
     current API name.
   - Google now pushes **Restore Credentials** (Credential Manager) for sign-in states; Block Store stays supported and
     fits a non-credential id. Re-check at implementation.
   - Can't be verified without a real device + reinstall; emulators with Play services work for the same-device case.
5. **`X-Attnd-Sections: 2` changes the ETag and returns `home` in `display.tabs`.** Enable it only with 5b (and the 5c
   fallbacks) in the same release. Older Android builds are unaffected (no header).
6. **Migration safety.**
   - My schedule's migration must be idempotent and keep the old hearts / plan keys readable. A rollback build would
     otherwise see empty likes.
   - Moving undo history and conversation from prefs to files needs a read-old-once path.
7. **Fold continuity.**
   - Declaring `configChanges` means resources aren't reloaded on size changes. Safe today (no size qualifiers); a
     future `values-w600dp` would silently not apply. Note it in `CLAUDE.md`.
   - `movableContentOf` with `GoogleMap` inside a custom `Layout` is unusual. Prototype it first in 10a and fall back to
     keeping the map always composed with a zero-size pane.
8. **Shared fixtures diverge further.** iOS and Android ports must stay 1:1. Every re-sync above copies the iOS JSON
   exactly. Where Android must differ (none planned beyond §4), note it in both `CLAUDE.md` files.
9. **Server switch on `debug` builds.** The static key only works on dev; the Production choice can't authenticate
   without Play Integrity. Show the switch only in `dev` builds, or warn.
10. **Live Google photos (API-031) and caching.** `HttpURLConnection` has no cache unless an `HttpResponseCache` is
    installed. Installing one globally would also cache API calls (`HttpClient.kt` relies on "no caching, so 304s reach
    us"). Use a memory-only path for these URLs instead.
11. **ML Kit text recognition** for the flyer chips adds ~4 MB (bundled model) or needs the unbundled Play services
    model. Choose the unbundled one.

### Can't be verified without a device

- Gemini Nano availability, download, quota, tool-loop quality and latency.
- Live Update promotion, chip text, actions and lock-screen look on Android 16+.
- Block Store across reinstall.
- FCM high-priority urgent delivery in Doze.
- Fold / unfold continuity on real hinges (emulators simulate postures but not hinge occlusion timing).
- Tabletop detection.
- Drag and drop feel.
- Compass heading cones.
- Play Integrity on the `dev` server switch.
- App Links verification for dev.attnd.app.
- The Tier 1 / Tier 2 checklist items that need a physical keyboard or mouse.

Phase 10b's checklist should list these as manual rows, like iOS's `IPHONE_DUO_CHECKLIST.md`.

### Web sources checked (Nov 22, 2026)

- Google Play Instant shut down December 2025 (Android Authority, heise; Google's `instantapps` reference carries the
  deprecation): https://androidauthority.com/google-killing-android-instant-apps-3567211, https://heise.de/-10447201
- Adaptive app quality guidelines (tiers, April 2027 foldable requirement, test devices):
  https://developer.android.com/docs/quality-guidelines/large-screen-app-quality,
  https://developer.android.com/blog/posts/google-play-adaptive-quality-standards
- ML Kit Prompt API (input < 4,000 tokens; function calling via `genai-schema` alpha):
  https://developers.google.com/ml-kit/genai/prompt/android/get-started,
  https://developers.google.com/ml-kit/genai/prompt/android/function-calling (search results only; developers.google.com
  isn't reachable from this session)
- Block Store and Restore Credentials: https://developer.android.com/identity/block-store,
  https://developer.android.com/distribute/aep/aep-req-restore-credentials
