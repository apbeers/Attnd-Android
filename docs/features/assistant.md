---
kind: reference
summary: How Android implements Ask Attnd: the types and files, Gemini Nano with the JSON tool loop, the chat, storage, components, share links, the eval, tests, and where Android differs.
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
  - shared/planner.md
---
# Ask Attnd (Android)

The rules (actions, blocks, the catalogue, the router, memory, the model's tools and budget, proposals, plan edits, live
help, why-not, sharing, the chat, logging, the shared tests):
[`../Attnd-Web/docs/shared/assistant.md`](../../../Attnd-Web/docs/shared/assistant.md). The one list and the Undo
history: [`../Attnd-Web/docs/shared/my-schedule.md`](../../../Attnd-Web/docs/shared/my-schedule.md); planner rules:
[`../Attnd-Web/docs/shared/planner.md`](../../../Attnd-Web/docs/shared/planner.md). This doc is how Android does it.
Everything is local: no server or API change, and the typed text only ever goes to the on-device model.

## Where it lives

| Rule | Type / file |
|---|---|
| Registry, check, dispatcher | `ActionName`, `ActionRegistry` (`check`, `undoFor`, `confirmPrompt`), `ActionDispatcher`, `ActionExecutor` (`domain/AssistantActions.kt`; the executor is the controller) |
| Blocks, block JSON, validator | `AssistantBlock`, `BlockJson`, `BlockValidator` (`domain/AssistantBlocks.kt`) |
| Component catalogue | `ComponentCatalogue` (`domain/Component.kt`) |
| Router | `AssistantRouter.route`, `scheduleCommand`, `resolve`, `renderRead` (`domain/AssistantRouter.kt`; the grammar in its KDoc); names through `EventSearch` |
| Paths, done lines, transcript, shared plans | `AssistantFlow` (`path`, `looksForeign`, `stageFor`, `doneLine`, `askAbout`), `ChatTranscript`, `SharedPlans`, `LiveHintRules` (`domain/AssistantFlow.kt`) |
| Memory | `ConversationContext` (`domain/ConversationContext.kt`), stored in `AssistantConversation` (`domain/AssistantModel.kt`) |
| Prompt, budget, assembly | `AssistantModel.retrieve` / `toolPrompt` / `budget` / `assemble` / `answerText` / `namedEntities` / `showBlock` / `toolAction`, `TokenBudget` (`domain/AssistantModel.kt`); `AssistantPrompt.context` (`domain/AssistantPrompt.kt`) feeds `retrieve` |
| JSON tool protocol and loop | `AssistantTools` (`TOOLS`, `promptSection`, `parse`, `ToolTurn.step`, `run`) (`domain/AssistantTools.kt`) |
| On-device model | `OnDeviceAssistant` (`toolRound`, `extractPreferences`) (`data/OnDeviceAssistant.kt`); availability and download `ui/OnDeviceModelController.kt` |
| Proposals, replies, swap, sequence | `PlanProposals`, `PreviewRows`, `ProposalText`, `ProposalReply`, `PlanCommands.swap` / `sequence`, `PlanTabFlow` (`domain/PlanProposal.kt`, which holds every proposal type) |
| Plan ops, diff, versions | `PlanOp`, `PlanConstraints`, `PlanDiff`, `PlanVersions`, `PlanOpJson` (`domain/PlanEditing.kt`); `Plan` carries `constraints` and `checkedOff` in memory |
| Day routes | `DayRoutes` (`domain/DayRoute.kt`); `WalkRouter.dayLegs` (`data/WalkRouter.kt`) |
| Live help, why not | `LiveAssist` (`domain/LiveAssist.kt`), `WhyNot` (`domain/WhyNot.kt`) |
| Share codec, group plans, QR | `PlanShare`, `GroupPlan` (`domain/PlanShare.kt`), `JoinLinks.parseShareLink`; in-house QR encoder `domain/QrCode.kt` |
| Controller | `AssistantController` (`ui/assistant/AssistantController.kt`), owned by `EventViewModel` (`AssistantHost` = the VM) |
| Chat UI | `AskAttndChat` (`ui/assistant/PlanChat.kt`), components `ui/assistant/AssistantBlocksUi.kt`, `MiniMap` and `QrImage` (`ui/assistant/MiniMap.kt`), intents `ui/assistant/AssistantIntents.kt` |
| Storage | `PlanStore` (`data/PlanStore.kt`) |

## Who gets it

The floating **Ask Attnd** button (`AutoAwesome`) shows on phones where `checkStatus()` isn't UNAVAILABLE (AVAILABLE,
DOWNLOADABLE, DOWNLOADING; `AppUiState.planButton`); other phones get the plain search button and search sheet. In
screenshot mode only in the Home, Ask Attnd and Live Update shots; the Ask Attnd shot opens the chat with "What's up
next?" (the router) and "Plan the rest of my day" (the plain rules, a proposal card, nothing applied), with the chat,
the conversation and My schedule kept in memory (`PlanStore.useMemory`, `ScheduleStore.useMemory`). Ask Attnd is a full-screen destination over the tabs (`AppUiState.planOpen`, Close / Back;
`PlanDestination` in `ui/AttndApp.kt`) opened by the button, plan links (`attnd-open://<e>/plan`), proposals
(`AssistantHost.onProposal`), shared `/p/` links and onboarding examples.
- **While the model still has to download** (DOWNLOADABLE / DOWNLOADING) the chat opens with a small card (Download /
  Not now, then a wavy progress bar; `assistant.model.download`) and runs on the router: questions it can't read get
  "Needs on-device AI" + search results (`PlanTabFlow.withoutModel`).

## The model path: Gemini Nano and the JSON tool loop

Gemini Nano through the ML Kit GenAI Prompt API has neither tool calling nor sessions, so the shared ten tools
run as plain JSON text:
- The prompt starts with `AssistantTools.promptSection()` (the tools with their signatures and the rules) above the
  budgeted turn prompt (`AssistantModel.toolPrompt`, always as a fresh session, ≤ `BASE_LIMIT` = window − reply − 900).
- The model replies with exactly one JSON object, `{"tool":"find","args":{"query":"tacos"}}` or
  `{"answer":"Taco Row is open until 9."}`; `AssistantTools.parse` reads the first balanced object (aliases `name` /
  `arguments` / `params` / `text` accepted).
- `ToolTurn.step(raw)` → `Continue` (the `RESULT tool: …` line for the next round and the working line's stage),
  `Finish` (the assembled turn) or `Fail`. `MAX_ROUNDS` = 4 calls (the shared cap), then "No more tool calls: reply
  with {"answer":"…"} now."; `MAX_ERRORS` = 2 per tool.
- **Context overflow**: ML Kit's `REQUEST_TOO_LARGE` (`OnDeviceAssistant.toolRound` → `AssistantTools.ContextOverflow`)
  restarts the turn once at half `BASE_LIMIT` (`assistant.error` `kind: context_window`); a second one → the router.
- **The loop** (`AssistantTools.run`, pure, tested with a fake model in `AssistantToolsTest`): every round re-sends the
  whole prompt: the base prompt + each earlier round as `CALL {…}` / `RESULT tool: …` (newest kept, older results
  collapsed past `RESULTS_LIMIT` = 900 tokens) + `REPLY:`. One round = `OnDeviceAssistant.toolRound` (non-streaming
  `generateContent`, temperature 0.1, ≤ 256 output tokens).
- A first reply that isn't the protocol, a model error (quota, busy) or a turn with nothing to show → the router answers
  (`assistant.error` `kind: tool_loop`, `assistant.turn` `fallback: true`, `tool_calls`); after at least one call a
  plain-text reply counts as the answer. The recorded writes run after the turn through the `ActionDispatcher` (source
  MODEL: Undo, CHIP actions confirm first, `plan_day` → a plan proposal).
- Used only when `checkStatus()` says AVAILABLE. `OnDeviceAssistant.extractPreferences` reads plan requests (temperature
  0) for the planner.

## The chat

- **`AskAttndChat`**: one continuous chat per event. The working line is `AssistantState.stage` ("Thinking…", then the
  tool loop's stages; the router's from `AssistantFlow.stageFor`); answers render with `AssistantBlockView`, cards open
  their item on the chat's own back stack. A write's Undo / Redo sits under its turn. Before anything is asked: Your Day
  (`PlanTimeline` of the derived day plan, else the `my_day` component) and no chips (the follow-up chips are the last
  turn's). Overflow menu → Clear chat. New lines are followed only while the list is at the bottom (a send
  always scrolls); the store screenshot stays at the top. The composer is always at the bottom of the chat pane; the
  supporting pane (`LastComponentPane`: the last component, else Your Day) sits beside it on wide windows and below it
  only in tabletop. (Fixed Nov 30, 2026: on tall phones, 900 dp and up, Material3 adaptive 1.3's extra vertical
  partition put the composer mid-screen over Your Day; see `PanePair` in `docs/features/foldables.md`.)
- **Live hints** (`LiveHintRules`) at the top of the chat: running late, recap, gap fillers, skipped chips. The running
  late banner also shows on every tab (`ui/AttndApp.kt`; Directions / "Swap for Y" / "Remove X" previewed as
  proposals). Position samples only while the event UI is visible and a planned item is on within 2 h
  (`LiveLocationSampler` → `rememberUserLocation`), hints refreshed every minute; auto check-off logs `live.checkoff`
  auto, and started rows have a check toggle. A like clash after a like elsewhere → snackbar "Replace X with this?"
  (Preview → Ask Attnd).
- **Button peek**: with a plan the floating Ask Attnd button is extended with `LiveAssist.peek` ("Now: X · Place",
  "Next: Juniper Lane · 11:00 AM · Main Stage", "Your plan is done · …"; `AssistantState.peek`, refreshed with the live
  hints; `SearchFab` in the bottom bar's Scaffold, not the rail).
- **Proposal card** under the last turn: its pill (`ProposalText.pill`: one option → "−2 items, +1 lunch break", more
  → "Pick one of 3"), sentence and the changed rows of its day
  (≤ 8): ADD / REPLACE options as dashed rows, each tap applies that option; removed / replaced crossed out, "Moves to
  8:00 PM", added rows and meals; Cancel + Apply (SHARED: Use this plan / Merge with mine). A typed reply goes through
  `ProposalReply` (the shared word lists; "option 5" of 3 → "There are only 3 options." and the card stays). "no" /
  Esc / Back / Cancel drops it ("… · Cancelled" stays in the chat); another turn leaves "… · Not applied". Applied through the dispatcher
  (MANUAL) as My schedule edits with one Undo step, then the Undo card ("Schedule updated · Undo").
- **Wide** (an expanded window, `PanePair`): the chat beside the last shown component, large
  (`AssistantState.lastComponent`, else Your Day).
- **Turn plumbing**: `AssistantController.submit` → `ProposalReply` → `AssistantController.planCommand` (as iOS:
  `PlanCommands.swap`, then `sequence`, each a proposal card; not for a forced Search / Ask turn) →
  `AssistantRouter.route` → `AssistantFlow.path`;
  actions run through `ActionDispatcher` → the controller's `ActionExecutor`: likes with the API-009 count, plan edits /
  versions / undo via `ScheduleController.applyPlan` / `undo` (My schedule's history ≤ 20), check-offs, settings
  (POST_NOTIFICATIONS requested first), share, open, directions. Chips run with source RULES, the UI's own buttons as
  MANUAL.
- **Components** (`AssistantBlocksUi.kt`, `LocalBlockActions`): one composable per block type: text (bold), item /
  place / update cards (time + relative, place, image, distance + walk, like, "Open in Schedule" / "Show on map" /
  "Directions"), compact list (Show all), carousel, timeline (Now line, walk legs), mini map (`MiniMap`: lite-mode
  maps-compose, numbered stops, legs in the accent colour, dashed while estimated, user dot; `rememberServiceRoute` →
  `WalkRouter.dayLegs`), gallery (+ flyer), now/next, countdown, compare (Use this version), plan diff, plan (day
  timeline with real legs, check-offs, day total, map), setting (switch), summary, share (`QrImage` + Share / Copy
  link), chips, confirm; screen components through the shared renderer (`ui/components/ComponentView.kt`).
- **Day routes**: `WalkRouter.dayLegs` makes one multi-waypoint Routes API `computeRoutes` call for the day (2–25
  stops, field mask `routes.legs.*`, cached per key); `DayRoutes.withServiceLegs` keeps a leg only when
  `Walking.accept(route, straight)` (a time, ≥ 2 points, ≤ 2.5 × the straight line).
- User-facing domain text: "In your schedule", "2 items and 0 places", WhyNot "(in your schedule)",
  `EventSearch.HEARTED_TITLE` = "My Schedule"; entity chips "Add to my schedule" / "Remove from my schedule".
- "add X to my calendar" answers "Attnd doesn't add things to your calendar." (+ Share my plan); `add_to_calendar` is
  in `ActionName.NEVER_AVAILABLE`. Schedule details have Share; no "Ask about this" (the pure `AssistantFlow.askAbout`
  stays, tested).
- **What's open** (API-037, shared `assistant-open.md`): screens register the details on screen
  (`TrackOpenDetail` / `OpenDetails` in `ScreenEnv.kt`: item and place details, the detail beside the list on unfolded
  layouts, an open map pin card; Android has no update detail, so `update` never occurs); the Ask Attnd button
  (`EventViewModel.openPlan`) passes `OpenContext.of(current, tab)` to `AssistantController.opened`. An entity becomes
  `ConversationContext.opened` (not stored; `effective()` puts it first in `shown` and makes it the focus; an answer
  showing another entity ends it); the chip "Asking about <name>" (close: "Stop asking about <name>") above the
  composer; `AssistantRouter.openTurn` answers subject-less "when does it start" / "where is it" before every other
  rule; the model prompt gets the `OPEN:` line after NOW (`OpenText.promptLine`, kept by the budget) and the item leads
  ITEMS; `assistant.turn` logs `opened` (type); a report sends `context`. Tests: `ApiChangesDec14Test`,
  `AssistantEvalTest.openedFromQuestionsRouter` (the `open.*` eval questions).
- **Report this answer** (API-033, shared spec §14a): every finished answer turn with more than chips has a small
  flag button under it (and a long press on the turn) opening a menu with **Report this answer**, "Reported" once sent
  from this chat (`AssistantState.reportedTurns`, not stored). It opens `ReportAnswerSheet` (a Material 3 bottom sheet:
  the four reasons as radio buttons, none chosen at first; an optional note ≤ 1,000; Cancel / Send). Send →
  `AssistantController.report` → `EventRepository.reportAnswer` posts the turn's visible text
  (`AnswerReport.answerText`: text, then each component's title and names), the message it answered, the reason and
  note in the background (one retry on a network error, nothing kept across launches), logs `assistant.report`
  (result, reason, `answer_len`; never the text), and the chat's snackbar says "Thanks, the Attnd team will look at
  it." whatever the result. Never in screenshot mode. Tests: `AnswerReportTest`.

## Share links

`PlanShare.planLink` / `itemLink` / `scheduleLink` via the share sheet (`share.created`), built for the server in use
(`PlanShare.linkHost(ServerHost.host)`: dev.attnd.app on the dev server, else attnd.app). `JoinLinks.parseShareLink`
reads `PlanShare.LINK_HOSTS` (attnd.app, www., dev.attnd.app). `/p/` App Links (`android:pathPrefix="/p/"`, attnd.app
only in the manifest; dev links arrive through the QR scanner and the code field) → `EventViewModel.openShareLink`: join the
event, then a read-only shared plan turn (`share.opened` viewed / use / merge); "Use this plan" = `SharedPlans.use`,
"Merge with mine" = `SharedPlans.merge` (`GroupPlan` over every shared plan received + own likes, via `groupLikes`).

## Storage (per event, kept after leaving)

- The chat: `ChatTranscript` (≤ 40 turns: input, block JSON, model flag, done line; restored on open) as
  `filesDir/assistant/transcript-<id>.json`.
- The model's `AssistantConversation` (with its `ConversationContext`) as `filesDir/assistant/conversation-<id>.json`.
  Both through `PlanStore` (atomic writes); the conversation moves there from its old preference on first read, the old
  `AssistantTranscript` preference is dropped.
- Shared plans received (≤ 10) in preferences; My schedule's Undo history in `ScheduleStore`.

## The assistant eval

The shared catalogue (attnd-web [`docs/assistant_eval/`](../../../Attnd-Web/docs/assistant_eval/README.md)):
`scripts/assistant_eval/sync_data.py` copies `questions.json` and `demo_bundle.json` into
`app/src/test/resources/assistant_eval/`. The runner and grader (`AssistantEval.kt`, iOS `AssistantEval.swift`'s
rules; a turn as `AssistantController.submit` runs it, swap / sequence included) live in `app/src/evalShared/java/`, in both
the unit and the instrumented test source sets.
- **Router mode** (`AssistantEvalTest`): the catalogue check and every `critical` question in every unit run; the full
  run with `./gradlew testDebugUnitTest -PassistantEval --tests '*AssistantEvalTest*'` (or
  `ATTND_ASSISTANT_EVAL=router`; `ATTND_ASSISTANT_EVAL_ONLY` narrows) writes
  `app/build/assistant-eval/assistant-eval-android-router-<time>.json` (`ATTND_ASSISTANT_EVAL_OUT`).
- **Model mode** (a phone with Gemini Nano AVAILABLE; not in CI or the cloud container):
  `androidTest/.../AssistantEvalModelTest` runs every question through the same turn with `AssistantTools.run` on
  `OnDeviceAssistant.toolRound` (router fallback, as the app):
  `./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.attndAssistantEval=model`
  (`…attndAssistantEvalOnly=<ids or categories>` narrows it); skipped without the argument or the model. The report
  `assistant-eval-android-model-<time>.json` lands in `app/build/outputs/connected_android_test_additional_output/`
  (AGP pulls the runner's `additionalTestOutputDir`), the summary in logcat (tag `AttndEval`).

## Tests

`AssistantRouterTest`, `AssistantNoMapTest` (API-034 schedule-only events, the shared spec's No map rules word for
word: "Show the map" chip only with a Map tab, "X has no map location." for how far, "X has no place on the map." for
show X on the map, "This event has no map." for near me without pins (named places follow unsorted, else the
suggestion chips) and for "show the map" without a Map tab; iOS `testScheduleOnlyEvent`'s cases), `AssistantBlocksTest`, `AssistantExtrasTest`, `AssistantFlowTest`, `AssistantToolsTest`,
`ConversationContextTest`, `ComponentTest`, `PlanEditingTest`, `PlanProposalTest`, `PlanTabTest` (the chat's turn rules)
and `QrCodeTest` (reference hashes from python-qrcode), on `AssistantFixture` (over `PlannerFixture`).

## Differences from the shared rules

- **JSON tool protocol, no session**: every round re-sends the whole prompt (CONVERSATION and EVENT INFO each time);
  the context-overflow retry restarts the whole turn. Why: ML Kit's Prompt API has neither sessions nor tool calling.
- **Ask Attnd before the model is ready**: DOWNLOADABLE / DOWNLOADING phones get the chat on the router with the
  download card and the "Needs on-device AI" note (iOS shows the chat only with the model). Why: Gemini Nano is often
  downloadable but not yet on the phone.
- **The running late banner also shows on every tab** (iOS: the Live Activity's Leave now). Why: where else the
  hints show is each app's (shared §11), and iOS puts Leave now on the Lock Screen instead.
- **QR code**: an in-house encoder (`QrCode.kt`), as the app takes no third-party libraries.
