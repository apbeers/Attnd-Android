---
kind: reference
summary: Actions, blocks, router, model path and JSON tool loop on Gemini Nano, the assistant eval, plan editing, walking, live help, the chat, proposals, components, share.
read-when: changing the assistant, its chat, tools, proposals or components
owns:
  - "app/src/main/java/com/arcu/attnd/domain/Assistant*.kt"
  - "app/src/main/java/com/arcu/attnd/domain/ConversationContext.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PlanEditing.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PlanProposal.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PlanShare.kt"
  - "app/src/main/java/com/arcu/attnd/domain/DayRoute.kt"
  - "app/src/main/java/com/arcu/attnd/domain/LiveAssist.kt"
  - "app/src/main/java/com/arcu/attnd/domain/WhyNot.kt"
  - "app/src/main/java/com/arcu/attnd/domain/QrCode.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Component.kt"
  - "app/src/main/java/com/arcu/attnd/data/OnDeviceAssistant.kt"
  - "app/src/main/java/com/arcu/attnd/data/PlanStore.kt"
  - "app/src/main/java/com/arcu/attnd/ui/assistant/**"
  - "app/src/main/java/com/arcu/attnd/ui/OnDeviceModelController.kt"
  - "app/src/evalShared/**"
  - "app/src/androidTest/**"
  - "app/src/test/resources/assistant_eval/**"
  - "scripts/assistant_eval/**"
shared:
  - shared/assistant.md
  - shared/my-schedule.md
---
# Ask Attnd (Android)

## Event assistant

The planner grows into an event assistant (`docs/shared/assistant.md`; shared with iOS, which ports `domain/` 1:1 with the same
fixtures). Tests: `AssistantRouterTest` (exact block/action JSON per input), `AssistantBlocksTest`, `PlanEditingTest`,
`AssistantExtrasTest`, `AssistantFlowTest` (Android screen rules, transcript, shared plans), `QrCodeTest` (reference
hashes from python-qrcode), all on `AssistantFixture` = `PlannerFixture` + the "live music and BBQ" plan.
- **Rename** (§0, then My schedule): user-facing domain text says "in your schedule" / "added" ("In your schedule",
  "2 items and 0 places", WhyNot "(in your schedule)", `EventSearch.HEARTED_TITLE` = "My Schedule"); entity chips say
  "Add to my schedule" / "Remove from my schedule". Identifiers, storage keys and the API-009 metric names keep "heart".
- **Actions** (`AssistantActions.kt`): `ActionName` is the registry (key, typed params, `mutates`, `confirm` NONE / CHIP /
  SHEET, result type, `undoable`, `needsLocation`). `ActionRegistry.check` validates names and params against the bundle
  (ids exist, "HH:MM", event days, enums, readable ops). `ActionDispatcher` + the platform's `ActionExecutor`: CHIP actions
  from the assistant return a `confirm` block first, like/unlike/checkoff/plan changes run at once with an Undo
  (`undoFor`), never-available actions (leave event, debug mode, support copy) are refused, App Clip writes only like/unlike.
- **Blocks** (`AssistantBlocks.kt`): the §2 catalogue as `AssistantBlock`s with ids only; `BlockJson` encodes/decodes them
  (unknown types dropped, malformed known types reported); `BlockValidator` drops unknown ids, caps lists (carousel ≤ 8,
  list/timeline ≤ 20, pins ≤ 12, chips ≤ 5, text ≤ 400) and keeps ≤ 8 blocks with the chips last.
- **Router** (`AssistantRouter.route`): the command grammar (29 rules, in its KDoc), names resolved through `EventSearch`
  (`resolve`: filler words dropped, base score ≥ 3 × tokens, ties → "Which one do you mean?" chips), the layout rules
  (places, then items, then updates; 1 → card, 2–8 → carousel, more → list; a map with ≥ 2 places; lead entity chips), and
  `renderRead` for read actions. Plan edits come back with a `PlanEdit` preview and a `plan_edit` action.
- **Model path** (`AssistantModel`): `retrieve` (≤ 12), `prompt` (event facts, plan summary, likes, the last 6 turns +
  a keyword line, items), `parse` (first `{`…last `}`; invalid → `resolve` falls back to the router), `completeBlocks`
  for streaming, `AssistantConversation` (≤ 40 turns, stored with the plan per event).
- **Phase 6a (iOS port)**: `ConversationContext` (memory: entities shown, focus, last action; "it / that /
  them / the second one / option 3 / the taco place / there", stored in `AssistantConversation` as
  `{"turns":[…],"memory":{…}}`, the old array still read); the router's My schedule grammar (`scheduleCommand`: add /
  save / remove / move / remind me / what's on my schedule / show on the map / directions / find, clash question,
  "Which one?"), `schedule_add` / `schedule_remove` (undoable) / `schedule_move` / `schedule_reminder` / read
  `my_schedule` (like / unlike are add / remove), app settings behind confirm chips (`location`, `leave`,
  `switch_server`), and iOS's eval rules ("Event facts and safety": safety → 911 + First Aid as intent `SAFETY`, never
  the model; amenities, FAQ / policy / weather / getting-there topics, menus and diets, updates and changes, names in
  questions, how far, event end, small talk, as `FACTS`, which go to the model when it's there). `TokenBudget` (4096
  window, 1,300 fixed, 600 reply, UTF-8 bytes ÷ 3.5) + `AssistantModel.budget` / `assemble` / `answerText` /
  `namedEntities`; `AssistantFlow.looksForeign` (other languages → the model), `doneLine`, `ChatTranscript` (≤ 40);
  `PlanCommands.swap` / `sequence` (`PlanProposal.kt`, which holds every proposal type; the old domain/PlanTab.kt is gone).
- **Tool protocol** (`AssistantTools.kt`, for Gemini Nano, which has no native tool calling): the prompt lists the tools
  (find, event_info, my_schedule, now_next, add_to_schedule, remove_from_schedule, move_entry, set_reminder, plan_day,
  show) and asks for exactly one JSON object per reply, `{"tool":"…","args":{…}}` or `{"answer":"…"}` (aliases
  name / arguments / params / text accepted; the first balanced object is read). `ToolTurn.step(raw)` → `Continue`
  (the "RESULT tool: …" line to send back and the working-line stage), `Finish` (the assembled turn) or `Fail`;
  ≤ 4 rounds, writes validated by `ActionRegistry.check` (an error goes back as "Error: …"; two errors stop that tool).
  **The loop** (phase 6b, `AssistantTools.run`, pure, tested with a fake model in `AssistantToolsTest`): ML Kit has
  no session, so every round re-sends the whole prompt — the budgeted turn prompt (`AssistantModel.toolPrompt`, fresh
  session, ≤ `BASE_LIMIT` = window − reply − 900) + each earlier round as `CALL {…}` / `RESULT tool: …` (newest kept,
  older results collapsed past `RESULTS_LIMIT` 900 tokens) + `REPLY:`; after 4 calls "No more tool calls". One round =
  `OnDeviceAssistant.toolRound` (non-streaming `generateContent`, temperature 0.1, ≤ 256 tokens). A first reply that
  isn't the protocol, a model error (quota, busy) or a turn with nothing to show → the router answers
  (`assistant.error` `kind: tool_loop`, `assistant.turn` `fallback: true`, `tool_calls`); after at least one call a
  plain-text reply counts as the answer. The writes it recorded run after the turn through the `ActionDispatcher`
  (MODEL source: Undo, CHIP actions confirm first, `plan_day` → a plan proposal).
- **Assistant eval** (attnd-web `docs/assistant_eval/`): `scripts/assistant_eval/sync_data.py` copies `questions.json` and
  `demo_bundle.json` into `app/src/test/resources/assistant_eval/`; `unit/AssistantEval.kt` (runner, grader, report;
  iOS `AssistantEval.swift`'s rules, a turn as `AssistantController.submit` + swap / sequence) and `AssistantEvalTest`:
  the catalogue check and every `critical` question run in every unit run; the full router run with
  `./gradlew testDebugUnitTest -PassistantEval --tests '*AssistantEvalTest*'` (or `ATTND_ASSISTANT_EVAL=router`;
  `ATTND_ASSISTANT_EVAL_ONLY` narrows) writes `app/build/assistant-eval/assistant-eval-android-router-<time>.json`
  (`ATTND_ASSISTANT_EVAL_OUT`); 245/247 (iOS 242/247). The runner and grader live in
  `app/src/evalShared/java/` (in both the unit and the instrumented test source sets, the catalogue from
  `src/test/resources`). **Model mode** (phase 6b, a phone with Gemini Nano AVAILABLE; not run in CI or the cloud
  container): `androidTest/.../AssistantEvalModelTest` runs every question through the same turn with
  `AssistantTools.run` on `OnDeviceAssistant.toolRound` (router fallback, as the app):
  `./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.attndAssistantEval=model`
  (`…attndAssistantEvalOnly=<ids or categories>` narrows it); skipped without the argument or the model. The report
  `assistant-eval-android-model-<time>.json` lands in `app/build/outputs/connected_android_test_additional_output/`
  (AGP pulls the runner's `additionalTestOutputDir`), the summary in logcat (tag `AttndEval`).
- **Plan editing** (`PlanEditing.kt`): `PlanOp`s → `PlanConstraints` → `Planner.replan` (rules 13–20: window/score with
  constraints, excluded/pinned/food filters, origin, pinned must-includes first, walk limit, pace, meals, re-solve with
  frozen started/checked-off entries). With `PlanConstraints.NONE` every rule 1–12 result is unchanged. `PlanDiff`,
  `PlanVersions` (Chill = relaxed + walks ≤ 10 min, See everything = packed), `PlanOpJson`. `Plan` carries `constraints`
  and `checkedOff` (in memory; the Undo history is My schedule's, see One list).
- **Walking** (`DayRoutes`): stops/legs/totals from the plan; `WalkRouter.dayLegs` makes one multi-waypoint
  `computeRoutes` call (≤ 25 stops, field mask `routes.legs.*`, cached per key) and `DayRoutes.withServiceLegs` applies
  the 2.5 × rule per leg.
- **Live** (`LiveAssist`): running late (leave by start − walk − 5 min, > 100 m away, ≤ 8 km), auto check-off (≥ 10 min
  within 150 m while it ran), skipped, gap filler (≥ 30 min, walk ≤ 10 min), like clash, recap, organizer changes.
- **Extras**: `WhyNot`, `PlanShare` (API-015 payload `{"v":1,"ids":[…],"d":"…"}`, base64url without padding, ≤ 1,500
  characters, lenient decode; `JoinLinks.parseShareLink` for `/p/<code>/<payload>`), `GroupPlan` (union of likes, + 1 per
  person via `groupLikes`). No Add to calendar (as on iOS): `add_to_calendar` is in `ActionName.NEVER_AVAILABLE`, a
  `calendar` block decodes as unknown, and "add X to my calendar" answers "Attnd doesn't add things to your calendar." (+ Share my plan).

**Plan tab** (plan tab spec, shared with iOS; replaces the conversation screen; tests `PlanTabTest`):
- **Tabs** (phase 4, iOS `TabLayout`; `domain/TabLayout.kt`, `DisplayConfig.layout`, `AppUiState.tabs`; tests `TabLayoutTest`,
  `PlanTabTest` tab cases, `NavigationControllerTest`): **Home** (`Home`) first and always the default, then the event's own
  tabs from the raw `display.tabs` (`home` accepted) / `default_tab`, at most five with Home (Flyer cut first, then Places
  when the Map is there); no My plan or Explore tab. `DisplayConfig.tabs` = the organizer tabs the layout shows (what every
  "is this tab visible" check reads). Places is titled "Places" (screenshot mode "Locations"). `selectedEventTab` (Home or a
  tab) → `selectedTab` (the organizer tab, null on Home). The Options gear sits on `optionsTab`'s root only: Home's header
  row, else the Updates tab's top bar, else the first tab's. Screenshot mode keeps today's tabs and default
  (`DisplayConfig.legacyLayout`, no Home). **Home** (`ui/screens/HomeScreen.kt`) draws the `home` layout's sections (phase 5b, see
  Server-driven screens).
- **Who gets it** (phase 6b): the floating **Ask Attnd** button (`AutoAwesome`) on phones capable of Gemini Nano
  (`checkStatus()` not UNAVAILABLE: AVAILABLE, DOWNLOADABLE, DOWNLOADING; `AppUiState.planButton`); other phones get the
  plain search button + search sheet, as iOS without the model. Never in screenshot mode. While the model still has to
  download, the chat opens with a small card (Download / Not now, then a wavy progress bar) and runs on the router meanwhile.
- **Ask Attnd** (was "My plan") is a full-screen destination over the tabs (`AppUiState.planOpen`, Close / Back; `PlanDestination` in
  `ui/AttndApp.kt`) opened by the Ask Attnd button, plan links, proposals, shared `/p/` links and onboarding examples.
- **The chat** (phase 6b, `AskAttndChat` in `ui/assistant/PlanChat.kt`; iOS `PlanChatView`): one continuous chat per event.
  Typing does nothing until Return / Send (no live results); the message is a right bubble, then a **working line**
  (`AssistantState.stage`: "Thinking…", then the tool loop's stages "Searching…", "Adding Taco Row…"; the router's from
  `AssistantFlow.stageFor`) that becomes the turn's **done line** (`AssistantFlow.doneLine`: "Added Taco Row", "Found 4
  results"; none for reading turns) with the answer: text + components inline and interactive (`AssistantBlockView`, cards
  open their item on the chat's own back stack); the last turn's chips are the **follow-up chips** above the composer
  (before anything is asked, the event's `PlanRequest.examples`); a write's Undo / Redo under its turn. Before anything is
  asked: **Your Day** (My schedule's day with walks, `PlanTimeline` of the derived day plan, else the `my_day` component).
  Live hints (running late, recap, gap fillers, skipped chips) at the top. Overflow → Clear chat. New lines are followed
  only while the list is at the bottom (a send always scrolls). **Wide** (an expanded window, `PanePair`; iOS: ArrangementView):
  the chat beside the last shown component, large (`AssistantState.lastComponent`, else Your Day). `MyPlanTab`, the dock,
  the answer card, the intent chip and `AssistantBarOverlay` are gone.
- **Proposals** (`PlanProposals`, `PreviewRows`, `ProposalText`): every plan edit (router, model, "Which one?" pick chips,
  hint / like-clash / running-late chips, compare "Use this version", shared `/p/` links, new plans) is a **proposal card**
  under the last turn, not applied: its pill ("−2 items, +1 lunch break"), sentence and the changed rows of its day (≤ 8:
  ADD / REPLACE options as dashed rows, each tap applies that option; removed / replaced crossed out, "Moves to 8:00 PM",
  added rows and meals); Cancel + Apply (SHARED: Use this plan / Merge with mine). Or type "do it" / "yes" / "the second
  one" / "option 3" (`ProposalReply`); "no" / "cancel" / Esc / Back / Cancel drops it ("… · Cancelled" stays in the chat);
  anything else is a new turn ("… · Not applied"). Applied through the dispatcher (MANUAL) as My schedule edits with one
  Undo step (One list), then the **Undo card** ("Schedule updated · Undo") until the next turn; "undo" typed works too.
  `AssistantHost.onProposal` opens Ask Attnd.
- **Without on-device AI** (still downloading) the chat works on the router (plans from My schedule, commands, search,
  why-not); questions it can't read get "Needs on-device AI" + search results (`PlanTabFlow.withoutModel`).
- **Turns** (`AssistantController`, owned by `EventViewModel`, `AssistantHost` = the VM): `AssistantFlow.path` — plan
  intents and commands go to the router (instant, deterministic); with Gemini Nano a question, no match, a 4+ word search
  or another language goes to the model's JSON tool loop (`AssistantTools.run` on `OnDeviceAssistant.toolRound`, see Event
  assistant → Tool protocol; the router answers on any failure). Without the model it runs on the router only. A turn's actions run through
  `ActionDispatcher` → the controller's `ActionExecutor` (likes with the API-009 count, plan edits / versions / undo via
  `ScheduleController.applyPlan` / `undo` (My schedule's history ≤ 20), check-offs, settings (POST_NOTIFICATIONS requested first),
  share, open, directions); chips run with source RULES (CHIP actions confirm first), the UI's own buttons as MANUAL.
- **Stored per event** (kept after leaving): My schedule's Undo history (`ScheduleStore`); the chat (`ChatTranscript`, ≤ 40
  turns: input, block JSON, model flag, done line; restored on open, stored confirms can't be answered again) and the
  model's `AssistantConversation` (with its `ConversationContext` memory) as files `filesDir/assistant/transcript-<id>.json`
  / `conversation-<id>.json` (`PlanStore`, atomic writes; the conversation moves there from its old preference on first
  read, the old `AssistantTranscript` preference is dropped); shared plans received (≤ 10, preferences).
- **Components** (`AssistantBlocksUi.kt`, `LocalBlockActions`): one composable per block type — text (bold), item / place /
  update cards (time + relative, place, image, distance + walk, like, "Open in Schedule" / "Show on map" / "Directions"),
  compact list (Show all), carousel, timeline (Now line, walk legs), mini map (`MiniMap`: lite-mode maps-compose, numbered
  stops, legs in the accent colour, dashed while estimated, user dot; `rememberServiceRoute` → `WalkRouter.dayLegs`), gallery
  (+ flyer), now/next, countdown, compare (Use this version), plan diff, plan (day timeline with real legs, check-offs, day
  total, map), setting (switch), summary, share (in-house QR `QrImage` + Share / Copy link), chips, confirm.
- **Share** (API-015): `PlanShare.planLink` / `itemLink` via the share sheet (`share.created`); `/p/` App Links
  (`android:pathPrefix="/p/"`, also from the QR scanner / code field) → `EventViewModel.openShareLink`: join the event, then
  a read-only shared plan turn (`share.opened` viewed / use / merge); "Use this plan" = `SharedPlans.use`, "Merge with mine" =
  `SharedPlans.merge` (`GroupPlan` over every shared plan received + own likes).
- **Live** (`LiveHintRules`): position samples only while the event UI is visible and a plan item is on within 2 h
  (`LiveLocationSampler` → `rememberUserLocation`, never a new permission prompt), hints refreshed every minute: running late
  banner on every tab (in My plan's timeline there; Directions / Swap for Y / Remove X previewed), auto check-off (`live.checkoff` auto, also a check toggle on
  started plan rows), skipped, gap fillers, recap; like clash after a like elsewhere → snackbar "Replace X with this?" (Preview → Ask Attnd).
- **Elsewhere**: schedule details have Share. No "Ask about this" (removed as on iOS; the pure `AssistantFlow.askAbout`
  stays) and no Add to calendar.
- **Logging**: `assistant.turn` (path, intent, ms, blocks, fallback, `query_len`), `assistant.block` (debug), `assistant.action`
  (applied / confirmed / declined / undone / failed), `plan.edit`, `plan.undo`, `live.running_late`, `live.checkoff`,
  `share.created`, `share.opened` — never the typed text in production.

## Assistant (Gemini, on-device AI)

Everything is local: no server or API change, and the query only ever goes to the on-device model.
- **Open links**: `attnd-open://<event id|any>/<location/5|schedule/3|update/9|updates|event|search?q=…>` (`domain/OpenLinks.kt`) as the data of explicit intents to MainActivity (`OpenIntents.kt`, used by the Live Update and reminders; no intent filter declares the scheme). A link for another event than the joined one is ignored.
- **Removed, following iOS** (parity plan phase 2): the home-screen widget, AppFunctions (and KSP), dynamic shortcuts.
- **Planner**: see Planner, onboarding, Live Update; Ask requests that look like plans make one.
- **On-device model** (the event assistant's model path and the planner): Gemini Nano via ML Kit GenAI Prompt API **beta** (`data/OnDeviceAssistant.kt`: `toolRound` = one non-streaming round of the JSON tool loop, `extractPreferences` for plans). Used only when `checkStatus()` says AVAILABLE; DOWNLOADABLE shows the small Download card in Ask Attnd, DOWNLOADING its progress; meanwhile the assistant runs on the rule-based router; UNAVAILABLE phones have no Ask Attnd (search sheet only). `AssistantPrompt.context` still feeds `AssistantModel.retrieve`. Never in screenshot mode. The old Search | Ask toggle is gone.
