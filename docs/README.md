---
kind: reference
summary: Index of the Android docs and how they relate to attnd-web's shared docs.
read-when: adding, moving or splitting a doc, or changing scripts/docs/check.py
owns:
  - "scripts/docs/**"
shared:
  - README.md
  - system/overview.md
---

# Attnd Android docs

How the Android app does things. How the platform works as a whole, the API contract and the rules both apps share
live in attnd-web (`../Attnd-Web/docs/system/overview.md`, `../Attnd-Web/API_V2.md`, `../Attnd-Web/docs/shared/`);
the docs here link to them and say what Android does differently. The iOS app leads; the parity plan
([`ios-parity-plan.md`](ios-parity-plan.md) and its two parts) tracks what is still to port.

The same rules as attnd-web's docs apply (`../Attnd-Web/docs/README.md` → Keeping docs true): front matter with
`owns`, present tense, decisions in [`decisions.md`](decisions.md), checked by `scripts/docs/check.py` (a copy of
attnd-web's; attnd-web's tests fail when the copies differ). `docs/files.md` must name every Kotlin file in
`app/src/main/java`.

## Index

<!-- generated:index -->
### `docs/`

| Doc | What it covers | Read when |
|---|---|---|
| [`api-and-push.md`](api-and-push.md) | The v2 calls, refresh rules, preview phones, website link, authentication, join errors, FCM push handling, App Links. (reference) | changing API calls, refresh / polling, push handling, authentication or deep links |
| [`architecture.md`](architecture.md) | EventRepository, offline images, EventViewModel and its controllers, usage reporting, device id, support info and permissions. (reference) | changing app state, the repository, the view model, offline storage, usage counts or the device id |
| [`ci-and-store.md`](ci-and-store.md) | Build and test commands, CI pipeline, the store listing and screenshot workflows, release. (reference) | building, testing, changing CI or the Play listing |
| [`decisions.md`](decisions.md) | Dated owner decisions behind how the Android app works, one line each, linked to the doc that describes the result. (decision) | you wonder why something is the way it is, or record a new decision |
| [`files.md`](files.md) | What every package and Kotlin file does (a check fails when a main source file is missing here). (reference) | looking for where something lives, or adding / renaming a Kotlin file |
| [`ios-parity-plan-foldables.md`](ios-parity-plan-foldables.md) | The parity plan, part 2: foldables (the iOS Duo work and its Android equivalents) and what Android leaves out. (plan) | planning foldable work or checking why a feature is left out on Android |
| [`ios-parity-plan-phases.md`](ios-parity-plan-phases.md) | The parity plan, part 2: the phased implementation order and its status, phase details, risks, what needs a device. (plan) | picking up remaining Android parity work |
| [`ios-parity-plan.md`](ios-parity-plan.md) | The phased plan for bringing Android to iOS parity, with what is done. (plan) | planning Android work that catches up with iOS |
| [`logging.md`](logging.md) | The Android side of unified logging: facade, envelope, redaction, request ids, levels, uploads, the log viewer, trace sections, exit reports, perf counts. (reference) | logging, adding a log event, or changing uploads, exit reports or perf counts |
| [`release-setup.md`](release-setup.md) | How to sign and upload the app to Google Play by hand. (reference) | releasing by hand or changing signing |
| [`stack.md`](stack.md) | Kotlin + Compose, Material 3 Expressive, the allowed libraries, SDK levels, toolchain, build types, edge-to-edge and the splash screen. (reference) | adding a dependency, changing SDK levels, build types, Gradle or the theme |

### `docs/features/`

| Doc | What it covers | Read when |
|---|---|---|
| [`assistant.md`](features/assistant.md) | Actions, blocks, router, model path and JSON tool loop on Gemini Nano, the assistant eval, plan editing, walking, live help, the chat, proposals, components, share. (reference) | changing the assistant, its chat, tools, proposals or components |
| [`foldables.md`](features/foldables.md) | Phones and foldables only, PanePair, tabletop posture, fold continuity, the Undo toast. (reference) | changing layouts, panes, navigation or anything posture-related |
| [`glance.md`](features/glance.md) | Relative time, distance units, the arrow and heading, walking routes, glanceables, peek, updates badge, tags, urgent, screenshot mode. (reference) | changing glanceables, distances, the compass, walking routes, map pins or the updates badge |
| [`my-schedule.md`](features/my-schedule.md) | The one list: storage, migration, changes, proposals and Undo, the derived day view, the heart, Schedule tab, share. (reference) | changing My schedule, the heart, proposals or the Undo history |
| [`planner-and-live-update.md`](features/planner-and-live-update.md) | The planner (preferences, similarity, scheduling), onboarding cards, the Live Update (what it follows, content, texts, notification, driving, reminders, urgent) and its differences from iOS. (reference) | changing the planner, onboarding, the Live Update or reminders |
| [`screens.md`](features/screens.md) | API-024/027 layouts, the one renderer, screens drawn from the layout, context sections, catalogue 2 tab screens, display config, theme, status pills. (reference) | changing Home, details, layouts, the component renderer, theme, tabs or banners |
| [`search.md`](features/search.md) | The search sheet, matching, time words, results, liked list, navigation, usage. (reference) | changing search or the search sheet |
<!-- /generated:index -->
