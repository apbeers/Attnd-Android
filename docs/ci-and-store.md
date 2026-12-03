---
kind: reference
summary: Build and test commands, CI pipeline, the store listing and screenshot workflows, release.
read-when: building, testing, changing CI or the Play listing
owns:
  - ".github/workflows/**"
  - "scripts/**"
  - "store/**"
  - "run_tests.command"
  - "build_release.command"
  - "commit_and_push.command"
  - "app/src/test/java/com/arcu/attnd/unit/**"
  - "docs/release-setup.md"
  - "app/src/main/java/com/arcu/attnd/domain/ScreenshotRequest.kt"
shared:
  - system/ci-pipelines.md
---
# Building, testing, CI and the Play listing

## CI/CD (`.github/workflows/android.yml`)

**Lean mode now (private repo minutes):** the pipeline never runs on push or pull requests; it runs only when started by hand (Actions → Android → Run workflow) and only when the owner asks for an Android build. The integration matrix additionally needs the repo variable `CI_FULL=true`. Full pipeline below and how to restore it: attnd-web `docs/system/ci-pipelines.md`.

| Trigger | What happens |
|---------|--------------|
| Every run | In parallel: **Architecture check** (Linux, seconds, no Gradle: `python3 scripts/arch/check.py --json arch-report.json` with `docs/arch.toml`'s rules, the docs check included as the `docs-check` rule; every rule is `error` since 2026-12-02, so any finding fails it; artifact `arch-report`, 14 days; how it works: attnd-web `docs/system/architecture-checks.md` → App rules), **Unit tests & lint** (`testDebugUnitTest lintDebug`, plus `assembleDebug` on pull requests; then `scripts/ci/lint_summary.py` prints lint's findings as warnings, never failing), **Integration · dev** (`dev.attnd.app`, secret `ATTND_API_KEY`) and **Integration · prod** (`attnd.app`, secret `ATTND_PROD_CI_KEY`, accepted for the DEMO event only): `testDebugUnitTest -PintegrationTests`, then `scripts/ci/junit_summary.py`. The integration jobs never gate delivery; prod is `continue-on-error` (a failure is a warning). A missing secret skips that job's tests |
| Push to `develop` | Also in parallel: **Signed bundle** (`bundleDev -x lintVitalDev`: the `dev` build type, against the `dev` environment's `ATTND_SERVER`; `app.aab` kept as the `android-bundle` artifact), then **Publish to Play internal testing** (Linux, `needs: [test, bundle]`, so failing unit tests block it) |
| Push to `main` | `bundleRelease -x lintVitalRelease` against `attnd.app`; the artifact also holds R8's `mapping.txt`, which the bundle job posts to attnd-web (`POST /api/diagnostics/symbols/`, `ATTND_PROD_CI_KEY`; a failure is a warning) → **Publish to Play production** (staged rollout if `PLAY_ROLLOUT` < 1), with the store listing text and the mapping (`edits.deobfuscationfiles`) in the same edit; every other track (internal, closed, open, custom closed tracks) gets the same version code in that edit (`--all-tracks`), so no track keeps an older build Play's target-API policy would flag. A testing track that is paused in Play Console may resume when it gets a release |

**Gradle caches**: every job restores `~/.gradle/caches` (including the Gradle build cache, `org.gradle.caching=true`) and `~/.gradle/wrapper` with `actions/cache`, keyed per job (`gradle-test-…`, `gradle-bundle-…`, `gradle-integration-…`) on the build files' hash plus the commit, falling back to the newest earlier cache; pushes save a fresh one (pull requests only read). The project's `.gradle/` (configuration cache) is never cached, so signing settings never land in a cache.

`play_publish.py`'s bundle mode takes `--mapping mapping.txt` and `--native-symbols <zip>` (both uploaded for the bundle's version code before the commit). Docs-only commits (`*.md`) don't run the pipeline; a newer push to `develop` cancels the older run (`main` never cancels). Gradle: parallel, build cache, configuration cache, 4 GB heap (`gradle.properties`). Publishing uses `scripts/ci/play_publish.py` (Play Developer API v3, service-account JWT) — no third-party actions or Gradle plugins. Release builds never contain the static API key. Server host: `ATTND_SERVER` → `BuildConfig.ATTND_SERVER` (default `attnd.app`). Setup checklist: `SETUP.md` in attnd-web.

## Building

```bash
./gradlew assembleDebug        # debug
./gradlew bundleDev            # dev (release-signed, not minified; requires signing.properties)
./gradlew assembleRelease      # release (requires signing.properties); or ./build_release.command
```

## Running Tests

```bash
./gradlew test                 # unit tests only; or ./run_tests.command
ATTND_IT_SERVER=dev.attnd.app ATTND_IT_KEY=… \
  ./gradlew testDebugUnitTest -PintegrationTests   # live API tests only
```
Unit tests are pure JVM (domain + data/api) and never include `com.arcu.attnd.integration` (`app/build.gradle` excludes it unless `-PintegrationTests` is passed, which then runs only that package, never up to date or from the build cache).
The live tests are pure JVM too and go through the app's real client (`UrlConnectionHttpClient` → `AttndApi` → `ApiMapper`). Server and key come from the environment (`ATTND_IT_SERVER` host or `https://` origin, `ATTND_IT_KEY`; not from `local.properties`/`BuildConfig`); without either they are skipped. They only use the **DEMO** event (attnd-web `load_demo_event`: 18 locations, 51 schedule items, 4 sent notifications + 2 scheduled ones sent later, happening now; API-010 lower-case tags, 2–6 on everything; "Set time change" is the only urgent notification) and cover app-status, lookup/auth (401, re-attest retry), bundle ETag/304/404, join/leave, devices (never `"push_token": ""`), usage (bad entries → 200 with `accepted: 0`), the retired-version 410 and lossless decoding. Device ids are `ci-android-<GITHUB_RUN_ID>-<random>`; every joined device leaves in `@After`. If the DEMO facts change, update the iOS, Android and web suites together.

## Store listing (`store-text.yml`, `store-screenshots.yml`)

The Play listing is generated, not edited in Play Console. Text lives in `store/en-US/`: `title.txt` (≤ 30), `short_description.txt` (≤ 80), `full_description.txt` (≤ 4000), `release_notes.txt` (≤ 500, used by `android.yml` releases unless the `RELEASE_NOTES` repo variable is set) and `captions.txt` (`screen=caption`, one screenshot per line in listing order, 2–8 lines, two short lines of text at most; Home first, the `locations` list is left out to stay within 8).

Two **manual-only** workflows (they never run with normal builds), plus the release:

| Workflow | What it does | Time |
|----------|--------------|------|
| `store-text.yml` ("Store listing text") | Validates `store/en-US` text; with **upload** (default on) replaces the en-US title/descriptions on Play and commits | ~1 min, Linux |
| `store-screenshots.yml` ("Store screenshots") | Emulator screenshots + feature graphic + icon → `store-listing` artifact; with **upload** (default off) replaces the Play images only | ~20–30 min |
| `android.yml` on `main` | The production release also publishes the listing text, in the same Play edit | — |

- **When the user asks Claude to "update the store listing / screenshots"**: dispatch the workflow(s) on ref `main` with the GitHub MCP `actions_run_trigger` (`run_workflow`, `workflow_id` `store-text.yml` / `store-screenshots.yml`, inputs `upload: true`), follow the run, download the `store-listing` artifact and show the user the images. Listing and image uploads go live for everyone after Google's review — confirm with the user before uploading if they only asked for a preview. Manual runs need the workflow file on the default branch (`main`).
- **Title policy** ([Play metadata guidance](https://android-developers.googleblog.com/2021/04/updated-guidance-to-improve-your-app.html)): the store title is "Attnd: Event Maps & Schedules"; the launcher label (`app_name`) stays "Attnd". No emoji, ALL CAPS, ranking/price/promotional words ("best", "#1", "free", "new", "sale", …) or keyword stuffing anywhere in the listing. `play_publish.py --listing store/en-US --check` enforces lengths and these rules offline; run it after editing the text.
- **Screenshot mode** (debug builds only, `domain/ScreenshotRequest.kt`): `adb shell am start -n com.arcu.attnd.debug/com.arcu.attnd.MainActivity --es attnd_screenshot <launch|home|map|locations|location|schedule|notifications|assistant|live>` (optional `attnd_screenshot_event`, default `DEMO`; `attnd_screenshot_location`, default "Main Stage"). It joins the event through the normal lookup/join path and shows that screen with no launch screen flash, update banner/screen, Demo pill, offline notice, snackbar, usage counts, log uploads or perf counts; My schedule, the Ask Attnd chat and its conversation live in memory only (`ScheduleStore.useMemory`, `PlanStore.useMemory`), never stored. Two kinds of screens (`ScreenshotRequest.current`):
  - **Tab screens** (`map`, `locations`, `location`, `schedule`, `notifications`): today's tabs without Home (Map / Locations / Schedule / Updates, `DisplayConfig.legacyLayout`, `AppUiState.legacyTabs`), the built-in screens and no My schedule; the map shot fits every pin without clustering.
  - **`home`, `assistant`, `live`**: the app as it is now: Home first with the event's tab layout and its `home` layout (API-024), the Ask Attnd button, and a My schedule seeded in memory (`ScreenshotRequest.seed`: the item on now, the next ones that don't overlap, three in all, plus two places without a time). `home` shows the Home tab. `assistant` opens Ask Attnd over Home with "What's up next?" (the rule-based router's timeline; "now" can be empty before the gates open) and "Plan the rest of my day" (the planner with the plain rules, previewed as a proposal card, nothing applied); it never needs Gemini Nano, which the emulator lacks. `live` posts the Live Update for the event over Home (`LiveUpdateController.screenshot`: whatever Follow says, no reminders, urgent mode or alarms; on its own DEFAULT-importance channel `live_update_screenshot`, still silent, created only for this shot, because the normal LOW channel counts as silent and the lock screen hides it); the script then turns the screen off and on and captures the lock screen, where it shows under the clock (no Quick Settings, and silent notifications such as the emulator's own stay hidden).
  Keep it working when changing navigation, join, Home, Ask Attnd or the Live Update (`ScreenshotRequestTest`).
- **"See it work" story captures** (attnd-web docs/web/see-it-work-story.md): `store-screenshots.yml` with input **story** (never uploads to Play; the dev environment) downloads attnd-web develop's home/story/apps.json (generated from the story files) and runs `screenshots.sh` with `STORY_PLAN`: each `android` entry is a screenshot-mode screen with `--es attnd_story_clock 13:00 --es attnd_story_opens 10:30`. `StoryClock` (`domain/`, iOS's test cases in `StoryClockTest`) rebases the bundle in memory through `EventRepository.presentBundle` (every bundle the app sees, so the Live Update and Ask Attnd too; the saved copy stays the server's): every time moves and the event's zone becomes a fixed offset, so the first day opens at `opens` and "now" reads the clock; updates not sent by then are dropped; the Schedule tab's "Times shown in" note is left out for that stand-in zone. The demo-mode status bar shows the clock; lock-screen steps also set the device clock (`set_clock`). Story screens (`ScreenshotScreen`): `home`, `live` (the Live Update on the lock screen), `walk` (the Map tab on `attnd_screenshot_location` with its card and walk: the only screen that tracks the position, `LocalScreenshotPosition`; the script grants location and puts the emulator ~250 m away with `emu geo fix`), `urgent` (Home with the story's urgent update "Gates moved to Lot B" sent 2 min earlier), `wrap` (the Live Update on the lock screen with My schedule = the day's last ended sets, `ScreenshotRequest.wrapSeed`; the Live Update shows that ended day, `LiveUpdateController.screenshotSummary`: "That's a wrap for today"), `heart` (the Schedule tab with My schedule seeded), `ask` (Ask Attnd answering "Tacos near the main stage", the rules). Output `build/story/android/<track>/<step>.png`, .elements.json (`scripts/ci/story_elements.py` from `uiautomator dump`: in screenshot mode test tags are resource ids; Home's sections are `home.<type>`, the map card `map.card`, the lock screen's first notification row `live.activity`; percent of the screenshot) and .mp4 (`screenrecord`, a few seconds) → artifact `story-android`.
- **Screenshot pipeline**: builds the debug APK against the dev server (`ATTND_API_KEY` repo secret, `MAPS_API_KEY`) with `-PstoreScreenshots`: package `com.arcu.attnd`, signed with the upload key (`ANDROID_KEYSTORE_*`), because the Maps key only accepts the real app's package and certificates (otherwise the map is blank); the APK never leaves the emulator. It boots a headless `android-37.0;google_apis;x86_64` emulator (Pixel 9 Pro XL profile, KVM, emulator system libraries such as libpulse installed by the script, demo-mode status bar at 9:41) and captures `build/screenshots/raw/<screen>.png` (`screenshots.sh`: `pm clear` before each screen; `assistant` must show "Ask Attnd"; for `live` it grants `POST_NOTIFICATIONS`, sets the device clock to `LIVE_CLOCK` (09:41) today in `LIVE_ZONE` (America/Chicago, the DEMO event's) before the app starts (auto time off, `cmd alarm set-timezone` / `set-time`, `adb root` + `date` as the fallback; a warning if it didn't take) and restores it after the capture, waits up to `LIVE_WAIT_SECONDS` (30) for notification 7001 in `dumpsys notification`, sets the lock screen to show notifications but not silent ones (`lock_screen_show_notifications` 1, `lock_screen_allow_private_notifications` 1, `lock_screen_show_silent_notifications` 0), sends `KEYCODE_SLEEP` then `KEYCODE_WAKEUP` (no PIN, so the lock screen stays up), captures it, then wakes and `wm dismiss-keyguard`s for the next screen); `compose_screenshots.py` makes 2160×3840 phone screenshots (purple gradient, caption, framed screenshot), the 1024×500 feature graphic and the 512×512 icon (from `drawable-nodpi/attnd_logo.png`) in `build/store/`.
- **`play_publish.py`**: `--listing DIR` (text), `--images DIR` (+ `--images-only`), or an `.aab` with `--listing` (release + text in one edit). A commit withdraws anything already in review and resubmits it together. Use `--not-for-review` if Play requires changes to be sent from the Console (after a rejection). `--draft` (android.yml's **play_draft** input) commits a draft release only, without the listing text and without `changesNotSentForReview`: Play refuses that parameter for this app ("Changes are sent for review automatically"), so listing text and images can't be held back; a draft release itself is never reviewed or rolled out until someone starts it in Play Console.
- **Managed publishing is off**: changes Google approves (releases, listing text, images) go live on their own. With it on, approved changes wait for **Publish** in Play Console (Publishing overview), which the API can't press. The CI service account has release and **Manage store presence** permissions.
- Python for CI scripts runs in a venv (Pillow, `pyjwt[crypto]`); `__pycache__/` is git-ignored.

## Release

See `docs/release-setup.md` for Play Store upload instructions.
