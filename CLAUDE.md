# Attnd Android

Kotlin + Jetpack Compose app (Material 3 Expressive) that lets attendees follow a live event: Home, map, places,
schedule, updates, My schedule, the Ask Attnd assistant on Gemini Nano, and a Live Update. Phones and foldables only
(no tablets); minSdk 33, targetSdk 37. It consumes the Attnd REST API v2 served by **attnd-web**, and follows the iOS
app feature for feature (`docs/ios-parity-plan.md`).

## How it fits with the other repos: read attnd-web first

**attnd-web is the coordinating repo. This repo alone doesn't explain how the platform works.** Before working on a
feature, read in attnd-web (checked out next to this repo as `../Attnd-Web`; if it isn't there, add the repository
`apbeers/Attnd-Web` to the session and read it there):
- `../Attnd-Web/docs/system/overview.md`: how the server, iOS and Android work together (the bundle, pushes, offline,
  what is shared)
- `../Attnd-Web/API_V2.md`: the API contract (this repo has no copy) and `../Attnd-Web/API_CHANGES.md`: the tracker
- `../Attnd-Web/docs/shared/`: the rules this app and iOS both implement (search, glance and Live Update, My schedule,
  the assistant, logging) and `../Attnd-Web/docs/assistant_eval/`

This repo's `docs/` says how **Android** implements them and where it differs. Each doc's path-scoped rule (in
`.claude/rules/docs/`) names the shared spec next to it. iOS leads: when in doubt how something should behave, the iOS
code (`../Attnd-iOS`) and its docs are the reference.

## Working here

- **Keep the main chat free**: do the owner's requests in background sub-agents (builds, tests, CI and deploy waits, releases included); the main session plans, launches, answers and reports, and never sits waiting on a pipeline.
- `main` = production (default branch), `develop` = dev / Play internal testing. While there are no real users,
  commit and push straight to `develop` (no feature branches or PRs); merge `develop` → `main` to release.
- **API changes start in attnd-web**: don't build against API behaviour that isn't in `API_V2.md`. A feature that
  needs one gets a tracker entry, the server change and the contract there first. Implement what the entry's Android
  section says, put its id in the commit message (`API-003: …`), then tick this app's column in `API_CHANGES.md`.
- **Keep decoding lenient**: `ignoreUnknownKeys`, every DTO field nullable / defaulted, raw `JsonElement` where a wrong
  type must not fail the bundle (`data/api/`).
- **A change to a shared rule** goes into attnd-web's `docs/shared/` doc too, with the same unit-test cases on both
  apps; Android-only differences go in this repo's doc.
- CI runs on every push to `develop` and uploads to Play internal testing (like iOS → TestFlight), so batch commits
  and push when a change is ready to try; `main` runs only by hand, and a production release needs the owner's OK
  ([`docs/ci-and-store.md`](docs/ci-and-store.md)).

## Rules for code here

- **Before committing**, run `python3 scripts/arch/check.py --changed origin/develop` and fix the warnings in files you
  touched (rules in `docs/arch.toml`; `../Attnd-Web/docs/system/architecture-checks.md` → App rules).
- **No third-party libraries**: Kotlin stdlib and kotlinx, AndroidX / Jetpack, and the Google first-party SDKs the app
  genuinely needs (no Retrofit, OkHttp, Gson, Coil…). Versions in `gradle/libs.versions.toml`
  ([`docs/stack.md`](docs/stack.md)).
- **`domain/` is pure Kotlin** with JVM unit tests, no Android imports; shared rules get iOS's test cases.
- **Anything newer than Android 13 needs a version check** (lint's `NewApi` / `InlinedApi` are errors). No size or
  orientation resource qualifiers (fold / unfold is a resize, [`docs/features/foldables.md`](docs/features/foldables.md)).
- **Logging** through `AppLog` with `LogEvent` from the generated `domain/LogCatalogue.kt` (never edit it: add the event
  in attnd-web's catalogue, run its `scripts/logging/gen.py --android ../Attnd-Android`); every `catch` logs, rethrows
  or says `// Not logged: <reason>` (`LogLintTest`; [`docs/logging.md`](docs/logging.md)).
- **Times** in the event's time zone; coordinates may be null and `0,0` is unknown (`GeoPoint.of`).
- **Screenshot mode** stays working when navigation or join changes ([`docs/ci-and-store.md`](docs/ci-and-store.md)).
- A new Kotlin file goes into [`docs/files.md`](docs/files.md) (the docs check fails otherwise).

## Commands

```bash
bash scripts/dev/setup_sdk.sh                  # a fresh Linux container: Android SDK + local.properties
./gradlew testDebugUnitTest lintDebug          # unit tests + lint (first run behind the proxy: --max-workers=1)
./gradlew assembleDebug                        # debug build (com.arcu.attnd.debug, dev server)
python3 scripts/docs/check.py --write          # refresh generated doc parts, then check the docs
```

## Docs

Detail lives in `docs/` ([`docs/README.md`](docs/README.md)); the writing rules are attnd-web's
(`../Attnd-Web/docs/README.md` → Keeping docs true). **A change that alters behaviour updates the doc that owns the
file in the same commit** (`python3 scripts/docs/check.py --owner <path>`). Docs say how things work now; a decision
that changes something gets one dated line in `docs/decisions.md`. Run `python3 scripts/docs/check.py` before
committing (CI runs it too).

Read before working on:

<!-- generated:read-before -->
- `docs/api-and-push.md`: changing API calls, refresh / polling, push handling, authentication or deep links
- `docs/architecture.md`: changing app state, the repository, the view model, offline storage, usage counts or the device id
- `docs/ci-and-store.md`: building, testing, changing CI or the Play listing
- `docs/files.md`: looking for where something lives, or adding / renaming a Kotlin file
- `docs/ios-parity-plan-foldables.md`: planning foldable work or checking why a feature is left out on Android
- `docs/ios-parity-plan-phases.md`: picking up remaining Android parity work
- `docs/ios-parity-plan.md`: planning Android work that catches up with iOS
- `docs/logging.md`: logging, adding a log event, or changing uploads, exit reports or perf counts
- `docs/release-setup.md`: releasing by hand or changing signing
- `docs/stack.md`: adding a dependency, changing SDK levels, build types, Gradle or the theme
- `docs/features/assistant.md`: changing the assistant, its chat, tools, proposals or components
- `docs/features/foldables.md`: changing layouts, panes, navigation or anything posture-related
- `docs/features/glance.md`: changing glanceables, distances, the compass, walking routes, map pins or the updates badge
- `docs/features/my-schedule.md`: changing My schedule, the heart, proposals or the Undo history
- `docs/features/planner-and-live-update.md`: changing the planner, onboarding, the Live Update or reminders
- `docs/features/screens.md`: changing Home, details, layouts, the component renderer, theme, tabs or banners
- `docs/features/search.md`: changing search or the search sheet
<!-- /generated:read-before -->
