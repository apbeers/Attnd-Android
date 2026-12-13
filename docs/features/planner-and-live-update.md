---
kind: reference
summary: How Android implements the planner (Gemini Nano preferences, plan requests, scheduling), the onboarding cards and the Live Update (notification, texts, driving, reminders, urgent), and where it differs from iOS.
read-when: changing the planner, onboarding, the Live Update or reminders
owns:
  - "app/src/main/java/com/arcu/attnd/domain/Planner.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PlanSimilarity.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PlanRequest.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PlanCodec.kt"
  - "app/src/main/java/com/arcu/attnd/domain/LiveFollow.kt"
  - "app/src/main/java/com/arcu/attnd/live/**"
  - "app/src/main/java/com/arcu/attnd/ui/screens/OnboardingScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/PlannerController.kt"
  - "app/src/test/java/com/arcu/attnd/unit/PlannerTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/PlanRequestTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/LiveFollowTest.kt"
  - "app/src/test/java/com/arcu/attnd/unit/PlannerFixture.kt"
shared:
  - shared/planner.md
  - shared/live-follow.md
  - shared/my-schedule.md
---
# Planner, onboarding, Live Update (Android)

The rules: [`../Attnd-Web/docs/shared/planner.md`](../../../Attnd-Web/docs/shared/planner.md) (preferences, plan requests,
similarity, rules 1–20, onboarding), [`../Attnd-Web/docs/shared/live-follow.md`](../../../Attnd-Web/docs/shared/live-follow.md)
(what the Live Update follows and shows, urgent, reminders) and
[`../Attnd-Web/docs/shared/my-schedule.md`](../../../Attnd-Web/docs/shared/my-schedule.md). This doc says how Android
implements them. Pure rules in `domain/` with JVM tests on the shared fixture (`unit/PlannerFixture.kt`; `PlannerTest`,
`PlanRequestTest`, `LiveFollowTest`).

## Planner

- **Types**: `domain/Planner.kt` (`PlanPreferences`, `PlanPace`, `PlanConstraints`, `MealSlot`, `PlanOrigin`, `Plan`,
  `PlanDay`, `PlannedItem`, `MealBreak`; `Planner` with `plan`, `replan`, `dayCandidates`, `summary`, `changed`,
  `fingerprint`; `ADULT_TAGS`, `FAMILY_TAGS`); its KDoc lists rules 1–20. `PlanSimilarity.kt` (`TfIdfSimilarity`,
  terms from `SearchText.words` minus `SearchQuery.STOP_WORDS`). `PlanRequest.kt` (`prompt`, `parse`, `heuristic`,
  `merge`, `looksLikePlan`, `examples`). `PlanCodec.kt` reads an older build's stored plan once, for the migration.
  `ui/PlannerController.kt` runs it for the UI.
- **Offered** on phones that can run Gemini Nano (`checkStatus` AVAILABLE, DOWNLOADABLE or DOWNLOADING), never in
  screenshot mode (`PlanUiState.available`, like Ask Attnd and the onboarding plan card) except the Ask Attnd shot,
  which plans with the plain rules only (the emulator has no Gemini Nano).
- **Preferences from the model**: `OnDeviceAssistant.extractPreferences` sends `PlanRequest.prompt` (temperature 0,
  ≤ 320 tokens) with a plain `generateContent` (the typed / structured-output API needs the alpha `genai-schema`
  artifact) and `PlanRequest.parse` validates the JSON reply; `PlanRequest.merge` with the plain rules.
- **Similarity**: ML Kit's on-device `genai-embedding` exists only as 1.0.0-alpha1: not used, so both platforms compute
  the same plans.
- **UI**: Ask Attnd (`docs/features/assistant.md` → Plan tab). `PlanRequest.looksLikePlan` → `plan_make` → a proposal
  previewed in place; Apply adds it to My schedule. Nothing of the plan is stored.

## Onboarding

`OnboardingScreen` (cards `TourCard`, order from `tourCards`: the organizer's `OnboardingLayout`, else the built-in
ones): shown the first time an event is joined (`DevicePrefs.onboardingSeen`) and from Options → **Tour**; Skip on
every card, Back closes it. The location card asks for the location permission ("Allow location" / "Not now"); an
event without a map (API-034 `hasMap`) leaves it out, also of the organizer's list, and its intro and plan cards don't
mention the map or walking times; the
notifications card asks for `POST_NOTIFICATIONS` (granting turns on organizer pushes); the `lock_screen` card asks for
`POST_NOTIFICATIONS` first, then turns Follow on Lock Screen on. Plan chips open Ask Attnd with the plan as a proposal;
the question opens Ask.

## Live Update

`LiveFollow` (in `domain/LiveFollow.kt`) is iOS's `LiveActivityPlanner` / `ReminderPlanner` (`followDay`, `inputs`,
`decision`, `content`, `decorate`, `staleAt`, `urgent`, `endedToday`, `render`, `timeline`, `nextWake`, `reminders`);
the runtime is in `live/`.

- **Setting**: Follow on Lock Screen per event in Options (`PlanStore.follows`, default on). Needs
  `POST_NOTIFICATIONS`.
- **Inputs**: `LiveFollow.inputs` maps API-027 `live_activity.follows`; `FollowPlace` from My schedule's place entries
  with a time (`LiveFollow.places`).
- **Decorate** (`LiveFollow.decorate`): the organizer's buttons (`live_activity.buttons` → Skip / Map), `stale_text`,
  the empty hint, and **Leave now** while following My schedule: `LiveAssist.runningLate` for Next → title "Leave now
  for X · 8 min walk", chip "Leave"; logged `live.running_late`; a wake-up at the departure time.
- **Notification texts** (`LiveFollow.render`, absolute times; the chronometer counts down to Next or the gates):
  - urgent → its title (else "Urgent update") / body, chip "Urgent";
  - "That's a wrap for today" with "3 items in your schedule today" (or the event's name when following the day), half
    an hour after the day's last entry (`endedToday`), only while it is up;
  - before the gates: "Gates open 10:00 · First: X" / "Main Stage · 10:30 AM";
  - Now: "Now: X · Main Stage" / "At the event: X · Main Stage" with "Next 8:00 PM: Y · Trinity Stage" (the place only
    when it differs), "Free until 7:00 · Next: Y at Main Stage" or "Ends 8:30 PM";
  - else "Y at 7:00 PM" / "Main Stage · then Z";
  - header (`setSubText`) = the empty hint, else the event's name; chip "7:00" (Next's start, else Now's end).
- **Notification** (`LiveNotifications.showLive`): channel `live_update` (IMPORTANCE_LOW, never MIN), ongoing, silent,
  `setRequestPromotedOngoing(true)`, `setShortCriticalText`, `ProgressStyle` (`LiveFollow.timeline`: followed entries as
  segments in the theme accent, gaps `live_gap`, points at starts, progress = minutes since the first start; urgent →
  `BigTextStyle`), no colorize / custom views; manifest `POST_PROMOTED_NOTIFICATIONS`. Tap → urgent `update/<id>`,
  else Now's / Next's item (`schedule/<id>`) or timed place (`location/<id>`), none → `plan`. Actions: Skip (Next's
  item), Map (Next's, else Now's, place with a coordinate: `attnd-open://<e>/map/<location>`; only when the event has a
  map, API-034 `hasMap`, and shows the Map tab),
  Dismiss (urgent). Swiping it away = not reposted that day (`deleteIntent`). Options offers "Live Updates are off for
  Attnd. Turn on" when `canPostPromotedNotifications()` is false (opens
  `Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS`).
- **Start**: it appears at `startAt` (3 h before the first followed entry or the gates; `LiveFollow.decision`
  StartNow), from an alarm or a refresh (`EventViewModel.foregroundSync` refreshes on every resume), never earlier, in
  the foreground too (`LiveFollow.showsDay`); once up it keeps updating on its day (`LiveNotifications.isShowing`).
  The store shot always shows it.
- **Screenshot mode**: nothing is posted (`LiveUpdateController.suspended`) except in the Live Update store shot
  (`ScreenshotScreen.LIVE`, `LiveUpdateController.screenshot`): it follows the joined event and the in-memory My
  schedule whatever Follow says, without reminders, the urgent mode, the day's dismissal, wake-ups or anything stored,
  on its own DEFAULT-importance channel (`LiveNotifications.CHANNEL_SCREENSHOT`, no sound, created only then) so the
  lock screen shows it. The "See it work" `wrap` shot (`ScreenshotScreen.WRAP`, `LiveUpdateController.screenshotSummary`) shows
  the day that just ended (`LiveFollow.endedToday`: "That's a wrap for today") rather than the next day.
- **Driving** (`LiveUpdateController`, no server): recomputed whenever the bundle (join, refresh, `content_updated`
  push), My schedule / hearts or `PlanStore` change (AppGraph), on resume, alarms, actions, boot / app update / time
  zone change (`LiveUpdateReceiver`). Next wake (`LiveFollow.nextWake`: the day's start / end / summary end, every
  followed and event entry's start / end, the gates, reminders, "leave by", urgent expiry, at least every 15 min while
  shown) as `AlarmManager.setWindow(RTC_WAKEUP, target − 5 min, 10 min)` (inexact, no exact-alarm permission).
- **Reminders** (channel `reminders`, `LiveFollow.reminders`, `LiveFollow.dueReminders`): none for items skipped
  today; each shown once (`PlanStore.remindersShown`: item id, −location id for a place), when ≤ 5 min away
  (`REMINDER_EARLY`), or up to 15 min late (`REMINDER_LATE`, a late inexact alarm) while the entry hasn't started, but
  only when it was waiting at the last refresh (`PlanStore.remindersPending`), so a reminder whose time had already
  passed when it appeared is never shown (iOS doesn't schedule it). The per-event setting is `PlanStore.reminders`
  (default = Follow on Lock Screen; the assistant's `reminders(on)`).
- **Urgent (API-011)**: the FCM data message is in `docs/api-and-push.md`; `LiveFollow.urgent` picks the block.

## Differences from the shared rules

- **Gemini Nano still downloading**: the planner is offered, but plans come from My schedule and
  `PlanRequest.heuristic` alone (`buildPlan` skips the model) until it is AVAILABLE; iOS offers the planner only with
  the model ready. Kept: Gemini Nano is downloaded on demand by AICore (DOWNLOADABLE / DOWNLOADING can last a while),
  and the planner follows Ask Attnd's availability (`docs/features/assistant.md`), whose rule the plain-rules fallback
  (shared §1) already covers.
- **Stale text is not drawn**: `stale_text` is decoded and kept (`LiveContent.staleText`, `LiveFollow.staleAt`), but a
  notification can't change itself when it goes stale; the ≥ 15 min wake-ups repost fresh content instead (platform).
- **No scheduled start, "tap to follow" notification or Start Now**: iOS needs them because ActivityKit can't start an
  activity from the background; Android posts from an alarm at `startAt`. There is no explicit start before
  `startAt` on Android (iOS's Start Now skips the lead on the day itself) (platform).
- **A swiped-away Live Update stays away for the day** (`deleteIntent`, `PlanStore.liveDismissedOn`; turning Follow on
  Lock Screen off and on brings it back); iOS starts a dismissed activity again on the next foreground visit. Kept:
  Android's Live Update guidance asks apps to respect a dismissal.
- **Reminder timing**: shown from inexact alarms up to 5 min early or, when it was waiting, up to 15 min late (no
  exact-alarm permission); iOS schedules each at its time (platform).
- **No direction / distance fields** at all (iOS only keeps them to decode older content).
