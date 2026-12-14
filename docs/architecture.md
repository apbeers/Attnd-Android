---
kind: reference
summary: EventRepository, offline images, EventViewModel and its controllers, usage reporting, device id, support info and permissions.
read-when: changing app state, the repository, the view model, offline storage, usage counts or the device id
owns:
  - "app/src/main/java/com/arcu/attnd/AttndApplication.kt"
  - "app/src/main/java/com/arcu/attnd/MainActivity.kt"
  - "app/src/main/java/com/arcu/attnd/OpenIntents.kt"
  - "app/src/main/java/com/arcu/attnd/data/EventRepository.kt"
  - "app/src/main/java/com/arcu/attnd/data/ImageDiskCache.kt"
  - "app/src/main/java/com/arcu/attnd/data/UsageReporter.kt"
  - "app/src/main/java/com/arcu/attnd/data/BlockStoreDeviceId.kt"
  - "app/src/main/java/com/arcu/attnd/data/PermissionsState.kt"
  - "app/src/main/java/com/arcu/attnd/data/prefs/**"
  - "app/src/main/java/com/arcu/attnd/domain/DeviceIdentity.kt"
  - "app/src/main/java/com/arcu/attnd/domain/UsageAggregator.kt"
  - "app/src/main/java/com/arcu/attnd/domain/SupportInfo.kt"
  - "app/src/main/java/com/arcu/attnd/domain/ImageCachePlan.kt"
  - "app/src/main/java/com/arcu/attnd/ui/EventViewModel.kt"
  - "app/src/main/java/com/arcu/attnd/ui/NavigationController.kt"
shared:
  - system/overview.md
---
# Android architecture

## Architecture

- **`EventRepository`** owns the joined event. `bundle: StateFlow<EventBundle?>` is the single source of truth; `sync: StateFlow<SyncState>` carries refresh progress and the last error. The raw bundle JSON is written to `filesDir/event_bundle.json` (atomic temp-file rename), so the app starts **offline** with the last content and refreshes in the background.
- **Offline images (API-007)**: `ImageDiskCache` (in `AppGraph`, on `appScope`) keeps the bundle's images in `filesDir/images/<sha256(url)>` (not the cache dir, so the OS doesn't purge them mid-event; excluded from backup by `res/xml/data_extraction_rules.xml`). `ImageLoader` (`data/ImageLoader.kt`; `RemoteImage` only draws what it loads, the UI never opens a connection) reads memory → disk → network through `ImageDiskCache` (`fetch` to disk, `downloadBytes` to memory); downloads go to a temp file and are renamed into place. After every applied bundle, after `restore()` and on a `304` (no-op once complete) the repository prefetches `ImageCachePlan.referencedUrls` (header/event logo, flyer unless it is a PDF, location images) 4 at a time; once every image has been attempted, files the bundle no longer references are deleted (new images first, a failed download keeps the old file). Budget ~300 MB per event, files > 15 MB are never stored (shown from memory). API-031 live Google place photos (`/img/places/<id>/`, `ImageCachePlan.isLivePlacePhoto`) are never prefetched or written to disk (Google's terms): `ImageLoader` keeps them in memory only. Leaving/switching events deletes them with the bundle. URLs are treated as immutable (an existing file is never re-downloaded). A PDF flyer is not cached (no FileProvider; it opens the URL in the system viewer).
- **`EventViewModel`** combines repository state with UI-local state into one `AppUiState` (phase LOADING / LAUNCH / EVENT, selected tab, join/nearby state, one-shot focus requests and messages). Screens receive state slices + callbacks only; they hold no app state (only UI state like search text). Since phase 2 of the parity plan it is split like iOS's `AppState` + controllers: UI-scoped `NavigationController` (pure Kotlin, `NavigationControllerTest`), `PlannerController`, `OnDeviceModelController` and the existing `AssistantController`, each with its own `StateFlow` that `uiState` combines; app-scoped `ScheduleController` and `PermissionsState` in `AppGraph`. The VM keeps joining, leaving, screenshot mode, sync, onboarding, settings and usage, and its public functions delegate, so the screens didn't change.
- **`UsageReporter`** (in `AppGraph`, runs on `appScope`) collects anonymous usage counts; `EventViewModel` records them with one-line `track(...)` calls, and `EventRepository` flushes it before leaving or switching events.
- Device ID: a random UUID (never a system identifier), used for join/leave/devices and as `X-Device-Id`. Never sent with usage counts. It survives a reinstall on the same phone (iOS `DeviceIdentity`, the Keychain there): `DeviceIdentity.resolve` takes the app's own copy (`DevicePrefs.storedDeviceId`), else Block Store's (`BlockStoreDeviceId`, `setShouldBackupToCloud(false)`, key `attnd_device_id`), else a new UUID, and whichever store lacks it gets it. `AttndApplication.onCreate` resolves it in the background (never on the main thread), and every reader waits for it (`DevicePrefs.deviceId()`, suspending: attestation, join, leave, devices, the bundle's `X-Device-Id`): only on an install's first launch is there anything to wait for, Block Store's answer (≤ 2 s); later launches read the app's own copy at once and fill Block Store when it lacks the id. Options → About & support shows the id once resolved (`DevicePrefs.storedDeviceId`). The id lives in its own prefs file `attnd_device.xml`, excluded from Auto Backup and device transfer (`data_extraction_rules.xml`), so two phones never share one (older builds' `attnd_prefs.device_id` is moved there once, `storage.prefs.migrated`); a debug build without a static key also reads the customer journey's `journey_api_key` from it, `DevicePrefs.journeyApiKey`). Not verifiable without a device + reinstall.
- **Decoded for later phases** (not shown yet; lenient, raw `JsonElement` in the DTOs so a wrong type never fails the bundle, `ContextMapper`, iOS rules 1:1): API-018 `context` on the event, locations and schedule items (API-030 `performers[].apple_music_url`, https `music.apple.com` or a subdomain only); API-023 `event.theme`; API-022 / API-031 `locations[].image_credit` / `image_attribution_url`; API-027 `bundle.live_activity`; `bundle.layout` → `EventBundle.layout` (`ScreenLayouts.decode`, phase 5b; drawn, see Server-driven screens).

### Usage reporting (API-005)

`POST events/<id>/usage/` with `{platform: "android", events: [{name, detail?, count, at}]}`, `at` = UTC start of the 5-minute window (e.g. `2026-11-14T16:05:00Z`). No device id or other identifier, never search text. `UsageReporter` aggregates per event in a `UsageAggregator`, sends at most every 60 s while there is data, when `MainActivity.onStop` runs (not on rotation) and before leave/switch; a failed batch is retried once on the next flush, then dropped; errors are swallowed.

| Metric | Where |
|--------|-------|
| `app_open` | `EventViewModel.foregroundSync` on the first resume after launch or after the app was backgrounded, while in an event |
| `tab_view` (`home`, `map`…`notifications`, `options`) | `EventViewModel` init: counted whenever the visible screen (or Options) changes, including the initial one; each tab sends its key (`TabLayout.usageName`, Home `home`), Ask Attnd sends nothing |
| `location_view` / `schedule_item_view` | `LaunchedEffect` in the Locations/Schedule detail panes, the search screen's details and the hidden-tab overlays → `onLocationShown` / `onScheduleItemShown` |
| `notification_open` | `MainActivity` notification-tap intent (`notification_id` extra) → `openNotifications(id)` |
| `search` | `SearchField` and the assistant's input bar (`rememberSearchReporter`, source `assistant`): on send or once the non-empty text settles for 1.5 s → `onSearch` |
| `refresh` | `EventViewModel.refresh` (pull to refresh only) |
| `location_heart` / `location_unheart`, `schedule_item_heart` / `schedule_item_unheart` (API-009, detail = id) | `ScheduleController` (`MyScheduleChange.metric`): the heart (`EventViewModel.toggleHeart` → `setLiked`), the assistant's like / unlike, add / remove / undo and applied proposals (`applyProposal` / `applyPlan`), only when membership changes (never a time / reminder change, the migration, a restore, rejoin or leave) |

### Support info (API-004)

Options → **Status** (what the pills say, or "Up to date · Updated 2:14 PM") and **Permissions** (phase 4, iOS `PermissionsSection`; `ui/screens/OptionsPermissions.kt`, rules `domain/PermissionRules.kt`): Location and Notifications with the system's status (`PermissionStatus.of(granted, askedBefore, rationale)`; "asked before" is remembered in `DevicePrefs.permissionAsked`, since Android has no "not determined"). Allowed → Attnd's own switch (the dot and walk times / the opt-in sent as `subscribed`); never asked (or Android may still ask) → the switch asks; denied → **Open settings** (`ACTION_APPLICATION_DETAILS_SETTINGS` / `ACTION_APP_NOTIFICATION_SETTINGS`). Re-read on every resume (`LifecycleResumeEffect`). On every new join, what Android already allows is turned on (`EventViewModel.applySystemPermissionsOnJoin`, never a prompt). Follow on Lock Screen is on by default (iOS, `PlanStore.follows`).

Options shows an "Internal test build" card when `BuildConfig.ATTND_SERVER != "attnd.app"`, and an **About & support** section from `AppUiState.supportInfo` (built in `EventViewModel`): version/code, build type, server, API version, Android version, device, event name/code/id/content version, last refresh (device time zone), the **support code** (first 8 characters of the device id, no dashes, upper case) and **Copy support info** (plain text including the full device id, via `LocalClipboard`).
