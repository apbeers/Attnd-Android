---
kind: plan
summary: The phased plan for bringing Android to iOS parity, with what is done.
read-when: planning Android work that catches up with iOS
owns:
---

# Android ↔ iOS parity plan (Nov 22, 2026)

The owner asked for this: "Bring the Android app all the way up so it works with the same type of architecture as the
iPhone app, and also works on foldables, and every library and dependency is up to date."

This is a plan only; no app code changed with it. Phase 0 (toolchain and dependency upgrades, minSdk 35 → 36) runs
separately. Phases 1–12 below start from its result.

**Rule for everything here (owner, Nov 22, 2026):**
- Where Android can do what iOS does, follow iOS's choice, removals included.
- Where Android can't (the App Clip, for example), leave the feature out. Don't build an Android substitute.

The decisions this rule settles are listed in §4.

Sources read:
- the iOS `CLAUDE.md` and the iOS sources it names (`Attnd/*.swift`, `AttndTests/*.swift`);
- the Android `CLAUDE.md` and `app/src/**`;
- attnd-web: `API_V2.md`, `API_CHANGES.md`, `ROADMAP.md`, `LOG_EVENTS.md`, `docs/specs/*.md`.

**Missing spec:** `ios-my-schedule.md` (cited by the iOS `CLAUDE.md` and attnd-web `ROADMAP.md` as "owner-approved")
isn't in any of the three repos or their git history. Use these instead, in this order:
1. `Attnd-iOS/Attnd/MySchedule.swift` with its header comment;
2. `AttndTests/MyScheduleTests.swift`;
3. the iOS `CLAUDE.md` section "My schedule".

Ask the lead for the file if one exists.

Paths below are relative to each repo:
- **A** = `Attnd-Android/app/src/main/java/com/arcu/attnd/`, **AT** = `Attnd-Android/app/src/test/java/com/arcu/attnd/unit/`;
- **I** = `Attnd-iOS/Attnd/`, **IT** = `Attnd-iOS/AttndTests/`.

---

## 1. Feature-by-feature gap table

**Size:** S < 1 day · M 1–3 days · L 3–6 days · XL > 6 days, for one agent including tests.

### 1.1 Personal data: My schedule

| Feature | iOS | Android today | Gap | Android approach |
|---|---|---|---|---|
| **My schedule** replaces likes and the stored plan (items, places at a time with default 45 min, saved places without a time; reminder per entry; organizer-change fingerprints) | I`MySchedule.swift`, `EventPersonalState` in I`Glance.swift`, I`AppState.swift` § "My schedule", IT`MyScheduleTests.swift` | Hearts: A`domain/Hearts.kt`, A`data/HeartStore.kt`. Separate plan: A`domain/Planner.kt`, A`data/PlanStore.kt`, `DevicePrefs.hearts_`/`plan_` | Android has no My schedule at all | New A`domain/MySchedule.kt`, a 1:1 port of the iOS rules: add / remove / move / setReminder → `MyScheduleChange` with the API-009 metric only when membership changes; rows, sectionRows, upNext, clashes, suggestedTimes, organizerChanges, `apply(plan:replacing:)`, `reconcile`, `mealsCovered`, `placeIds`.<br>New A`data/ScheduleStore.kt` per event in `DevicePrefs`; its hearted sets mirror the entries, so search's Liked list, map filters and the planner keep working.<br>Port all 8 `MyScheduleTests` cases. |
| Migration from hearts + plan, once per event | `MySchedule.migrate`, `AppState.migrateSchedule` | — | Missing | At bundle load: hearted items + the plan's items → item entries, hearted places → saved places, the plan's meal breaks with a food place → timed place entries.<br>Old keys stay readable. No metrics. Log `storage.prefs.migrated`, which is already in `LOG_EVENTS.md`. |
| Heart UI: outline heart adds at once with an Undo toast; filled heart opens a menu (Set a time… / Remind me / Remove); "In my schedule" wording; no "like" wording anywhere | `HeartButton` in I`GlanceViews.swift`, `addToScheduleWithUndo`, `UndoToastOverlay` | Plain heart toggle: `HeartButton` in A`ui/components/Glance.kt`; "Liked" wording | Behaviour and wording differ | Material 3 `IconToggleButton`, then a `DropdownMenu` on the filled state.<br>Undo through a `SnackbarHost` with an action, placed by the Undo toast pane rule in §3.<br>Rename user-facing text the way iOS did: planner reasons "In your schedule" / "Because X is in your schedule" / "Picked by 3 of you" / "Similar to X" (I`Planner.swift` ~l.757). |
| Schedule tab "My Schedule" + "Saved Places" sections, organizer changes on top (Keep / Remove / Find another); Places / Map **My Schedule** chip (places + places of items) | I`ScheduleView.swift`, I`MapView.swift`, `MySchedule.placeIds` | Liked chip on Schedule / Places / Map | Missing | A`ui/screens/ScheduleScreen.kt` sections from `sectionRows`.<br>No Liked chip on Schedule. Places and Map get a "My Schedule" chip. |
| Reminders per entry (5 / 10 / 15 / 30 / 60 min / off, default 15), timed places too, ≤ 40 | `ReminderPlanner.reminders(leadMinutes:places:)` in I`LiveFollowLogic.swift` | One fixed rule: `LiveFollow.reminders` in A`domain/LiveFollow.kt`; `PlanStore.reminders` on/off | Per-entry lead time and place reminders missing | Port `ReminderPlanner` into `LiveFollow.kt` or a new `Reminders.kt`.<br>`LiveUpdateController` schedules from the entries. Place reminder texts follow iOS: "Taco Row in 15 min · 3 min walk", "In your schedule · 7:00 PM". |
| Share my schedule (API-015 `/p/` link of My schedule's items, QR) | `AssistantController.shareLink("schedule")`, I`Components/ShareCard.swift` | Plan share only: A`domain/PlanShare.kt`, `QrImage` | Small | Reuse `PlanShare.planLink` with the schedule's item ids; the in-house QR (A`domain/QrCode.kt`) stays. |

### 1.2 Navigation, Home and server-driven screens

| Feature | iOS | Android today | Gap | Android approach |
|---|---|---|---|---|
| **Tab layout**: the event's own tabs (`display.tabs`) with **Home always first and the default**, ≤ 5 tabs. Over 5: drop Flyer first, then Places when the Map is there, then the last tab that isn't Updates. No My plan or Explore tab. "Places" title; screenshot mode keeps the old tabs and "Locations". | I`TabLayout.swift`, IT`TabLayoutTests.swift` (11 cases) | My plan + Explore (Map \| Schedule \| Places): `EventTabModel` in A`domain/PlanTab.kt`, A`ui/AttndApp.kt`, `DevicePrefs.exploreView` | Different model | Port `TabLayout` into A`domain/TabLayout.kt` with the iOS tests. Delete Explore, `exploreView` and the My plan tab.<br>`NavigationSuiteScaffold` keeps drawing the bar or rail.<br>`legacy` screenshot tabs stay. |
| Options placement: on one tab's root only (Home's header row, else Updates, else the first tab); never on pushed details | `TabLayout.optionsTab`, `optionsToolbarItem(for:)` in I`ContentView.swift` | Options action in `EventTopBar` on every tab: A`ui/screens/SearchScreen.kt`, A`ui/AttndApp.kt` | Differs | Gear only on `optionsTab`'s root. On Home it's in the header section (Home has no top app bar, as on iOS). Options opens as a full-height `ModalBottomSheet` or full screen. |
| **Home tab** (API-024 `home` screen: header, urgent, update_banner, countdown, my_schedule, whats_on, map, places, updates, faq, getting_there, about, links, flyer, website) | I`ScreenLayoutViews.swift` (`HomeTab`), I`ScreenLayout.swift` | — | Missing | New A`ui/screens/HomeScreen.kt`: a `LazyColumn` of sections drawn by the component renderer (next row). |
| **Server-driven screens**: send `X-Attnd-Sections: 2`; per screen, ordered sections from the closed catalogue; overrides by `category:` / `tag:`; closed `when` conditions; facts; built-in defaults = today's screens; drop unknowns; ≤ 24 sections, one of each type; screenshot mode always built-in | I`ScreenLayout.swift` (`LayoutScreen`, `SectionCatalogue` v2, `ScreenLayout.resolve`, `ScreenFacts`, `TabListLayout`, `UpdatesLayout`, `OnboardingLayout`, `LiveActivitySettings`), IT`ScreenLayoutTests.swift` (37 cases, the same as attnd-web `events/tests_layout.py`) | Not sent, not decoded (A`data/api/AttndApi.kt` `bundle()` sends `If-None-Match` + `X-Device-Id` only) | Missing (API-024 and API-027 unticked for Android) | Port to A`domain/ScreenLayout.kt` with all 37 test cases.<br>Keep the raw `layout` as a `JsonElement` in `BundleDto`, then map it in `ApiMapper`.<br>Header `X-Attnd-Sections: 2`. The ETag changes (`-s2`), so the first fetch after the update is a 200.<br>Draw from it: item / place detail, event info, Options' event rows, map overlay (on/off), Home, `schedule_tab`, `places_tab`, `updates_tab`, `onboarding`. |
| **One component catalogue**: chat blocks + layout sections as one `Component` type; one renderer; aliases `plan_today` / `liked` → `my_schedule` | I`Component.swift`, IT`ComponentTests.swift`, `ComponentView` in I`AssistantBlockView.swift`, `ScreenComponentView` | Chat blocks only: A`domain/AssistantBlocks.kt`, A`ui/assistant/AssistantBlocksUi.kt` (one composable per block) | Layout sections and the shared renderer missing | A`domain/Component.kt` (port + tests). `AssistantBlock.Component(component)` for screen types in chat.<br>`ComponentView(component, surface)` in A`ui/components/ComponentView.kt` dispatches to the existing block composables and the new section composables.<br>The Home look is the reference style. |
| **API-018 context** on detail screens: performers, item facts (price / ages / accessibility), links; place hours, facts, menu, links; event FAQ, amenities with their place, text sections | I`ContextViews.swift`, `EventContext` / `LocationContext` / `ScheduleItemContext` in I`Models.swift`, IT`ContextDecodingTests.swift` | Not decoded (A`data/api/ApiDtos.kt` has no `context`) | Missing (API-018 unticked) | Lenient DTOs (every field nullable; lossy lists; https-only links; unknown amenity kind → `other`; empty → null). Port the 7 `ContextDecodingTests` cases.<br>Draw as layout sections (`performers`, `good_to_know`, `menu`, `hours`, `links`, `faq`, `amenities`…).<br>Feed `AssistantModel.retrieve` and the search weights: performers like tags, bios like descriptions. |
| **API-030 Apple Music**: "Listen on Apple Music" on performer rows (https `music.apple.com` or a subdomain only) | `ListenOnAppleMusicButton` | — | Missing | **Show it** on Android. An https link opens the Apple Music app if installed, else the browser. Use `Intent.ACTION_VIEW` + `CATEGORY_BROWSABLE`, the same as the Website button (`WebLinks.httpsUrl` + a host check). |
| **API-022 / API-031 photo credit**: `image_credit`, `image_attribution_url`; live Google photos (`/img/places/<id>/`) never prefetched or written to the disk cache; credit over the hero's corner, authors linked once the JSON loads | `PhotoCreditLine`, `PhotoAttribution`, `MediaCache.isLivePlacePhoto`, `ImageStore.data(for:)` in I`AppState.swift` | Not decoded. A`domain/ImageCachePlan.kt` would prefetch every URL, which Google's terms forbid for these | Missing | Decode both keys.<br>`ImageCachePlan.referencedUrls` skips live place photos (path `/img/places/<id>/` on our host).<br>`ImageLoader` loads them memory-only, honouring `max-age` through `HttpURLConnection`'s cache (an `HttpResponseCache` for that path only, or our own 1 h memory TTL).<br>Credit line on the place detail hero. |

### 1.3 The assistant (My plan)

| Feature | iOS | Android today | Gap | Android approach |
|---|---|---|---|---|
| **My plan = one continuous chat**: Return sends (no live results); right bubble; a working line ("Searching…", "Adding Taco Row…") that becomes a done line; components inline; follow-up chips; proposal card (Apply per option / Cancel), then an Undo card; history ≤ 40 turns per event; "Your Day" (`my_day`) before anything is asked | `PlanChatView` in I`AssistantView.swift`, I`AssistantController.swift`, `ChatTranscript` in I`AssistantFlow.swift` | A`ui/assistant/PlanTab.kt` (`MyPlanTab`, dock, answer card with the last turn only, live search while typing); `AssistantTranscript` unused | Different UI model | New A`ui/assistant/PlanChat.kt`: a full-screen destination opened from a floating **My plan** FAB (only with the model).<br>`LazyColumn` with `reverseLayout`-style bottom anchoring; composer + chips in `Scaffold(bottomBar)` with `imePadding`.<br>Retire `MyPlanTab`, the dock and the answer card. Port `ChatTranscript`. |
| **Conversation memory**: "it" / "them" / "the second one" / "option 3" / "the taco place" / "there" | I`ConversationContext.swift`, IT`ConversationContextTests.swift` (11) | — | Missing | Port to A`domain/ConversationContext.kt`. Store it with `AssistantConversation` as `{"turns":[…],"memory":{…}}`, still reading the old array. |
| **Router My schedule grammar**: add / put / save / book; remove / drop; move; remind me; what's on my schedule; show on map; directions; find; clash question with Replace / Keep both chips; app settings (location, leave event, switch server; always a confirm chip) | `AssistantRouter.scheduleCommand` in I`AssistantRouter.swift`, IT`AssistantRouterTests.swift` | A`domain/AssistantRouter.kt` (29 rules, `like` / `unlike`) | Divergent | Port the iOS rules and actions `schedule_add` / `_remove` / `_move` / `_reminder` and the read `my_schedule` into A`domain/AssistantActions.kt`.<br>Re-sync A`AT/AssistantRouterTest.kt` to the iOS JSON, including the divergences the iOS `CLAUDE.md` lists under Running Tests. |
| **Model path: tools, token budget, components over text, no streaming**: one session per conversation; `TokenBudget` (4096 window, 1300 instructions, 600 reply, chars ÷ 3.5) trims the oldest turns → items → facts; tools find / event_info / my_schedule / now_next / add / remove / move / set_reminder / plan_day / show; the model writes only the answer text (`AssistantModel.assemble`, `answerText`, `namedEntities`); any failure → the router | I`EventAssistant.swift`, I`AssistantModel.swift` (`TokenBudget`, `BudgetedPrompt`, `assemble`) | A`data/OnDeviceAssistant.kt`: stateless `generateContent` / `generateContentStream`, block-JSON replies parsed by `AssistantModel.parse`, streamed | No tools, no budget; streams block JSON | ML Kit's Prompt API has function calling, but only through the **alpha** `genai-schema` artifact (Google's page cites `genai-prompt:1.0.0-beta5` + `genai-schema:1.0.0-alpha2`).<br>**Recommendation:** our own JSON tool protocol on plain `generateContent`. The model answers `{"tool":"find","args":{…}}` or `{"answer":"…","show":[…]}`; up to 4 tool rounds; the conversation is re-sent within the budget each round (no server-side session). It's deterministic and unit-testable.<br>Port `TokenBudget` with Gemini Nano's numbers: input < 4,000 tokens per Google's docs; verify on the current beta and use `countTokens` if exposed.<br>Tool writes go through `ActionRegistry.check` → `ActionDispatcher`, as on iOS.<br>No streaming: show the working line, then the whole answer. |
| **Sequences** ("music, food, then more music") → one proposal | `PlanProposals.sequenceSteps` / `sequence`, `SwapCommand` in I`PlanProposal.swift`, IT`PlanProposalTests.swift` | A`domain/PlanTab.kt` (`PlanProposals`, `ProposalReply`, `PreviewRows`) | Sequences, swap command and the iOS case changes missing | Port the additions; re-sync A`AT/PlanTabTest.kt` to `PlanProposalTests` ("more bbq"). Port `PlanDockTests` (`addToPlan` / `planAround` / `summaryLine`). |
| **Assistant only with the on-device model**: no model → no My plan button, planner, assistant, onboarding plan card or "Ask about this"; the plain search FAB + search sheet instead | `AppState.hasAssistant` / `modelReady`, `refreshOnDeviceModel()` | Planner and router-only tab on every phone (`PlanTabFlow.withoutModel`) | Android shows more than iOS | Follow iOS: `PlanUiState.available = model AVAILABLE && !screenshot`, re-checked on every resume.<br>Without it: `SearchFab` opens a search sheet (A`ui/screens/SearchScreen.kt` grows into iOS's `EventSearchSheet`; a question with no match searches its keywords).<br>Download handling: see §4.2. |
| API-021 `plan_suggestions` | Not built on iOS either (no reference in I`*.swift`) | — | Neither app | Optional (phase 12). |

### 1.4 Look, status and banners

| Feature | iOS | Android today | Gap | Android approach |
|---|---|---|---|---|
| **API-023 themes**: `event.theme` light/dark × primary / secondary / tertiary, preferred over `accent_color`; screenshot mode keeps the brand purple; the Live Activity uses the theme | I`ThemeColors.swift` (`ThemePalette`), `LiveThemeMapping` in I`LiveFollowLogic.swift` | `accent_color` → `primary` only (A`ui/theme/Theme.kt`, A`ui/theme/Color.kt`) | Missing (API-023 unticked) | Lenient decode (bad hex or a missing role/mode → derive or ignore).<br>`AttndTheme(theme)` builds `expressiveLightColorScheme()` / `darkColorScheme()` with `primary` = primary, `secondaryContainer` / soft surfaces = secondary, `tertiary` = tertiary (progress, badges). Send each colour's matching `on*` as given; the server guarantees contrast.<br>The Live Update's `ProgressStyle` segment colour comes from the light primary. |
| **Status pills and banners swipe to dismiss**: up 1:1, down rubber-bands ≤ 24 dp, released past 30 % or flung up → slides off; Reduce Motion: shorter slide, no spring; dismissed for the session; a new refresh problem shows again; Options → Status keeps the info. "Offline · Updated 3:41 PM · everything still works" / "Can't update · …". No **Demo** pill (iOS removed it, Nov 21). | `SwipeDismissRule`, `eventStatusBanners()` in I`ContentView.swift`, `EventStatusBadgeKind`, `AppState.dismissedStatusBadges` | `EventStatusPills` (Demo + Ended), `OfflineNotice` row, `UpdateBanner` (dismissible by button) | No swipe; still shows Demo | Pure `SwipeDismissRule` in domain (with its tests) plus `Modifier.swipeUpToDismiss` (`anchoredDraggable` / `draggable` + `Animatable`).<br>Honour `Settings.Global.ANIMATOR_DURATION_SCALE == 0` as Reduce Motion.<br>Remove the Demo pill. Add an Options "Status" row. |
| **In-app banner for organizer updates that arrive while the app is open** (~6 s, urgent 10 s; tap → Updates at it; system banner suppressed, Notification Center keeps it) | `InAppBannerOverlay` | Always a system notification (A`push/PushNotifications.kt`); `AttndMessagingService` knows `isForeground` | Missing | While started (`AndroidLogSink.isForeground`), post the notification silently (`setSilent(true)`, low-importance channel or no heads-up) so the shade keeps it. Emit the update to a `SharedFlow` that the shell shows as a top banner. Log `ui.banner`. |
| "Update available" banner (API-003) | `AppState.dismissedUpdateVersion` | A`ui/screens/UpdateScreen.kt`, `DevicePrefs.dismissedUpdateVersion` | Parity | Keep. Make it swipe-dismissable like the other banners. |
| Urgent card on Home: compact, swipes away sideways with Undo; stays in Updates | `dismissUrgentWithUndo` | Urgent banner (`DevicePrefs.dismissedUrgent`, one id) | iOS keeps a set of dismissed ids | Store a set, add the swipe and Undo. |

### 1.5 Options, device and network

| Feature | iOS | Android today | Gap | Android approach |
|---|---|---|---|---|
| **Options → Permissions**: Location and Notifications with the system's status. Allowed → Attnd's switch; never asked → the switch asks; denied → Open Settings. Refreshed on resume. On every new join, what the system already allows is turned on. | I`SettingsView.swift`, `AppState.applySystemPermissionsOnJoin` | Toggles "Push notifications" and "Show my location" (A`ui/screens/OptionsScreen.kt`); `PermissionLog` | No status or denied handling | `PermissionsSection` with `ContextCompat.checkSelfPermission` + `shouldShowRequestPermissionRationale`. Remember "asked once" to tell never-asked from denied. Open Settings with `ACTION_APPLICATION_DETAILS_SETTINGS` / `ACTION_APP_NOTIFICATION_SETTINGS`. Refresh in a `LifecycleResumeEffect`. |
| **Follow on Lock Screen default on**; Options "Start now" | `AppState.followsOnLockScreen` | Default on only once there are hearts or a plan (`PlanStore.follows`) | Differs | Default on. |
| **Test server switch** (TestFlight / Xcode installs): Production / Dev; applies at the next launch; switching leaves the event | `ServerSwitch` in I`APIClient.swift`, `AppState.switchServer`, `lifecycle.server_switch` | `BuildConfig.ATTND_SERVER` fixed per build | Missing | In `BuildConfig.DEV` builds (`debug`, `dev`) only. Pref read at process start; leave sent to the old server; drop its JWT.<br>A `debug` build's static key only works on dev, so the Production choice needs Play Integrity (dev build type) — see Risks. |
| **Device id survives reinstall** (owner: Block Store) | `DeviceIdentity.resolve` in I`Helpers.swift` (UserDefaults → Keychain this-device-only → new UUID), BusinessLogicTests cases | `DevicePrefs.deviceId` (SharedPreferences, in Auto Backup) | Lost on reinstall unless a backup restore happens | `com.google.android.gms:play-services-auth-blockstore` (first-party).<br>Pure `DeviceIdentity.resolve(prefs, blockStore, make)` in domain, with the iOS test cases.<br>At startup: prefs, else Block Store's `retrieveBytes`, else a new UUID; fill whichever store lacks it.<br>`StoreBytesData.setShouldBackupToCloud(false)` to match iOS's "this device only"; check the setter name on the current release.<br>Resolve before the first API call (`AttndApplication`, async with a short timeout, then prefs). |
| **Network tidy-ups**: `app-status/` once per launch, then at most hourly on foreground; `POST devices/` only when the token, opt-in, event or Live Activity token changed since the last accepted registration (or it failed); foreground / poll refreshes skip within 15 s of a successful fetch (pushes and pull-to-refresh always go); 15 s poll after a failed refresh | I`CLAUDE.md` → Logging "Network tidy-ups", `LiveRefreshPolicy` in I`Helpers.swift` | `appStatus` at every start (A`data/EventRepository.kt` l.126); `registerDevice` at launch + `needsDeviceRegistration`; `LiveUpdates.pollIntervalMs` 60 s / 5 min | Partly | Extend A`domain/LiveUpdates.kt` (pure + tests): `shouldCheckAppStatus(last)`, `shouldRegister(lastAccepted, current)`, `shouldRefresh(source, lastSuccess)`, and a 15 s retry interval. |
| **Offline queue**: `POST leave/` (pending leaves, retried at launch and after a refresh), join retried after the next successful refresh, devices pending | `pref.pendingLeaves`, `AppState.retryPendingServerWork` | `leave()` is fire-and-forget (A`data/EventRepository.kt` l.209) | Leaves are lost offline | `DevicePrefs.pendingLeaves` (set of event ids) and `retryPendingServerWork()` after each successful refresh and at launch. |
| **API-025 free limit** (`409 event_full_free` → show the server's message, back to launch, no retry) | Not built on iOS either | Generic join error (`describeJoinError`) | Neither app | Optional (phase 12). It's tiny; recommended even though iOS lacks it. |
| **API-026 preview phones**: `?preview=<token>` kept from join links / QR, sent once as `preview_token` with `join/`; `preview: true` → `GET changes/?since=` long-poll while resumed (`changed` → refetch, `retry_after`, errors 15 s); `jitter_ms` from `content_updated` (0…jitter, 0 = at once, missing = 0–10 s) | `PreviewPoll`, `DeepLink.previewToken`, `ContentUpdatePolicy.jitter` | Not built; `LiveUpdates.pushJitter` fixed 0–10 s | Missing (API-026 unticked) | A`domain/JoinLinks.kt` keeps the `preview` query. `JoinRequest.previewToken` (never logged; add it to `Redact`). `DevicePrefs.previewEventId`.<br>`PreviewPoller` on `repository` scope, started / stopped by `MainActivity` `onStart` / `onStop` (a `HttpURLConnection` read timeout > 25 s).<br>`jitter_ms` from FCM data. |
| App Links for dev.attnd.app | `applinks:dev.attnd.app` | The `debug` and `dev` builds' own manifests add `dev.attnd.app` (`/join/`, `/p/`, `autoVerify`; dev serves `assetlinks.json` for `com.arcu.attnd`); `JoinLinks.parseJoinCode` reads both hosts | Done (non-release builds) | Release builds keep attnd.app only (production events never link to dev). |

### 1.6 Live Update (iOS Live Activity)

| Feature | iOS | Android today | Gap | Android approach |
|---|---|---|---|---|
| **Live Activity → Live Update parity** | `LiveActivityPlanner` in I`LiveFollowLogic.swift`, IT`LiveFollowTests.swift` (26), I`LiveFollowController.swift`, `ContentState` in I`LiveActivityModel.swift` | A`domain/LiveFollow.kt` (`LiveSource` plan / hearts / event, `walkMinutesToNext` from the current item **or the user**), A`live/*`, A`AT/LiveFollowTest.kt` (9) | Rules have diverged | Port `LiveActivityPlanner` (see the next three rows) and re-sync the tests to the iOS 26 cases (the same fixture). |
| What it follows | `followDay` with My schedule's timed places (`FollowPlace`), plan > My schedule > the day's items | Plan, else hearts, else the event's items | No timed places; no My schedule | Follow iOS: `followDay`, honouring `bundle.live_activity.follows` (`my_schedule` / `everything` / `location`), `buttons` (`skip`, `map`; `add` accepted, not drawn) and `stale_text`. |
| Now / Next always filled | Now = My schedule's running entry, else what's on at the event ("At the event", `now_source`); Next / after likewise; "Free until 3:00 · Next: X at Y"; "Gates open 10:00 · First: X" | Current / next / after from the followed items only | Fallbacks missing | Follow iOS. |
| User position | **No direction, distance or walk from the user's position** (batch 7); walk only from Now's place | Uses the user's last location | Differs | Drop the user-position input to the Live Update's content. Reminders keep "walk from the last position" (iOS does). |
| **Starts on join** while the app is in the foreground, even days ahead; header hint "Tap ♥ on anything and it shows here" until something is in My schedule; countdowns > 1 h as "2 hr, 5 min" / "2 days" | `decision`, `LiveActivityPlanner.emptyHint` | Window: 2 h before the first item → 30 min after the last | Differs | Post the Live Update on join when foreground (needs `POST_NOTIFICATIONS`). Before the window: a relative countdown text in place of the chronometer (`setWhen` countdown only within the last hour). See Risks: promotion criteria. |
| Buttons | Skip (next) + Map; Dismiss for urgent; **no Heart / Add button** (removed Nov 21) | Heart / Unheart, Skip next, Show on map | Extra action | Remove Heart. The API-009 counting path from the Live Update goes too. |
| Theme | `LiveThemeMapping` | Brand purple | Missing | Light primary for segments. Urgent stays red-ish (`BigTextStyle`). |
| Running late / leave now | `LiveAssist.runningLate` via position samples only while a screen tracks the location | Live Update title "Leave now for X" from the last position | Differs | Keep `LiveAssist` in the app's live hints. The Live Update gets `leave_by` only from foreground samples ≤ 30 min old, like iOS's content. |

### 1.7 Logging, performance, onboarding, search, map

| Feature | iOS | Android today | Gap | Android approach |
|---|---|---|---|---|
| **Main thread / performance rules**: decode and IO off main; derived state computed off the main thread and assigned in one go; search index built off main; `MainThreadWatchdog` logs `perf.hang` (> 100 ms) in Debug/Dev builds; signposts `bundle_apply`, `bundle_save`, `search_index`; personal state written ~0.6 s after the last change; no per-frame animations | I`CLAUDE.md` → "Main thread", "Hitch audit", "Profiling fixes"; I`AppLog.swift` | Repository IO on `Dispatchers.IO`. `EventViewModel.uiState` is a big `combine` on the VM scope, i.e. **Main** (A`ui/EventViewModel.kt` l.281). Prefs writes per tap (`prefs.edit`, apply = async disk, fine). No hang detector. | Partly | `uiState` derivation `.flowOn(Dispatchers.Default)` (the work is pure).<br>The search index and planner run on `Default` (`perf_planner_ms` stays).<br>Hang detector: a `Handler(Looper.getMainLooper())` ping thread at 50 ms → `perf.hang` with `ms`, in `BuildConfig.DEV` only. Optionally `androidx.metrics:metrics-performance` (JankStats, AndroidX) for `perf.frame_drops`.<br>Trace sections `bundle_apply` / `bundle_save` / `search_index`.<br>Baseline Profile (`androidx.profileinstaller`; the generator is a separate module) — optional, AndroidX. |
| **Logging events**: all in attnd-web `LOG_EVENTS.md`, missing from Android's list | I`AppLog.swift` call sites (iOS emits `perf.hang`, `lifecycle.server_switch`, `live.reminder.scheduled`, …) | A`domain/LogEvents.kt` lacks: `perf.hang`, `perf.frame_drops`, `lifecycle.server_switch`, `live.reminder.scheduled`, `net.app_status`, `search.open`, `ui.banner`, `map.fit`, `map.pin.selected`, `map.route.shown`, `map.tiles.error`, `location.fix`, `storage.prefs.migrated`, `storage.images.pruned`, `planner.changed`, `logging.ring.trimmed` | Missing names (all already in `LOG_EVENTS.md`) | Add the constants and emit them with the features above. New schedule / assistant events need a `LOG_EVENTS.md` row first (attnd-web). |
| **Debug builds never upload** (local Xcode); Dev (TestFlight) builds always | `LogPolicy.isDevBuild` = `DEV` condition | `debug` and `dev` both `DEV = true` → both upload | Differs | Follow iOS: a new `BuildConfig.UPLOAD_LOGS` (true for `dev`, false for `debug`). Local debug builds keep logcat, the ring buffer and the viewer. |
| Onboarding: catalogue-2 `onboarding` screen (`intro`, `welcome` title/text/https image, `location`, `notifications`, `lock_screen`, `plan` only with the model) | `OnboardingLayout` in I`ScreenLayout.swift`, I`OnboardingView.swift` | A`ui/screens/OnboardingScreen.kt` fixed cards | Missing | Draw from the layout; add the `lock_screen` and `welcome` cards. |
| Search sheet (without the model); a question with no match searches its keywords | I`EventSearchView.swift` | Search via the bar overlay (`AssistantBarOverlay`) | UI differs | See the assistant row in §1.3. Rules stay in A`domain/EventSearch.kt` (shared tests). |
| Places rows "3 events ⌄" disclosure (`PlaceEvents`); place detail walk map (`PlaceWalkMap`, > 20 m, ≤ 8 km) | I`DisplayLogic.swift`, I`LocationsView.swift` | Location rows have Now/Next only; walk route on the Map card only | Missing | Port `PlaceEvents` and `PlaceWalkMap` with the `DisplayLogicTests` cases. Lite-mode `GoogleMap` (like `MiniMap`). |
| Map polish (batch 7): cluster only overlapping pins (< 24 dp apart); location button cycles off → follow → follow with heading; route pulse; heading cone on the user dot; category chip refits the camera (`MapRegionMath.filterRegion`) | I`MapView.swift`, I`DisplayLogic.swift` (`MapClustering.overlapping`) | maps-compose-utils `Clustering` (default distance algorithm); recenter button | Partly | A `ClusterManager` algorithm with a 24 dp radius (`NonHierarchicalViewBasedAlgorithm` or a custom `ScreenBasedAlgorithm`).<br>The follow modes use `CameraPositionState` + `HeadingSource`.<br>Refit on chip change. The pulse stays optional (Reduce Motion off). |

### 1.8 Removed on iOS, so they go on Android too (§4)

These need code removed on Android:
- the home-screen widget (A`widget/`);
- AppFunctions and dynamic shortcuts (A`assistant/`);
- Add to calendar (A`domain/CalendarEntries.kt`, `AssistantIntents`);
- the venue geofence (A`live/VenueGeofence.kt`);
- "Ask about this" (`EventActions.onAskAbout`);
- the Demo pill;
- the Live Update Heart action;
- Explore + My plan tabs;
- `AssistantTranscript` (replaced by `ChatTranscript`).

Weather was never built.

### 1.9 Tracker (attnd-web `API_CHANGES.md`) entries without an Android ✅

| Entry | Android column today | Plan |
|---|---|---|
| API-001, 003, 004, 005 | ✅ dev · ⬜ prod | Ticked at the next production release, not a code task |
| API-013 | ⬜ (but built: commits `56c461f`, `1b7d413`) | **Tick now** (docs-only, attnd-web) in phase 1's tracker commit |
| API-014 | ⬜ (built: `PerfRecorder`, `PerfMetrics.kt`) | Tick with API-013 |
| API-017 | ⬜ later (parked) | Nothing (parked) |
| API-018 context | ⬜ later | Phases 1 (decode) + 5 (screens) + 6 (assistant) |
| API-019 | n/a (no App Clip) | Never send `app_clip` |
| API-021 plan_suggestions | ⬜ | Phase 12 (optional; iOS hasn't done it) |
| API-022 image_credit | ⬜ | Phases 1 + 5 |
| API-023 theme | ✅ | Phase 7 (`domain/Theme.kt`, `AttndTheme`) |
| API-024 layouts | ⬜ later | Phase 5 |
| API-025 free limit | ⬜ | Phase 12 (optional; iOS hasn't done it) |
| API-026 preview / jitter | ✅ | Phase 9 (`domain/PreviewPhone.kt`, `data/PreviewPoller.kt`; `jitter_ms` in phase 1) |
| API-027 catalogue 2 + `live_activity` | ✅ done | Phases 5c + 8 |
| API-030 Apple Music | ⬜ paused | Phases 1 + 5 |
| API-031 Google photo credit | ⬜ paused | Phases 1 + 5 |

---

## 2. Architecture mapping

### 2.1 Layers

| iOS | Android (target) |
|---|---|
| `AppState` (`@MainActor @Observable`, ~2,350 lines): event, bundle, display, tabs, device, prefs, joins, push, hearts / My schedule, urgent, follow, preview, usage | **Split the 1,260-line `EventViewModel`** (phase 2) into: `EventRepository` (already: bundle, sync, joins, devices, cache) + feature controllers in `AppGraph` (application scope, so services, receivers and the Live Update use them without a VM): `ScheduleController` (My schedule + Undo), `PreviewPoller`, `PermissionsState`; and UI-scoped holders the VM owns: `NavigationState` (tabs, pushed details, map focus), the existing `AssistantController`. `EventViewModel` becomes a thin `combine` of their `StateFlow`s into `AppUiState`, computed on `Dispatchers.Default`. One controller per file, so later phases touch different files. |
| `AssistantController` (turns, proposals, chat, executor) | A`ui/assistant/AssistantController.kt` stays: it gains the chat transcript, stage, tool loop and memory; it loses the dock / answer-card state |
| `PlanStore` (plan per event, undo stack in files) | A`data/PlanStore.kt` stays. The undo history and conversation move from `DevicePrefs` strings to files in `filesDir/assistant/` (iOS moved them off UserDefaults on Nov 22; large prefs strings are read on every prefs load) |
| `EventPersonalState` (`pref.event.<id>` JSON, written ~0.6 s after the last change) | One per-event JSON in `DevicePrefs` (`personal_<id>`: schedule entries, updates seen, dismissed banner / urgent ids, follow, skipped) through a debounced writer; old keys read once (migration) |
| actors `EventStore` / `ImageStore` | `EventRepository` file cache + `ImageDiskCache` (already off main) |
| SwiftUI views per screen; `ComponentView` the one renderer | Composables per screen; `ComponentView(component, surface)` the one renderer; screens receive state slices + callbacks (the existing rule) |
| `NavigationStack` paths (`searchPath`, `mapNavigation.path`, `pagePath`) | Per-tab back stacks as `SnapshotStateList<Entry>` held in `NavigationState` (saveable) — or Navigation 3 (`androidx.navigation3`, AndroidX) if phase 0 brings a stable release; decide in phase 4 by what phase 0 shipped (phase 4: kept in `NavState`, no Navigation 3). `BackHandler` / predictive back pops. |
| `fullScreenCover` (My plan chat), sheets (Options, search) | Full-screen destination for the chat; `ModalBottomSheet` for search and Options |
| `ReservedRegionAvoiding`, `ArrangementView` | `currentWindowAdaptiveInfoV2().windowPosture` hinge bounds + `FoldAwareSplit` (exists) (§3) |
| `MetricKitReporter` | `ExitReporter` (exists, `ApplicationExitInfo`) |
| `os.Logger` + `OSSignposter` | `AppLog` + `AndroidLogSink` + `android.os.Trace` (exist) |

### 2.2 Pure domain: port 1:1 with the same test cases

The rule stays: `domain/` is pure Kotlin with JVM tests and no Android imports. iOS ports Android's domain files 1:1
already; for the new work the direction flips.

**Already shared (same fixture, same cases):**

| Android test | iOS test | State |
|---|---|---|
| `EventSearchTest` | `EventSearchTests` | Shared |
| `RelativeTimeTest`, `GeoTest`, `WalkingTest`, `GlanceTest`, `HeartsTest` (+ `GlanceFixture`) | `GlanceTests` | Shared |
| `PlannerTest`, `PlanRequestTest` (+ `PlannerFixture`) | `PlannerTests`, `PlanRequestTests` | **Diverged** on reason wording ("In your schedule", "Picked by", "Similar to"): re-sync in phase 3a |
| `AssistantBlocksTest`, `PlanEditingTest`, `AssistantExtrasTest` (+ `AssistantFixture`) | same names | Shared; re-check after phase 6a (calendar removed: iOS lists `add_to_calendar` in `neverAvailable` and drops the `calendar` block) |
| `AssistantRouterTest` | `AssistantRouterTests` | Shared (re-synced in 6a) |
| `AssistantFlowTest` | `AssistantFlowTests` | Shared (re-synced in 6a; widget cases Android-only; `ChatTranscript`, `doneLine`, `looksForeign` in `ConversationContextTest`) |
| `PlanProposalTest` (+ `PlanTabTest` tabs) | `PlanProposalTests` | Shared (re-synced in 6a) |
| `LiveFollowTest` (9) | `LiveFollowTests` (26) | **Diverged**: re-sync in phase 8 |
| `LoggingTest`, `LogRedactionTest`, `DiagnosticsUploadTest` | `LoggingTests` | Shared spec; keep |
| `ScheduleGroupingTest`, `LocationGroupingTest`, `DisplayConfigTest` | `DisplayLogicTests` (35) | Partly; port the missing cases (`PlaceEvents`, `PlaceWalkMap`, map clustering overlap, `filterRegion`) in phase 5b |
| `SupportInfoTest`, `JoinLinksTest`, `LiveUpdatesTest` | `BusinessLogicTests` | Partly; port `DeviceIdentity`, `LiveRefreshPolicy` / `ContentUpdatePolicy` (jitter), preview token cases in phases 1 / 9 |
| `ApiMapperTest` | `ModelDecodingTests` (44) | Partly; port the lenient-decoding cases for theme, context, image credit, Apple Music, `live_activity`, `layout` in phase 1 |

**Android-only tests:** `QrCodeTest`, `ImageCachePlanTest`, `ScreenshotRequestTest`, `UsageReportingTest`,
`AttndApiClientTest`, `EventTimeTest`. Keep them.

**iOS-only, to port (new Kotlin file → test):**

| iOS source (I) | Android file (A`domain/`) | Tests (IT → AT) | Phase |
|---|---|---|---|
| `MySchedule.swift` | `MySchedule.kt` | `MyScheduleTests` → `MyScheduleTest` | 3a |
| `TabLayout.swift` | `TabLayout.kt` (+ `MapNavigation`) | `TabLayoutTests` → `TabLayoutTest` | 3a (pure) / 4 (UI) |
| `ScreenLayout.swift` (+ `DetailColumns`, `HomeColumns`, `HomeColumnWidths`, `TabletopSplit`, `AboutText`, `TabListLayout`, `UpdatesLayout`, `OnboardingLayout`, `LiveActivitySettings`, `FoldRules`) | `ScreenLayout.kt` (+ `FoldRules.kt`) | `ScreenLayoutTests` → `ScreenLayoutTest` (37; also mirrors attnd-web `events/tests_layout.py`) | 5a |
| `Component.swift` | `Component.kt` | `ComponentTests` → `ComponentTest` | 5a |
| `ConversationContext.swift` | `ConversationContext.kt` | `ConversationContextTests` → `ConversationContextTest` | 6a |
| `PlanDock.swift` | into `PlanTab.kt` → rename to `PlanProposal.kt` | `PlanDockTests` → `PlanDockTest` | 6a |
| `DuoFeatures.swift` (`TimeTravel`, `LinkedPanes`, `StageCompare`, `TabletopGlance`, `FlyerPlaces`, `DragPayload`, `UndoToastPane`) | `FoldFeatures.kt` | `DuoFeaturesTests` → `FoldFeaturesTest` | 10 |
| `Models.swift` context / theme decoding | `data/api/ApiDtos.kt` + `ApiMapper.kt` | `ContextDecodingTests` → `ContextDecodingTest` | 1 |
| `Helpers.swift` `DeviceIdentity`, `LiveRefreshPolicy`, `ContentUpdatePolicy`, `LastUpdatedText`, `MediaCache.isLivePlacePhoto` | `DeviceIdentity.kt`, `LiveUpdates.kt`, `ImageCachePlan.kt` | from `BusinessLogicTests` | 1 |
| `ThemeColors.swift` `ThemePalette` (pure part) + `LiveThemeMapping` | `Theme.kt` (domain) | from `ComponentTests` (API-023 decoding) / `LiveFollowTests` | 7 |
| `AssistantModel.swift` `TokenBudget`, `assemble`, `answerText`, `namedEntities` | `AssistantModel.kt` | the matching `AssistantFlowTests` / `ConversationContextTests` cases | 6a |
| `LiveFollowLogic.swift` `LiveActivityPlanner`, `ReminderPlanner`, `FollowPromptText` (skip: iOS-only "tap to follow") | `LiveFollow.kt` | `LiveFollowTests` | 8 |
| `SwipeDismissRule` | `Banners.kt` | the iOS cases | 4 |

**Not ported (iOS-only):**
- `AssistantJSON.swift`: kotlinx.serialization covers it.
- `AssistantSearch.swift`: it is itself a port of Android's search.
- `AppHandover.swift`: App Clip only.
- iOS Live Activity widget code.

**Every ported test keeps:**
- the same fixture data;
- the same `now`;
- `America/Chicago`;
- `en_US`.

---


Continued in [`ios-parity-plan-foldables.md`](ios-parity-plan-foldables.md) (foldables, what is left out) and [`ios-parity-plan-phases.md`](ios-parity-plan-phases.md) (phases, risks).
