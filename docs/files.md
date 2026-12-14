---
kind: reference
summary: What every package and Kotlin file does (a check fails when a main source file is missing here).
read-when: looking for where something lives, or adding / renaming a Kotlin file
owns:
  - "app/src/main/java/com/arcu/attnd/**"
---
# Source files

## Project Structure

```
app/
  build.gradle                    # Reads API keys from local.properties; applies google-services only if app/google-services.json exists
  src/main/java/com/arcu/attnd/
    AttndApplication.kt           # App init (attestation, notification channel) + AppGraph (manual DI: repository, app scope)
    OpenIntents.kt                # Explicit intents to MainActivity with attnd-open:// data (Live Update, reminders)
    MainActivity.kt               # Single activity: intents (App Links, notification taps, debug screenshot extras), foreground refresh loop
    domain/                       # Pure Kotlin, unit tested — no Android imports
      Models.kt                   #   Event (+ API-016 `websiteUrl`, API-018 `context`, API-023 `theme`, API-035 `aboutSummary`), EventLocation (+ API-022/031 `imageCredit`, `imageAttributionUrl`), ScheduleItem, EventNotification, EventBundle (+ API-027 `liveActivity`), GeoPoint
      EventContext.kt             #   API-018 context models (API-030 `Performer.appleMusicUrl`, `AppleMusicLinks`), API-023 `EventTheme`, API-027 `LiveActivitySettings`
      DeviceIdentity.kt           #   Device id resolve: the app's copy, else Block Store's, else a new UUID
      WebLinks.kt                 #   `httpsUrl`: absolute https URLs only (API-016 `website_url`), `host`
      Links.kt                    #   API-036 LinkKind, InvolvedRole / InvolvedParty, LinkTap (`link_tap` detail `<target>.<sha256 8>`), "Organizer & sponsors"
      OpenContext.kt              #   API-037 what the chat was opened from (OpenContext → report `context`), OpenText (chip, `OPEN:` prompt line)
      Theme.kt                    #   API-023 theme → Material slots (ThemePalette: fallbacks, WCAG on-colours, soft wash, highlight), LiveTheme accent
      DisplayConfig.kt            #   Server-driven `display` object + client defaults
      EventTime.kt                #   ISO parsing and formatting in the EVENT's time zone
      ScheduleGrouping.kt         #   timeline / by_day / by_location / now_next, search, ended/now
      LocationGrouping.kt         #   category grouping, filters, mappable pins, bounds
      JoinLinks.kt                #   /join/<code>/ App Links + install-referrer parsing; API-026 `previewToken` (`?preview=`)
      PreviewPhone.kt             #   API-026 `PreviewPoll`: changes/ answer → refresh / wait / stop, when it runs, the capsule, the join answer
      ScreenshotRequest.kt        #   Debug store-screenshot mode: launch extras → screen to show; the "See it work" story states
      StoryClock.kt               #   "See it work" story clock: rebases the bundle so the event-local time reads the story time
      UsageAggregator.kt          #   API-005 counts by (name, detail, UTC 5-minute window) + metric names
      SupportInfo.kt              #   API-004 build/device/event details, support code, copy text
      ImageCachePlan.kt           #   API-007 image cache: file names, referenced URLs, stale files, budget; API-031 live place photos (never stored)
      LiveUpdates.kt              #   API-007 poll interval (retry backoff after failures), push refresh rules + jitter (API-026 `jitter_ms`), network tidy-ups (app-status hourly, devices on change, 15 s refresh skip), offline notice text
      SearchText.kt               #   Search normalisation (lower-case, accents folded, punctuation → spaces) with index mapping
      SearchQuery.kt              #   Query parsing: tokens + time words (now/next/tonight/days/clock times), keywords(); TimeMatcher
      EventSearch.kt              #   Local search over the bundle: scoring, ranking, result detail lines, suggestions
      AssistantPrompt.kt          #   On-device assistant: context retrieval, prompt, [S12]-style citations
      OpenLinks.kt                #   attnd-open://<event>/<target> internal links (notification and Live Update taps)
      RelativeTime.kt             #   "in 12 min" / "Started 5 min ago" / "tomorrow 7:30 PM" / "in 2 weeks" (event tz)
      Geo.kt                      #   Distance text (region units), haversine, bearing, compass points, arrow rules
      Walking.kt                  #   Walk estimate, route plausibility, walk texts; EncodedPolyline decoder
      Glance.kt                   #   Now/next per location, pin subtitles, Now playing, progress; UnreadUpdates
      Hearts.kt                   #   Hearted ids per event (encode/decode), API-009 metric names; since 3a My schedule's mirror
      MySchedule.kt               #   iOS My schedule port: entries (items, timed / saved places, reminders, fingerprints), changes + API-009 metric, rows, upNext, clashes, "When?" times, migration, apply(plan) / reconcile, meals covered, organizer changes, JSON codec
      TabLayout.kt                #   iOS tab rules (pure, not wired until phase 4): EventTab (+ Home), resolve (Home first + default, 5-tab cut), titles, optionsTab, MapNavigation
      PlanSimilarity.kt           #   TF-IDF cosine similarity between schedule items (planner)
      Planner.kt                  #   Plan model + the deterministic planner (scores, DP choice, pace, meals, reasons, swap, changes)
      PlanCodec.kt                #   An older build's stored Plan / plan history, read once for the one-list migration (lenient)
      PlanRequest.kt              #   Model prompt + JSON validation, plain-rule reading, merge, plan-request detection, example chips
      LiveFollow.kt               #   Live Update (iOS LiveActivityPlanner): followed day, Now / Next content, render, wake-ups, per-entry reminders, urgent block
      AssistantActions.kt         #   Event assistant: action registry (names, params, mutates, confirm), EntityRef ("s12"), checks, dispatcher + executor interface
      AssistantBlocks.kt          #   Response blocks, block JSON, BlockValidator (ids, caps)
      AssistantRouter.kt          #   Rule-based router: command grammar, entity resolution, layout rules, read-action rendering
      AssistantModel.kt           #   Model turn: prompt, retrieval (≤ 12), parser + rule-based fallback, conversation
      PlanEditing.kt              #   Plan ops, PlanEditor (constraints + re-solve), PlanDiff, versions, ops JSON (the Undo history is My schedule's)
      DayRoute.kt                 #   The plan's walking stops, legs and totals
      LiveAssist.kt               #   Running late, check-off, skipped, gap filler, like clash, recap, organizer changes
      WhyNot.kt                   #   "Why isn't X in my plan?"
      PlanShare.kt                #   API-015 share payload/links, group plans
      PlanProposal.kt             #   Proposals (in-place previews: rows, diff pill), "do it"/"the second one" replies, no-AI rules, swap, sequences
      ConversationContext.kt      #   Assistant memory ("it", "the second one", "the taco place")
      AssistantTools.kt           #   JSON tool protocol for the on-device model (tools, parse, ToolTurn)
      AssistantFlow.kt            #   Assistant screen rules: turn path (router / model / plan), block data (timeline sources, compare, summaries), live hints, shared plans (use / merge), transcript codec
      ScreenParts.kt              #   Phase 5b rules: PlaceEvents (Places "3 events"), PlaceWalkMap, HomeHeaderText, HomeUrgent, ContextFacts, PhotoAttribution (API-031), SavedBundleETag
      ScreenLayout.kt             #   API-024/027 server-driven screens: LayoutScreen/Section/Override, ScreenLayouts.decode (lenient), SectionCatalogue (VERSION 2), defaults, validate, overrides, `when` conditions, resolve, ScreenFacts (incl. the API-018 context parts), DetailColumns, HomeColumns(+Widths), TabletopSplit, AboutText, TabListLayout, UpdatesLayout, OnboardingLayout
      Component.kt                #   One component catalogue (chat blocks + layout sections; aliases plan_today/liked → my_schedule; chat decode/encode/valid)
      FoldRules.kt                #   What each screen keeps across fold ↔ unfold (primary pane, folded state)
      QrCode.kt                   #   In-house QR encoder (byte mode, versions 1–40, Reed–Solomon, masks) for the share block
      AppLog.kt                   #   Logging facade (LogEvent first, catalogue level/category, Redact, sink), caught, error kinds, Trace sections + perf.signpost
      Logging.kt                  #   LogLevel / LogCategory / LogRecord + RecordContext + LogError (v2 JSON line), LogJson, the viewer's LogFilter
      LogContext.kt               #   The record envelope: process facts, event/screen/state/net/diag, req_id coroutine element, session_id, AnonId (monthly)
      LogCatalogue.kt             #   GENERATED from attnd-web log_catalogue.json (enum LogEvent): never edit
      LogRedaction.kt             #   Redact: path templates, text → lengths, secrets/emails/ids masked, 0.01° coordinates
      DebugMode.kt                #   Debug codes D-XXXXX, 10-min sessions (no pre-roll), levels (release: errors only)
      Diagnostics.kt              #   Log upload batches / v2 body / Retry-After; ErrorBatcher + ErrorUploadBudget (production error uploads); exit reports (crash/anr/low_memory/exit)
      PerfMetrics.kt              #   API-014 perf_* names and bucket labels
      FoldRules.kt                #   Foldables: FoldRules (primary panes), FoldPosture, FoldRect
      FoldFeatures.kt             #   Foldables: UndoToastPane, TabletopGlance (phase 10b adds the iOS Duo features)
      CountdownText.kt            #   Countdown text ("2:14:05", "3d 4h 12m", "45 days"), spoken label, nextTick (shared screens §5)
    data/
      net/HttpClient.kt           #   HttpURLConnection client (no caching, so 304s reach us)
      api/AttndApi.kt             #   v2 endpoints; 401 → re-attest → retry once; ETag/If-None-Match
      api/ApiDtos.kt              #   @Serializable response wire format (all fields nullable) + ApiJson config
      api/ApiRequests.kt          #   @Serializable request bodies (join, leave, device, usage, API-033 answer report): written, never decoded
      api/LenientJson.kt          #   Lenient decoding: a value of the wrong type is dropped, never the response (iOS `lenient`)
      api/ApiMapper.kt            #   DTO → domain, applying defaults
      api/ContextMapper.kt        #   Lenient JsonElement decoding: API-018 context, API-023 theme, API-027 live_activity
      EventRepository.kt          #   Single source of truth (StateFlow bundle), join/leave/refresh, disk cache, push token state
      PreviewPoller.kt            #   API-026 preview phone: `changes/` long-poll while resumed (`EventViewModel.previewSync`)
      ImageDiskCache.kt           #   API-007 offline images (filesDir/images/): fetch, prefetch, clean-up; memory-only downloads
      ImageLoader.kt              #   The image loader: memory → disk → network (RemoteImage draws what it loads)
      OnDeviceAssistant.kt        #   ML Kit GenAI Prompt API wrapper: availability, model download, answer (guarded)
      UsageReporter.kt            #   API-005 anonymous usage counts: aggregate, flush every ~60 s / background / leave
      AttestedTokenProvider.kt    #   Bearer token: attestation JWT or static key
      InstallReferrer.kt          #   Play Install Referrer → event_code
      BlockStoreDeviceId.kt       #   The device id's Block Store copy (this phone only)
      attest/AttestationApi.kt    #   Unauthenticated /api/v1/attest/ endpoints
      prefs/DevicePrefs.kt        #   device id, joined event id/code, ETag, push token, preferences, per-event hearts / updates seen / banner dismissed
      ScheduleStore.kt            #   My schedule per event (DevicePrefs `my_schedule_<id>` JSON, hearts mirrored), one-time migration from hearts + plan
      HeartStore.kt               #   Read-only hearts view of My schedule (+ version flow)
      ScheduleController.kt       #   My schedule (AppGraph): add / remove / time / reminder, proposals applied (applyProposal / applyPlan), the one Undo history, the derived day view (dayPlan), check-offs, preferences, API-009 counts on membership changes, fingerprints, like clash
      PermissionsState.kt         #   What the system allows (notifications, location), read on demand (AppGraph)
      DeviceSensors.kt            #   UserLocationSource (fused location) + HeadingSource (compass), ref-counted, only while visible
      WalkRouter.kt               #   Routes API computeRoutes + per-location cache; AppSignature (signing cert SHA-1)
      PlanStore.kt                #   Per event: assistant conversation / transcript, shared plans, Follow on Lock Screen, skipped items, urgent block, reminders shown and waiting (version flow); no plan
      log/                        #   API-013/014/032: LogStore (ring buffer), AndroidLogSink (logcat + writer thread + fg/bg + network), LogUploader, ErrorUploader,
                                  #   DiagnosticsController (debug mode, levels, export), ExitReporter (ApplicationExitInfo + crash handler),
                                  #   PerfRecorder (perf_* into usage), LaunchTiming, PermissionLog
    live/                         # Live Update (spec §8): LiveUpdateController (AppGraph), LiveNotifications (channels, Live Update, reminders, urgent), LiveUpdateReceiver (alarms, actions, boot)
    push/                         # FCM service + notification channel / display
    ui/
      EventViewModel.kt           #   AppUiState (one combine of the controllers' flows) + the screens' actions, delegating to:
      NavigationController.kt     #   Selected tab (TabLayout), focus requests, the search sheet, My plan, Options, open-link routing
      PlannerController.kt        #   Make / re-plan / swap / keep / clear plans (+ planner timing)
      OnDeviceModelController.kt  #   Gemini Nano availability and download
      AttndApp.kt                 #   Root composable, theme (accent colour), EventShell with NavigationSuiteScaffold
      MapTab.kt                   #   Foldable-aware map + secondary pane
      assistant/                  #   Event assistant: AssistantController (the chat's turns, proposals, ActionExecutor, the model's tool loop, live hints), PlanChat (AskAttndChat: bubbles, working / done lines, inline components, proposal + Undo cards, follow-up chips, composer, Your Day, download card, wide layout; RunningLateCard), AssistantBlocksUi (one component per block type), MiniMap (+ QrImage, day routes), AssistantIntents (share, Maps)
      components/                 #   ComponentView.kt (the one renderer: ComponentView / ScreenComponentView, ComponentHost, DetailHost: every screen's sections), ScreenEnv.kt (LocalScreenEnv, rememberSections), EventInfo.kt (EventInfoCard, EventWebsiteButton), RemoteImage, PanePair (the one two-pane container), FoldAwareBox, PaneSnackbarHost (Undo toast in one pane), IdListDetail, banners, chips, QR scanner; Glance.kt (DistanceArrow, WalkTime, HeartButton, AskAboutButton, PeekSheet, UpdateBanner, LocalEventActions, LocalScreenshotMode)
      sections/                   #   ContextSections.kt: API-018 sections (performers + Listen on Apple Music, good to know, links, hours, menu, FAQ, amenities, text), PhotoCreditLine (API-031)
      screens/                    #   Home (layout sections), LocationDetail / ScheduleDetail / EventInfoScreen (+ OptionsEventRows) from the layout, PlaceEventsDisclosure, Launch, Map, Locations, Schedule, Notifications, Flyer, Options (+ LogViewerScreen), Search (SearchFab, EventTopBar, SearchDetail), Onboarding (tour)
      theme/
  src/test/java/com/arcu/attnd/
    unit/                         # JVM tests: decoding, display defaults, grouping in event tz, HTTP client, usage, support info
    integration/                  # Live v2 API tests (AttndApiTest protocol, DemoEventTest DEMO content; LiveServer config), only with -PintegrationTests
version.properties                # VERSION_CODE — increment for each release
signing.properties                # (not committed) Keystore config for release signing
local.properties                  # (not committed) ATTND_API_KEY, MAPS_API_KEY
app/google-services.json          # (not committed) Firebase config for FCM
```

### Files the tree above doesn't spell out

| File (under `app/src/main/java/com/arcu/attnd/`) | What it does |
|---|---|
| `data/PhotoAttributionLoader.kt` | API-031: the authors of a live Google place photo, kept in memory only |
| `data/log/AndroidLogSink.kt` | The log sink: logcat (`Attnd/<cat>`) + the ring buffer on one writer thread; foreground and network state |
| `data/log/DiagnosticsController.kt` | Debug mode, levels, the debug code and export for Options → About & support |
| `data/log/ErrorUploader.kt` | Production error uploads: warning+ records with up to 50 breadcrumbs, debounced, hourly budget |
| `data/log/ExitReporter.kt` | Crash / ANR / low-memory / exit reports at the next launch (`ApplicationExitInfo` + the crash handler) |
| `data/log/LaunchTiming.kt` | Cold and warm launch times (`lifecycle.launch`, `perf_launch_*`) |
| `data/log/LogStore.kt` | The ring buffer: `current.jsonl` + `previous.jsonl`, newest kept, `seq` across restarts |
| `data/log/LogUploader.kt` | Uploads of the ring buffer in dev builds and debug sessions |
| `data/log/MainThreadWatchdog.kt` | Debug / dev builds: logs `perf.hang` for main-thread stalls over 100 ms |
| `data/log/PerfRecorder.kt` | API-014 perf counts into the usage batch |
| `data/log/PermissionLog.kt` | Logs permission answers where they were asked |
| `data/net/ServerHost.kt` | The API host of this process (`BuildConfig.ATTND_SERVER`, or the test server chosen in Options) |
| `domain/AnswerReport.kt` | API-033 "Report this answer": reasons, which turns, the answer's visible text, log fields |
| `domain/AppUpdate.kt` | API-003: required update (the update screen) or available (a banner) |
| `domain/Banners.kt` | The status pills (`StatusBadges.all`) and the swipe-up-to-dismiss rule |
| `domain/JoinErrors.kt` | API-025: what the launch screen says when a join is refused (`event_full_free`) |
| `domain/MapCamera.kt` | The map's location button cycle and chip refits |
| `domain/MyScheduleText.kt` | My schedule's words in the UI |
| `domain/PermissionRules.kt` | Options → Permissions: the system's answer and what each row offers |
| `domain/RetryBackoff.kt` | Exponential backoff: the refresh retry poll (15 s → 5 min, ±20 %) and attestation (10 min → 1 h) |
| `domain/ServerSwitch.kt` | The servers a test build can switch between |
| `live/LiveNotifications.kt` | The Live Update, reminder and urgent notifications and their channels |
| `live/LiveUpdateController.kt` | Drives the Live Update and reminders on the device (no server) |
| `live/LiveUpdateReceiver.kt` | Alarm ticks, notification actions, boot / app update wake-ups |
| `push/AttndMessagingService.kt` | FCM messages: notifications, urgent, `content_updated`; new tokens |
| `push/PushNotifications.kt` | The organizer notification channel, local display, guarded FCM token access |
| `ui/assistant/AssistantBlocksUi.kt` | One composable per assistant block type, with `LocalBlockActions` |
| `ui/assistant/AssistantController.kt` | The chat's turns, proposals, the executor, the model's tool loop, live hints |
| `ui/assistant/AssistantIntents.kt` | The system sheets the assistant hands off to (share, Maps) |
| `ui/assistant/MiniMap.kt` | The lite-mode mini map with numbered stops and legs; `QrImage` |
| `ui/assistant/PlanChat.kt` | Ask Attnd's chat (bubbles, working / done lines, components, proposal and Undo cards, composer, Your Day, the answer's report menu) |
| `ui/assistant/ReportAnswerSheet.kt` | API-033: the "Report this answer" bottom sheet (reasons, note, Send) |
| `ui/components/Banners.kt` | The pills and banners on screen, `SwipeUpToDismiss`, Reduce Motion |
| `ui/components/Common.kt` | Shared small pieces (`rememberNow`, `rememberCountdownSeconds` / `CountdownClock`, chips, …) |
| `ui/components/FoldAwareBox.kt` | The window's hinges in a container's own coordinates (`FoldPosture`) |
| `ui/components/ListDetail.kt` | List / detail on `NavigableListDetailPaneScaffold`, keyed by id (`IdListDetail`) |
| `ui/components/MyScheduleHeart.kt` | My schedule's heart and its menu |
| `ui/components/PanePair.kt` | The one two-pane container on `SupportingPaneScaffold` |
| `ui/components/PaneSnackbarHost.kt` | The Undo toast kept in one pane |
| `ui/components/QrScanner.kt` | The camera QR scanner dialog |
| `ui/components/RemoteImage.kt` | A remote image (`RemoteImage`, `ImagePlaceholder`), loaded by `data/ImageLoader.kt` |
| `ui/screens/EventInfoScreen.kt` | The event's info from the `event_info` layout |
| `ui/screens/FlyerScreen.kt` | The flyer: an image inline, or a PDF in the system viewer |
| `ui/screens/HomeScreen.kt` | The Home tab from the `home` layout; two columns and tabletop |
| `ui/screens/LaunchScreen.kt` | Before joining: event code, QR scanner, nearby events |
| `ui/screens/LocationDetail.kt` | A place's detail from the `place_detail` layout |
| `ui/screens/LocationsScreen.kt` | The Places tab: list + detail pane, `places_tab` layout |
| `ui/screens/LogViewerScreen.kt` | The log viewer: filters, fields, Share as `.jsonl` |
| `ui/screens/MapScreen.kt` | The map: pins, clusters, chips, Now playing, the selected place card, walking route |
| `ui/screens/NotificationsScreen.kt` | The Updates tab, newest first or in the `updates_tab` groups |
| `ui/screens/OnboardingScreen.kt` | The onboarding cards |
| `ui/screens/OptionsPermissions.kt` | Options → Status and Permissions |
| `ui/screens/OptionsScreen.kt` | Options: notifications, location dot, Lock Screen, Tour, About & support, leave |
| `ui/screens/PlaceEventsDisclosure.kt` | A place's "3 events" disclosure on Places |
| `ui/screens/ScheduleDetail.kt` | A schedule item's detail from the `item_detail` layout |
| `ui/screens/ScheduleScreen.kt` | The Schedule tab: My Schedule sections, the list styles, `schedule_tab` layout |
| `ui/screens/ScheduleShare.kt` | The My Schedule header's Share (QR) sheet |
| `ui/screens/SearchScreen.kt` | The search screen's pieces (`SearchFab`, `EventTopBar`, `SearchDetail`) |
| `ui/screens/SearchSheet.kt` | The search sheet with its own back stack |
| `ui/screens/UpdateScreen.kt` | API-003: the required-update screen |
| `ui/theme/Color.kt` | The brand colours |
| `ui/theme/Type.kt` | Typography |
| `util/integrity/AttestationManager.kt` | The Play Integrity attestation flow and the JWT's lifecycle |
| `util/integrity/IntegrityManager.kt` | A coroutine wrapper around the Play Integrity token request |
