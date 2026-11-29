---
kind: reference
summary: How Android implements the glance rules: relative time, distance units, the arrow and heading, walking routes, glanceables, peek, updates badge, hearts, tags, urgent, screenshot mode.
read-when: changing glanceables, distances, the compass, walking routes, map pins or the updates badge
owns:
  - "app/src/main/java/com/arcu/attnd/domain/RelativeTime.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Geo.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Walking.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Glance.kt"
  - "app/src/main/java/com/arcu/attnd/data/DeviceSensors.kt"
  - "app/src/main/java/com/arcu/attnd/data/WalkRouter.kt"
  - "app/src/main/java/com/arcu/attnd/ui/components/Glance.kt"
  - "app/src/main/java/com/arcu/attnd/ui/MapTab.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/MapScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/LocationsScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/ScheduleScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/NotificationsScreen.kt"
  - "app/src/main/java/com/arcu/attnd/domain/MapCamera.kt"
  - "app/src/test/java/com/arcu/attnd/unit/RelativeTimeTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/GeoTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/WalkingTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/GlanceTest.kt"
shared:
  - shared/glance.md
  - shared/my-schedule.md
---
# Glance, distances, walking, hearts (Android)

The rules: [`../Attnd-Web/docs/shared/glance.md`](../../../Attnd-Web/docs/shared/glance.md). This doc says how Android
implements them. Pure rules in `domain/` with JVM tests (`RelativeTimeTest`, `GeoTest`, `WalkingTest`, `GlanceTest`,
`HeartsTest` on `unit/GlanceFixture.kt`: the shared cases, fixed now Sat 2:00 PM America/Chicago, en_US).

## Types

| Shared rule | Android |
|---|---|
| Relative time | `RelativeTime.relativeStart` / `forItem` / `forNearby` (long form = `showEnd`) |
| Distance units | `DistanceUnits.forRegion`, `DistanceFormat` (`format`, `spoken`, `formatMiles` for the server's `distance_miles`) |
| Arrow, compass point | `Geo` (`distanceMeters`, `bearingDegrees`, `arrowAllowed`, `compassPoint`, `unwrap`, `direction`), `Direction`, `CompassPoint`; `DistanceArrow` in `ui/components/Glance.kt` |
| Walking | `Walking` (`estimateSeconds`, `minutes`, `rowText`, `cardText`, `accept`, `shouldReroute`), `WalkRoute`, `EncodedPolyline`; `data/WalkRouter.kt` |
| Place line, pins, Now playing, progress | `Glance` (`nowAt`, `nextAt`, `pinSubtitle`, `locationLine`, `nowPlaying`, `progress`) |
| Badge, banner | `UnreadUpdates` (`unreadCount`, `banner`, `seenAt`) |
| Tags | `Tags.display` |
| Hearts | `Hearts`, `HeartStore`, `HeartButton` |
| Place disclosure, walk map | `PlaceEvents`, `PlaceWalkMap` in `domain/ScreenParts.kt` |

## How Android does it

- **Relative time**: schedule rows update every 30 s with `rememberNow`; also schedule detail (long form), location
  schedules, the peek and the launch screen's nearby events.
- **Heading** (`HeadingSource` in `data/DeviceSensors.kt`): `FusedOrientationProviderClient` (play-services-location
  21.4.0, 200 ms), falling back to the rotation-vector sensor (+ declination); both corrected for the display
  rotation. Runs only while a composable showing an arrow is visible and resumed (`rememberHeading`,
  `LifecycleResumeEffect`, reference counted). **Position**: `UserLocationSource` (fused, high accuracy, 5 s) likewise
  (`rememberUserLocation`); nothing without the location permission.
- **Map**: tapping a pin selects it (no info window) and shows `SelectedLocationCard` (now / next, distance + arrow,
  heart, Details, Directions → Google Maps). Pins are `MarkerComposable` / `clusterItemContent` with a live dot and
  the "Next 7:30" label.
- **Walking route** (`WalkRouter`): POST `https://routes.googleapis.com/directions/v2:computeRoutes`
  (`travelMode: WALK`) over `HttpURLConnection` with `X-Goog-Api-Key` = `MAPS_API_KEY`,
  `X-Goog-FieldMask: routes.duration,routes.distanceMeters,routes.polyline.encodedPolyline`, `X-Android-Package` and
  `X-Android-Cert` (SHA-1 of the current signing certificate, upper-case hex without colons, `AppSignature` via
  `PackageManager` signing info); `EncodedPolyline.decode` is our own, `Walking.parseDurationSeconds` reads "165s". A
  debug build the key's app restriction rejects gets the estimate. The Routes API must be enabled for the key
  (attnd-web `SETUP.md`).
- **Walk map on a place's detail**: `ui/screens/LocationDetail.kt` (`PlaceWalkMap.shows`).
- **Peek**: long-press a location or schedule row (`ListItem(onLongClick)`, cards `combinedClickable`) → `PeekSheet`
  (`ModalBottomSheet`: key info, Heart, Show on map, Open).
- **Updates**: the Updates navigation item has the unread badge (seen mark per event in `DevicePrefs`); the banner is
  `UpdateBanner` above the other tabs (dismissed id per event). Urgent updates use the error container, "Urgent" and a
  warning icon in the Updates list, the banner and the search detail. For the urgent push channel and the Live Update
  see `docs/api-and-push.md` and `docs/features/planner-and-live-update.md`.
- **Hearts** (My schedule's heart, `docs/features/my-schedule.md`): stored per event in `DevicePrefs`
  (SharedPreferences, included in Auto Backup) and kept after leaving. `EventActions` (`LocalEventActions`, provided in
  `AttndApp` around `EventShell`) carries hearts, the toggle and "Show on map" (`EventViewModel.showOnMap` →
  `mapFocusLocationId`) so rows don't thread them through every list.
- **Tags** arrive in `EventLocation.tags` / `ScheduleItem.tags`; **urgent** is `EventNotification.priority` (unknown →
  normal).
- **Screenshot mode** (`LocalScreenshotMode`): the shared exclusions; the Live Update and reminders stop through
  `LiveUpdateController.suspended`.

## Differences from the shared rules

- **No red urgent banner above every tab** (iOS's `UrgentUpdateBanner`): the urgent announcement shows in the normal
  update banner while unread and as the urgent card on Home (swiped away per event, `DevicePrefs.homeUrgentDismissed`,
  with Undo; it stays in Updates).
- **Urgent clock skew**: a send time up to 10 min in the future still counts (`LiveFollow.CLOCK_SKEW`; iOS 5 min).
- **Banner window** includes an update sent exactly 24 h ago (iOS: strictly less).
- **Whole numbers in distances** have no grouping separator ("1200 km").
