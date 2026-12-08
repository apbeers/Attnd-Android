---
kind: decision
summary: Dated owner decisions behind how the Android app works, one line each, linked to the doc that describes the result.
read-when: you wonder why something is the way it is, or record a new decision
owns:
---

# Decisions (Android)

One line per decision: date · the doc it changed · what was decided (and why, when given). The docs say how things
work now; this log says when and why it became so. Platform-wide decisions are in `../Attnd-Web/docs/decisions.md`;
iOS-led ones in `../Attnd-iOS/docs/decisions.md`.

- 2026-11-14 · [Foldables](features/foldables.md) · The app is for phones and foldables only: tablets are excluded in Play Console's device catalog, because manifest settings can't exclude them without also excluding unfolded foldables.
- 2026-11-15 · [Building, testing, CI](ci-and-store.md) · CI runs only when started by hand and only when the owner asks for an Android build, to save private-repo minutes; the integration matrix also needs `CI_FULL=true`.
- 2026-11-19 · [Assistant](features/assistant.md) · Following iOS: no Add to Calendar (`add_to_calendar` is never available), and the home-screen widget, AppFunctions and dynamic shortcuts are removed.
- 2026-11-22 · [Parity plan](ios-parity-plan.md) · Android follows iOS's choices, removals included, wherever Android can do what iOS does, and leaves out what it can't match (such as the App Clip) without building a substitute.
- 2026-11-22 · [Parity plan: what is left out](ios-parity-plan-foldables.md) · Following iOS, Android drops the My plan and Explore tabs, the home-screen widget, AppFunctions and shortcuts, Add to calendar, the venue geofence, "Ask about this", the Demo pill and the Live Update's Heart action.
- 2026-11-22 · [Parity plan: what is left out](ios-parity-plan-foldables.md) · The Ask Attnd button shows when Gemini Nano is available, downloadable or downloading, the model downloads only after the person taps Download (no silent background download), and the planner and "Plan your day" stay hidden until it is available.
- 2026-11-25 · [Building, testing, CI](ci-and-store.md) · `play_publish.py` never sends `changesNotSentForReview`, because Play refuses that parameter for this app ("Changes are sent for review automatically").
- 2026-11-27 · [Stack](stack.md) · No `enableEdgeToEdge()` and no `core-splashscreen`, because Play's pre-launch report flagged the deprecated window APIs those libraries call.
- 2026-11-27 · [Stack](stack.md) · minSdk is 33 (Android 13, was 36), and lint's `NewApi` / `InlinedApi` are errors so anything newer needs a version check.
- 2026-11-27 · [Stack](stack.md) · The build moves to the latest toolchain (Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21, JDK 21) and compileSdk 37.2.
- 2026-11-27 · [Foldables](features/foldables.md) · Every two-pane screen uses one container, `PanePair`, built on Material3 adaptive's `SupportingPaneScaffold`.
- 2026-11-28 · [Building, testing, CI](ci-and-store.md) · Managed publishing is off, so changes Google approves go live on their own, because with it on they wait for a Publish button the API can't press.
- 2026-11-29 · [Screens](features/screens.md) · The status pills take their height except over the map, urgent dismissals share one set with the Live Update, and urgent pushes while the app is open show the red in-app banner with a silent notification, to match iOS.
- 2026-11-30 · [Building, testing, CI](ci-and-store.md) · The Play screenshots start with Home and add the Live Update and Ask Attnd, shot with a My schedule seeded in memory; the tab screens' shots keep today's tabs.
- 2026-11-30 · [Foldables](features/foldables.md) · `PanePair` stacks panes only in tabletop, because Material3 adaptive 1.3 also split tall phones (≥ 900 dp) in two, which put Ask Attnd's composer mid-screen and cut Home in half.
- 2026-11-30 · [CI and store](ci-and-store.md) · Production releases put the same build on every testing track, so no paused or forgotten track keeps an old build that Play's policies flag.
- 2026-12-02 · [CI and store](ci-and-store.md) · The architecture check runs here (`scripts/arch/check.py`, rules in `docs/arch.toml`, all `warn`) as android.yml's Linux job "Architecture check", manual like the rest of the pipeline in lean mode; `LogLintTest.noSilentCatchBlocks` became the `no-silent-catch` rule and the hard "Docs check" step became the `docs-check` rule.
- 2026-12-02 · [Architecture](architecture.md) · Every architecture rule is an error (`docs/arch.toml`): the detail screens, the event's info page and Options' event rows draw their sections through the one renderer (`ScreenComponentView` with `Component.screen` and `DetailHost`), images load in `data/ImageLoader.kt` (no HTTP in `ui/`), the API version reaches Options through `EventRepository`, request bodies moved to `ApiRequests.kt` (outside `dto-fields-defaulted`), and the device-zone and image-fetch exceptions are allow-listed with their reasons.
- 2026-12-02 · [CI and store](ci-and-store.md) · "See it work" story captures: `store-screenshots.yml` gets a `story` input (never uploads to Play) that captures attnd-web's story states at a story clock; the clock rebases the DEMO bundle in memory (`StoryClock`, the same cases as iOS) rather than moving the emulator's clock, which only lock-screen steps set for the big clock; element boxes come from `uiautomator dump` with test tags as resource ids.
- 2026-12-02 · [Architecture](architecture.md) · attnd-web's platform connection graph (`../Attnd-Web/docs/system/platform-graph.md`) scans this app (`@SerialName` DTOs and ApiMapper → API fields, composables → the properties they read); where a scan can't see a field a composable is handed, a `// graph: reads <key path>` comment says it (first: `HoursSection`), checked by attnd-web's `graph-annotations` rule.
- 2026-12-03 · [CI and store](ci-and-store.md) · The story captures add each screen in night mode (`<step>.dark.png`) and use the `launch`, `map` and `location` screens for the join, map and organizer phone steps (location granted on `launch` so the nearby list shows without a prompt).
- 2026-12-03 · [CI and store](ci-and-store.md) · The main screens carry test tags with `// graph:` comments for the platform graph (any `<screen>.<element>` tag is reported), `store-screenshots.yml` gains a manual `screens` capture (light only, artifact `screens-android`) that attnd-web's deploys join to the graph, and the story's location is passed quoted (Taco Row was split at the space, so the `location` step showed the Places list).
- 2026-12-08 · [CI and store](ci-and-store.md) · The customer journey's Android participant (`scripts/journey/`, run by attnd-web's `journey.yml`): a host-side adb driver (`uiautomator dump`, `input`, `screencap`, Python standard library) rather than an instrumented test, so the run key never reaches the phone, the run API is followed between taps and a dry run works without an emulator; the debug and dev builds take dev.attnd.app join links (their own manifests, `JoinLinks` reads both hosts), which dev events need.
