---
kind: reference
summary: Kotlin + Compose, Material 3 Expressive, the allowed libraries, SDK levels, toolchain, build types, edge-to-edge and the splash screen.
read-when: adding a dependency, changing SDK levels, build types, Gradle or the theme
owns:
  - "build.gradle"
  - "settings.gradle"
  - "gradle.properties"
  - "gradle/**"
  - "gradlew"
  - "gradlew.bat"
  - "app/build.gradle"
  - "app/proguard-rules.pro"
  - "app/.gitignore"
  - ".gitignore"
  - ".idea/**"
  - "app/src/main/res/**"
  - "app/src/main/AndroidManifest.xml"
  - "scripts/dev/**"
  - "version.properties"
  - "attnd-logo.png"
  - "app/playstore_icon.png"
  - "upload_certificate.pem"
  - "app/src/main/java/com/arcu/attnd/ui/theme/**"
  - "app/src/main/java/com/arcu/attnd/util/**"
shared:
  - system/overview.md
---
# Android stack and dependencies

## Tech Stack & Dependency Policy

**No third-party libraries.** Allowed: the Kotlin stdlib and kotlinx (coroutines, serialization), AndroidX/Jetpack, and the Google first-party SDKs the app genuinely needs. Do not add Retrofit, OkHttp, Gson, Coil, etc.

Gradle dependencies, the Gradle wrapper and GitHub Actions are upgraded by attnd-web's weekly maintenance run (`docs/ops/weekly-maintenance.md`); there is no .github/dependabot.yml (no Dependabot version updates). Dependabot security alerts still apply.

- **Kotlin** with **Jetpack Compose**, **Material 3 Expressive** (`androidx.compose.material3` **1.5.0** from the Compose BOM 2026.12.00: `MaterialExpressiveTheme` + `MotionScheme.expressive()`, `TopAppBar`, `FloatingActionButton` + `ExpandedFullScreenSearchBar` + `SearchBarState`, `ShortNavigationBar` / `WideNavigationRail` via `NavigationSuiteScaffold`, `VerticalFloatingToolbar`, `ButtonGroup`, connected `ToggleButton`s, `LoadingIndicator` / `ContainedLoadingIndicator`, `LinearWavyProgressIndicator`, the `ListItem(content = …)` overloads) and **Material3 adaptive** (`NavigationSuiteScaffold` 1.5.0, adaptive 1.3.0, all from the BOM; `ListDetailPaneScaffold`, `currentWindowAdaptiveInfoV2`)
- **ML Kit GenAI Prompt API** `genai-prompt` `1.0.0` (stable) — on-device Gemini Nano for the event assistant's model path and the planner's preference extraction, runtime-checked
- **Live Updates** (Android 16 promoted ongoing notifications; an ordinary ongoing notification on 13–15) through `androidx.core` 1.20.0 `NotificationCompat` (`ProgressStyle`, `setRequestPromotedOngoing`, `setShortCriticalText`), driven by inexact `AlarmManager.setWindow` alarms (see Planner & Live Update)
- **Networking**: `HttpURLConnection` + coroutines (`data/net/HttpClient.kt`)
- **JSON**: kotlinx.serialization (`ignoreUnknownKeys`, every field defaulted)
- **Images**: in-house loader (`data/ImageLoader.kt`: memory LruCache → disk `data/ImageDiskCache.kt` in `filesDir/images/` → HttpURLConnection; BitmapFactory decode; drawn by `ui/components/RemoteImage.kt`)
- **AndroidX lifecycle** ViewModel + `collectAsStateWithLifecycle`
- **Google Maps**: `maps-compose` + `maps-compose-utils` 10.0.0 (googlemaps first-party; needs minSdk 24+; marker clustering, `MarkerComposable` pins), Play Services location (fused location + `FusedOrientationProviderClient` compass)
- **Google Routes API v2** `computeRoutes` (WALK) over HttpURLConnection for walking routes on the map (`data/WalkRouter.kt`; same `MAPS_API_KEY`, see Glance)
- **CameraX + ML Kit** — QR code scanning
- **Google Play Integrity** — device attestation for API authentication
- **Play Install Referrer** — deep link on first install via Play Store
- **Play services Block Store** (`play-services-auth-blockstore`) — keeps the device id across a reinstall on the same phone (cloud backup off; see Architecture)
- **Firebase Cloud Messaging** — push (optional at build time, see below)
- **compileSdk**: 37 minor 2 (platform `android-37.2`, `compileSdk { version = release(37) { minorApiLevel = 2 } }`) — **targetSdk**: 37 — **minSdk**: 33 (Android 13, was 36). Lint's `NewApi` / `InlinedApi` are errors (`app/build.gradle` → `lint`), so anything newer than Android 13 needs a version check. The only checks today: Edge-to-edge (`MainActivity`: `WindowCompat.setDecorFitsSystemWindows(false)` below 35; Android 15+ is edge-to-edge by itself) and Live Updates (Options' "Live Updates are off" row and wording, Android 16; on 13–15 the same notification is an ordinary ongoing one, `NotificationCompat` drops the promotion). No `values-v*` splits, no core-library desugaring (`java.time` is native)
- **Toolchain**: Gradle 9.9.4, AGP 9.5.3, Kotlin 2.5.0, JDK 21 (any vendor: `gradle/gradle-daemon-jvm.properties` names no vendor; CI uses Temurin 21), build-tools 37.0.0. A fresh Linux container gets the SDK with `bash scripts/dev/setup_sdk.sh` (command-line tools, platform-tools, platform 37.2, build-tools into `~/android-sdk`, plus `local.properties` with `sdk.dir` and empty keys). Through a rate-limited proxy Maven Central may answer 429s: run Gradle with `--max-workers=1` the first time
- **Application ID**: `com.arcu.attnd` (debug builds: `com.arcu.attnd.debug`; the `dev` build type keeps `com.arcu.attnd`, which Play and `google-services.json` need)
- **Build types**: `debug` (local, `.debug` suffix, `BuildConfig.DEV = true`; server `dev.attnd.app` unless `ATTND_SERVER` is set, since production accepts only Play Integrity and an emulator debug build can only use the static `ATTND_API_KEY` = the dev server's key in `local.properties`; a 401 then says so); `dev` (`initWith(release)`: upload-key signed, Play Integrity, no static key, **not debuggable** (Play rejects debuggable bundles on every track), R8 minify, obfuscation and resource shrinking exactly as `release` (so a missing keep rule shows in internal testing first; crash stacks are retraced with the mapping CI uploads), `BuildConfig.DEV = true`) for `develop` → Play internal testing; `release` (R8 minify + resource shrinking, `DEV = false`) for `main` → production. `BuildConfig.UPLOAD_LOGS` is false only for `debug`: local debug builds never upload logs (as iOS's Xcode builds), `dev` builds do. `proguard-rules.pro` keeps the serializers of every `@Serializable` class and `SourceFile,LineNumberTable` (renamed to `SourceFile`) for retrace; Maps, ML Kit, Play services and Firebase ship consumer rules

Exact plugin and dependency versions live in the version catalog `gradle/libs.versions.toml`.

## Edge-to-edge and the splash screen

No `enableEdgeToEdge` and no `core-splashscreen` (Play's pre-launch report flagged the deprecated `Window.setStatusBarColor` / `setNavigationBarColor` / `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`, which those androidx libraries call inside). Android 15+ draws edge-to-edge by itself; on 13 / 14 `MainActivity` calls `WindowCompat.setDecorFitsSystemWindows(window, false)`, and the theme (`values/themes.xml`, `values-night/themes.xml`) makes the bars transparent, sets `windowLayoutInDisplayCutoutMode` `always`, light / dark bar icons, and the platform splash screen (`android:windowSplashScreenBackground` / `AnimatedIcon`, Android 12+). `AttndTheme` keeps the bar icons in step with the app's dark mode (`isAppearanceLightStatusBars` / `NavigationBars`). The minified release dex has no `setStatusBarColor` / `setNavigationBarColor` (checked with `dexdump`); don't bring either library back.

## API Key & Secrets Setup

`local.properties` in the project root (not committed):
```properties
ATTND_API_KEY=your_dev_key_here
MAPS_API_KEY=your_maps_key_here
```
Injected into `BuildConfig` / the manifest by `app/build.gradle`.

`signing.properties` for release signing (not committed):
```properties
STORE_FILE=path/to/keystore.jks
STORE_PASSWORD=...
KEY_ALIAS=...
KEY_PASSWORD=...
```

## Version Management

CI sets `VERSION_CODE=<run number>000` and `VERSION_NAME=2.0.<run number>` (always increasing, above the last manual build 224). `version.properties` is only used for local builds.
