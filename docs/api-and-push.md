---
kind: reference
summary: The v2 calls, refresh rules, preview phones, website link, authentication, join errors, FCM push handling, App Links.
read-when: changing API calls, refresh / polling, push handling, authentication or deep links
owns:
  - "app/src/main/java/com/arcu/attnd/data/api/**"
  - "app/src/main/java/com/arcu/attnd/data/net/**"
  - "app/src/main/java/com/arcu/attnd/data/attest/**"
  - "app/src/main/java/com/arcu/attnd/data/AttestedTokenProvider.kt"
  - "app/src/main/java/com/arcu/attnd/data/InstallReferrer.kt"
  - "app/src/main/java/com/arcu/attnd/data/PreviewPoller.kt"
  - "app/src/main/java/com/arcu/attnd/push/**"
  - "app/src/main/java/com/arcu/attnd/domain/JoinLinks.kt"
  - "app/src/debug/AndroidManifest.xml"
  - "app/src/dev/AndroidManifest.xml"
  - "app/src/main/java/com/arcu/attnd/domain/JoinErrors.kt"
  - "app/src/main/java/com/arcu/attnd/domain/LiveUpdates.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PreviewPhone.kt"
  - "app/src/main/java/com/arcu/attnd/domain/OpenLinks.kt"
  - "app/src/main/java/com/arcu/attnd/domain/WebLinks.kt"
  - "app/src/main/java/com/arcu/attnd/domain/AppUpdate.kt"
  - "app/src/main/java/com/arcu/attnd/domain/ServerSwitch.kt"
  - "app/src/main/java/com/arcu/attnd/domain/EventTime.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Models.kt"
  - "app/src/main/java/com/arcu/attnd/domain/EventContext.kt"
  - "app/src/test/java/com/arcu/attnd/integration/**"
shared:
  - system/overview.md
  - system/auth-and-links.md
---
# API, auth, push and links (Android)

## API (v2)

Base `https://attnd.app/api/v2/` — see attnd-web `API_V2.md`.

| Call | Use |
|------|-----|
| `GET events/nearby/?lat&lng` | Launch screen "Find nearby events" |
| `GET events/lookup/?q=` | Event code / exact name (QR codes, App Links, referrer) |
| `GET events/<id>/bundle/` | Everything shown; `If-None-Match` → `304`; `X-Device-Id` header |
| `POST events/<id>/join/` | `{device_id, platform, push_token, app_version, preview_token?}` (API-026: `preview` in the answer) |
| `GET events/<id>/changes/?since=` | API-026 preview phone long-poll while resumed |
| `POST events/<id>/leave/` | `{device_id}`; queued in `DevicePrefs.pendingLeaves` and sent at once, at launch and after every successful refresh until the server accepts it (404 / 400 drop it too); rejoining the event drops it (`EventRepository.sendPendingLeaves`) |
| `POST events/<id>/assistant/reports/` | API-033 "Report this answer" (`EventRepository.reportAnswer`): `{answer, question?, reason?, note?, device_id, platform, app_version}`, one retry on a network error, nothing queued; `assistant.report` logged (never the text). See `docs/features/assistant.md` |
| `POST devices/` | On launch and when push token / notification preference changes; `push_token` whenever there is one (omitted, never `""`, without one), `subscribed` = the opt-in |

Bundle refresh (API-007): live updates are **push-driven**. A `content_updated` push refreshes silently after a random delay (0…`jitter_ms` when the push sends it, API-026, clamped to 60 s, 0 = at once; else 0–10 s), only when its `content_version` is newer than the bundle's (`EventRepository.onContentUpdated`, works in the background too). Also on join, when the app is resumed, on pull-to-refresh, and a poll while the activity is resumed and an event is joined (`EventViewModel.foregroundSync`; conditional GET, usually `304`): a **5-minute safety poll** when the server has this device's push token (`EventRepository.hasPushToken`), otherwise **every 60 s** (no Firebase config, no Play services, token fetch or registration failed), and after failed refreshes a **retry backoff** instead: 15 s, doubling to at most 5 min, ±20 % random jitter, reset by any success (`LiveUpdates.pollIntervalMs` → `RetryBackoff.refreshRetryMs`, the same constants as iOS; `EventRepository.refreshFailures`). Pull to refresh, pushes and joins never wait for it. **Network tidy-ups** (iOS, Nov 22): `app-status/` once per launch, then at most hourly; `POST devices/` only when the token, opt-in or joined event changed since the last registration the server accepted this launch (or it failed); foreground and poll refreshes are skipped within 15 s of a successful fetch (pushes, pull to refresh and joins always go). After every successful refresh `retryPendingServerWork` sends queued leaves and a failed device registration. Polls and push refreshes use `refresh(silent = true)` (no spinner); at these intervals the offline notice appears after the first failed poll (`LiveUpdates.failuresBeforeOfflineNotice`; any success clears it) and reads "Offline · last updated 2:14 PM" (last successful refresh, device time zone and 12/24-hour setting). A `404` on the bundle clears the event and returns to the launch screen.

**Preview phones (API-026)**: the console's **Preview on my phone** QR is the join link with `?preview=<token>`. A join link (App Link, scanned QR, pasted link; `JoinLinks.previewToken`: join links only, letters / digits / `-_.:`, ≤ 512) sends it once as `preview_token` with `join/` (never logged or shown: `Redact` masks `preview=` / `preview_token=` and drops `*token*` fields). `preview: true` in the answer makes this the event's preview phone (`EventRepository.previewEventId`, `DevicePrefs.previewEventId` in the non-backed-up device file); it ends on leaving, switching, a 404 or `preview: false` (a 4th preview phone joins as an ordinary attendee; an answer without the key keeps it). While the activity is resumed (`MainActivity`'s RESUMED block → `EventViewModel.previewSync` → `PreviewPoller`, never in screenshot mode) it long-polls `GET events/<id>/changes/?since=<content_version>` (`X-Device-Id`): changed or newer → `refresh(silent, source = "preview")` at once (15 s wait if that didn't move the version), else wait `retry_after` (≤ 3,600 s), errors 15 s, `preview: false` → stop (`PreviewPoll.next`). A green **Instant updates on** pill joins `EventStatusPills` meanwhile. Tests: `PreviewPhoneTest`.

**Event website (API-016)**: `event.website_url` (the organizer's Attnd Studio site, or null) → `Event.websiteUrl` via `WebLinks.httpsUrl` (missing, null, blank, non-`https` or host-less → null). When set, `EventInfoCard` (Options' event card and the search screen's event detail) shows a **Website** button that opens it with `Intent.ACTION_VIEW` + `CATEGORY_BROWSABLE` (the browser, never a WebView; nothing from the app is sent to it). Not on the top bar, so store screenshots don't change.

Models tolerate missing and unknown keys everywhere. Coordinates may be `null`: never pin those, and never treat `0,0` as real (`GeoPoint.of`). Schedule items may have no location ("General"). All times are shown in the event's `timezone`.

## Authentication

`Authorization: Bearer <token>`:
1. **Play Integrity JWT** — from `/api/v1/attest/android/` after verifying a Play Integrity token (production).
2. **`BuildConfig.ATTND_API_KEY`** — static fallback for dev/debug/emulator builds, from `local.properties` or the `ATTND_API_KEY` environment variable. A debug build without one uses `AttestedTokenProvider.debugKey`: `journey_api_key` in the device file (`DevicePrefs.journeyApiKey`), which only attnd-web's customer journey writes (its APK is built keyless so nothing it caches holds the key; `docs/ci-and-store.md`).

On a 401 the stored JWT is invalidated and the request is retried once after re-attesting (`AttndApi.send`). After an attestation failure Play Integrity is not asked again for 10 minutes, then 20, 40 and at most 1 hour while it keeps failing (`RetryBackoff.attestRetryMs`); requests in between (and their 401s) get no token at once, without a nonce or a Play Integrity call. Only a successful attestation resets it; a 401 never does. The count and time of the last failure live in the attestation preferences file (`AttestationManager`, so a restart doesn't reset them), which, like the JWT, is excluded from backup and device transfer.

**Lenient decoding**: every response and the stored bundle decode through `LenientJson.decode`: when the strict decode fails on a type error, the JSON is walked against the DTO's descriptor and each value of the wrong JSON type is dropped (a field falls back to its default, a list element to null and is skipped), then decoded again, logged as `error.caught` (`parse_bundle.lenient` / `decode.lenient`, warning). So one wrongly typed field never fails the bundle, as on iOS (`lenient`, `lossyArray`). Malformed JSON still fails. Tests: `LenientJsonTest`.

**Join errors** (API-025): an error answer's JSON `error` / `message` ride on `ApiException` (`AttndApi.errorOf`, lenient). An unpaid event's free limit answers `409 event_full_free`; the launch screen shows the server's message (written for attendees; `JoinErrors.message`, ≤ 300 chars, else a fallback), the device isn't registered and the app doesn't retry. Tests: `JoinErrorsTest`.

## Push Notifications (FCM)

`push/AttndMessagingService`:
- `onNewToken` → `POST devices/`.
- data `type=notification` → shows a notification on channel `event_updates` (tapping opens the Notifications tab at `notification_id`) and refreshes the bundle (silent).
- data `type=notification` + `priority=urgent` (API-011: data-only, Android priority high, TTL 12 h, `title`/`body`/`notification_id`/`event_id` in `data`, sent to every device in the event with a token) → `LiveNotifications.showUrgent` on channel `urgent_updates` (**Urgent announcements**, IMPORTANCE_HIGH) whenever `POST_NOTIFICATIONS` is granted, **even if the in-app opt-in is off**; tap → Updates at that notification (`notification_open` counted); the bundle is refreshed and the Live Update switches to urgent mode (`LiveUpdateController.onUrgent`). While the app is open for that event it is posted silently (no heads-up or sound; the shade keeps it) and shown as the red in-app banner for 10 s, like iOS. We never send `live_activity_token` (iOS only).
- data `type=content_updated` (`event_id`, `content_version`; FCM data values are strings) → `EventRepository.onContentUpdated`: silent refresh after a random delay (0…`jitter_ms`, API-026; else 0–10 s) if the version is newer (API-007). The server sends it to **every** device in the event with a token, opted in or not (debounced, collapsible, normal priority).

The FCM token is always fetched and sent with `POST devices/` at launch (and with join) when Firebase is configured, whatever the opt-in; data messages need no permission. Visible notifications are opt-in from **Options**, which requests `POST_NOTIFICATIONS`; the preference is sent as `subscribed`. A token the server hasn't confirmed is re-sent from the foreground poll loop.

**Setup** (not in the repo):
1. Create/choose a Firebase project and add Android apps `com.arcu.attnd` **and** `com.arcu.attnd.debug` (the google-services plugin fails a variant whose package is missing).
2. Download `google-services.json` to `app/google-services.json` (git-ignored). In CI, write it from a secret before building.
3. Give the attnd-web backend an FCM HTTP v1 service account (Firebase console → Project settings → Service accounts) so it can send pushes.

Without `google-services.json` the build still succeeds; the plugin isn't applied, Firebase is never initialised, and the app skips all push code paths.

## Deep Linking

- **App Links**: `https://attnd.app/join/<code>/` opens the app (`/.well-known/assetlinks.json` is served by attnd-web). `MainActivity` hands the code to the ViewModel, which looks it up, leaves any current event and joins the new one. Shared plans `https://attnd.app/p/<code>/<payload>` (API-015, same filter) join the event and show the plan in the assistant.
- **Dev links**: the dev server's events link to `https://dev.attnd.app/join/<code>/` and `/p/…` (attnd-web `attnd/links.py`). The `debug` and `dev` builds (both talk to dev) add that host's filter to `MainActivity` (`app/src/debug/AndroidManifest.xml`, `app/src/dev/AndroidManifest.xml`; release builds never have it); dev's assetlinks.json names `com.arcu.attnd`, so the `dev` build verifies, and a `debug` build (`.debug`, debug key) opens them once the user (or the customer journey: `pm set-app-links-user-selection`) allows the domain. `JoinLinks.parseJoinCode` reads both hosts (`PlanShare.LINK_HOSTS`, as iOS reads any host's `/join/` path), so a dev QR code or pasted dev link joins too; the scheme, host and `join` are read in any case (an all-caps QR code, or a link typed into the launch screen's code field, which capitalises: attnd-web `docs/system/auth-and-links.md` → Join links in the apps; `JoinLinksTest`). There is no `attnd://` scheme on Android: the website's "Open in Attnd" button is Chrome's `intent://…;package=…;end` link (attnd-web `open_in_app_links`).
- **Attended customer-journey runs** (dev and debug builds talking to a test server only, never production; attnd-web `docs/system/journey.md` → Attended runs): a join link with `?journey=<token>` (24 hex, `JoinLinks.journeyToken`) that joins keeps the token (`DevicePrefs.journeyAttendToken`, device file) and posts `device.joined`; from then on every push posts `device.push` (type, priority), an urgent one `device.urgent` and, once the Live Update switched to urgent, `device.live` (`AppGraph.journeyMark` → `AttndApi.postJourneyMark`: `POST /journey/api/attend/<token>/marks/` on the same server, no bearer token; logged as `lifecycle.journey_mark`, never retried). The QR on the run's attend page is that link, so the owner's own phone with a dev or internal-testing build reports to the run.
- **First install via QR → Play Store**: on first launch with no event, the Play Install Referrer (`event_code=<code>`) is read once and the app joins directly, skipping the home screen.
