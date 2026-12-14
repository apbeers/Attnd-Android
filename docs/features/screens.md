---
kind: reference
summary: How Android draws the server-driven screens (API-024/027 layouts, the one renderer, Home, details, catalogue 2 tab screens), display config and tabs, the API-023 theme slots, status pills and banners.
read-when: changing Home, details, layouts, the component renderer, theme, tabs or banners
owns:
  - "app/src/main/java/com/arcu/attnd/domain/ScreenLayout.kt"
  - "app/src/main/java/com/arcu/attnd/domain/ScreenParts.kt"
  - "app/src/main/java/com/arcu/attnd/domain/DisplayConfig.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Theme.kt"
  - "app/src/main/java/com/arcu/attnd/domain/TabLayout.kt"
  - "app/src/main/java/com/arcu/attnd/domain/Banners.kt"
  - "app/src/main/java/com/arcu/attnd/domain/CountdownText.kt"
  - "app/src/main/java/com/arcu/attnd/domain/ScheduleGrouping.kt"
  - "app/src/main/java/com/arcu/attnd/domain/LocationGrouping.kt"
  - "app/src/main/java/com/arcu/attnd/domain/PermissionRules.kt"
  - "app/src/main/java/com/arcu/attnd/ui/components/**"
  - "app/src/main/java/com/arcu/attnd/ui/sections/**"
  - "app/src/main/java/com/arcu/attnd/ui/screens/HomeScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/LocationDetail.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/ScheduleDetail.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/EventInfoScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/PlaceEventsDisclosure.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/OptionsScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/OptionsPermissions.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/FlyerScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/LaunchScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/UpdateScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/AttndApp.kt"
shared:
  - system/overview.md
  - shared/screens.md
---
# Server-driven screens and display (Android)

The rules both apps follow (the sections header and saved ETag, decoding, validation and caps, defaults, overrides,
`when` conditions, facts, catalogue 2 screens, display defaults, tabs, theme roles and the on-colour rule, status
pills, swipe to dismiss, the in-app banner) are in
[`../Attnd-Web/docs/shared/screens.md`](../../../Attnd-Web/docs/shared/screens.md). This doc is how Android builds
them. Two panes and postures: [`foldables.md`](foldables.md).

## Layouts

- **Header and saved copy**: `AttndApi` sends `X-Attnd-Sections` (`AttndApi.SECTIONS_HEADER`) =
  `SectionCatalogue.VERSION` (2) on every `bundle/` request. The saved bundle remembers its catalogue
  (`DevicePrefs.bundleSections`); `SavedBundleETag.usable` (`ScreenParts.kt`) gives the ETag back only for a body of
  this catalogue (`EventRepository`; test `ScreenPartsTest.savedETag_onlyForABodyOfThisCatalogue`).
- **Decoding**: `ScreenLayouts.decode` of the raw `BundleDto.layout` (`JsonElement`) → `EventBundle.layout`
  (`ApiMapper`), with small lenient JSON helpers (type mismatches = missing). `LayoutSection.conditions` is the JSON's
  `when` (a Kotlin keyword).
- **Rules** (`domain/ScreenLayout.kt`, a 1:1 port of iOS `ScreenLayout.swift`): `LayoutScreen`, `SectionCatalogue`
  (`VERSION`, `FACTS`, `STATES`; types from `ComponentCatalogue.screenTypes` in `domain/Component.kt`),
  `ScreenLayout` (`DEFAULTS`, `validate`, `sections`, `matches`, `resolve`, `holds`; `MAX_SECTIONS` 24,
  `MAX_OVERRIDES` 8, `MAX_TITLE` 60, `MAX_LIMIT` 20, `MAX_TEXT` 300, `MAX_IMAGE_URL` 500), `ScreenFacts` (`common`,
  `item`, `place`, `event`, `subject`, `sentWithin`), `AboutText`, `TabListLayout`, `UpdatesLayout`
  (`URGENT_WINDOW` 12 h), `OnboardingLayout`, and the fold rules `DetailColumns`, `HomeColumns`, `TabletopSplit`.
  Tests `ScreenLayoutTest` (iOS `ScreenLayoutTests`' in-scope cases), `ComponentTest`, `ScreenPartsTest`.
- **Environment** (`ui/components/ScreenEnv.kt`): `ScreenEnv` / `LocalScreenEnv`, provided in `AttndApp`, carries
  `layoutsEnabled` (false in the tab screens' store screenshots, `AppUiState.legacyTabs`: the built-in screens; the
  Home, Ask Attnd and Live Update shots use the event's layouts), `modelAvailable` and `hasSchedule` (plan
  and likes). `rememberSections(screen, bundle, now, subject, facts)` = `ScreenLayout.resolve`;
  `rememberLayoutSections(screen, bundle)` = `ScreenLayout.sections` before facts (iOS `layoutSections`).
- **`within_walk`**: the place detail passes `ScreenFacts.withinWalk(distance)` (the attendee within 8 km of the
  place, "here" included; no position or no coordinate = false; never in screenshot mode) to `rememberSections`
  (`withinWalk`); the other screens have no subject at a distance. Test `ScreenLayoutTest.withinWalkFromTheDistance`
  (iOS `testWithinWalkFromTheDistance`).

## The one renderer and the screens

- `ui/components/ComponentView.kt` (iOS `ComponentView` + `ScreenComponentView`): `ComponentView(component)` draws a
  chat block through `AssistantBlockView` and a screen component through `ScreenComponentView` in the Home style
  (header, urgent, countdown, `my_schedule`, `my_day`, `whats_on`, places, updates, FAQ, getting there, about, links,
  flyer, website, menu, hours, performers, amenities, accessibility, policies, weather plan, now playing, now / next,
  map, `update_banner`; `status` draws nothing), reusing the assistant's cards through `LocalBlockActions`.
  `ComponentHost` (`LocalComponentHost`) adds My schedule, the dismissed urgent ids, the newest-update banner, the
  event info and the gear. `AssistantBlock.ComponentBlock` in a chat answer goes to the same `ScreenComponentView`.
- **One `when` over section types** (shared screens §5, arch rule `one-renderer`, an error): the place and item
  details, the event's info page and Options' event rows hand their sections to `ScreenComponentView` too, as
  `ComponentCatalogue.component(section, subject, screen)`: `Component.screen` names the screen when it draws a type
  its own way (null = Home's style) and `DetailHost` carries the bundle, the item or place and the taps. Where a type
  looks different there (the detail's 16 dp padded sections, the item / place header, `place_link`, `walk_map`,
  `directions`, `at_this_location`, the item countdown, the info page's FAQ and amenities without a cap, Options'
  website and "About this event" rows), the renderer's branch says so and calls that screen's part (`ItemHeader`,
  `PlaceHeader`, `PlaceLink`, `ItemCountdown`, `PlaceWalkCard`, `DirectionsButton`, `NowNextLine`,
  `AtThisLocation`, kept in the screen files). Test `ComponentTest.detailScreensHandTheirSectionsToTheOneRenderer`.
- **Home** (`HomeScreen.kt`): the `home` sections, no top app bar; taps open the item on its tab. Two columns on an
  expanded window and the tabletop glance: [`foldables.md`](foldables.md). Home's urgent card (`UrgentCard`,
  `HomeUrgent.pick`): swiped sideways or TalkBack's Dismiss, dismissed everywhere with an **Undo** snackbar
  (`EventViewModel.dismissUrgent` / `showUndo`, iOS `dismissUrgentWithUndo`): one dismissed set per event
  (`PlanStore.dismissedUrgent`, iOS `dismissedUrgentIds`) hides it on Home, in the urgent banner and in the Live
  Update's urgent mode, and the newest-update banner leaves it too; Undo brings all of them back. The header line is `HomeHeaderText`.
  While the Home layout places `update_banner`, `AttndApp` leaves out the fixed banner above Home.
- **Countdowns** (shared screens §5, `domain/CountdownText.kt`, tests `CountdownTextTest`, iOS's cases): Home's
  `countdown` ("Starts in"), the item detail's `countdown` and the chat's `countdown` card (`Countdown` in
  `AssistantBlocksUi.kt`, both "Starts in" + the clock, as iOS's `Countdown(item:)`) and the tabletop glance's Next
  draw "2:14:05" under a day, "3d 4h 12m" to 7 days, "45 days" after, with the units spelled out for TalkBack
  (`CountdownClock` / `rememberCountdownSeconds` in `ui/components/Common.kt`, recomposing only when the text
  changes: `CountdownText.nextTick`). The Live Update keeps the notification's own chronometer.
- **Place detail** (`LocationDetail.kt`): header with the photo + credit, category, name + heart, address, distance,
  now / next, tags, Show on map; `walk_map` = the small lite map with the route / dashed estimate and Directions
  within walking range (`PlaceWalkMap`), else the Directions button; about (`AboutText.merged`), hours, good to know,
  menu, links + the place's website, what's on here. **Item detail** (`ScheduleDetail.kt`): header time / status /
  tags + Share, about, performers, good to know, links, the place, countdown. Both use `DetailColumns`
  (`DetailSections`).
- **Event info** (`EventInfoScreen`: search's event result and Options → About this event); **Options' event rows**
  (`OptionsEventRows`: header, website, About this event); **map overlay** (`MapScreen`: the Now playing strip and the
  selected place's card only while `map_overlay` lists them).
- **API-018 sections** (`ui/sections/ContextSections.kt`, iOS `ContextViews.swift`): performers (genres, bio) with
  **Listen on Apple Music** (API-030, `ACTION_VIEW` + `CATEGORY_BROWSABLE`: the Apple Music app when it claims the
  link, else the browser; no SDK), good to know (`ContextFacts`), links, hours, menu, FAQ (expandable; Home's "All
  questions" → event info), amenities (tap → the place), text sections. **Photo credit** (API-022 / API-031,
  `PhotoCreditLine`): `image_credit` over the place photo's bottom-end corner on a dark scrim, replaced by the
  `image_attribution_url` authors (linked) once loaded (`PhotoAttribution`, `PhotoAttributionLoader`, memory only,
  like the photo).
- **Home's About** (API-035, `HomeAboutCard` in `ComponentView.kt`, only on Home: `ComponentHost.isHome`): collapsed
  shows `event.about_summary` with **Show more** (TalkBack "Show the full About text"), expanded the full merged text
  (`AboutText.merged`) with **Show less**; no button when they are the same (`AboutSummary.collapse`: trimmed,
  whitespace collapsed); without a summary (older servers) the full text cut to 4 lines, the button only when it is
  cut. Expanded per event for this launch (an in-memory map, never stored). The card ends with Organizer & sponsors.
- **Links for everyone involved** (API-036, `domain/Links.kt`, `ContextSections.kt`): every link row has an icon by
  `kind` (`linkIcon`: globe for websites; Material has no brand glyphs, so the nearest symbol); place detail = links +
  the website (`l<id>`), item detail = links (`s<id>`) and each performer's links and Apple Music under that performer
  (`s<id>`, log target `performer`), event info = the event's links, then **Organizer & sponsors**
  (`InvolvedSection`: name, role in small text, note, links; `e`) at the end of the page and in Home's About card.
  Every tap goes through `rememberLinkOpener`: `LocalLinkTaps` → `EventViewModel.onLinkTap` (usage `link_tap`
  `<target>.<sha256 8>`, `LinkTap.usageDetail`; log `ui.link_tap` target / kind / id / host), then the browser.
- **Places "3 events" disclosure** (`PlaceEventsDisclosure`, rule `PlaceEvents`): a place's upcoming items inline, or
  "2 ended" greyed; tap → the item.
- **Catalogue 2 tab screens**: **Schedule** (`ScheduleScreen.kt`, `TabListLayout.schedule`: the list style, My
  schedule only when listed, the `featured` ids first); **Places** (`TabListLayout.places`); beside the map both
  keep `display`. **Updates** (`UpdatesLayout.groups`; jumps scroll to the row in its group). **Onboarding**
  (`OnboardingLayout.of`; `lock_screen` = Follow on Lock Screen, which asks for POST_NOTIFICATIONS first).

## Display, tabs and theme

- `DisplayConfig.resolve` (`domain/DisplayConfig.kt`) applies the defaults (`DEFAULT_*`, `MAX_TABS` = 5,
  `parseHexColor` accepts `#RRGGBB` or `#AARRGGBB`) and builds `layout` (`TabLayout.resolve`) and `legacyLayout`
  (the tab screens' store screenshots, without Home); `tabLayout(screenshotMode)` picks one. `tabs` are the organizer tabs shown (Home left out).
  Tests `DisplayConfigTest`, `TabLayoutTest`.
- `hasMap` (API-034): `display.map` when sent, else `DisplayConfig.hasMap` (any place with a valid coordinate; `0,0`
  is unknown); tests in `ApiMapperTest`. False = a schedule-only event: no Map tab even when listed (none left but
  Home → Schedule and Updates, the server's fallback), so no map pane on foldables either; no `pins` layout fact; the
  schedule detail leaves out the place line
  for an item without a place when the event has no places (no "General"), Options has no Location row, no position is
  tracked ([`glance.md`](glance.md)).
- `TabLayout` / `EventTab` (`domain/TabLayout.kt`, iOS 1:1): icons Home `Home`, Map `Map`, Places `List`, Schedule
  `CalendarMonth`, Flyer `Description`, Updates `Notifications`; `withHome`, `optionsTab`, `title`, `usageName`;
  `MapNavigation` for the Map tab's stack.
- Where the display values land: `locations_style` / `schedule_style` (`LocationGrouping`, `ScheduleGrouping`);
  `map_clustering` (maps-compose-utils `Clustering`); `map_fit_all` (LatLngBounds on open and on Map-tab reselect);
  `group_by_category` (filter chips on Locations and Map); `secondary_pane` ([`foldables.md`](foldables.md));
  `logo_url` at the start of the top app bar.
- **Theme** (`domain/Theme.kt`, tests `ThemeTest`): `ThemePalette.slots(theme, accentHex, dark, surface, onSurface,
  screenshot)` → `ThemeSlots`, applied by `AttndTheme(eventTheme, accentColor, screenshot)` on
  `MaterialExpressiveTheme` (`expressiveLightColorScheme()` / `darkColorScheme()`; no Material You dynamic colour;
  the brand purple in `ui/theme/Color.kt` + `res/values/colors.xml`). Per appearance: primary → `primary` /
  `onPrimary`, `primaryContainer` (18 % / 32 % over the surface) and `surfaceTint`; secondary → `secondaryContainer`
  (34 % / 45 %, the server's `--color-brand-line`) and the soft card wash `LocalThemeSoft` (14 % / 24 %, the server's
  `--color-brand-soft`, iOS the same strength; `themedElevatedCardColors()` on the assistant's item / place cards); tertiary → `tertiary` /
  `tertiaryContainer` (18 % / 32 %) and `LocalThemeHighlight` (progress bars, `themedProgressColor`). On-colours:
  `ThemeContrast.onColor` (the WCAG rule, `INK` `#120F22`, `TEXT_MIN` 4.5); container text stays on-surface when
  readable (`readableOn`). Mixes round half to even like the server (`ThemeContrast.mix`). Without a theme only
  `primary` / `onPrimary` from `accent_color`.
- The Live Update's accent is `LiveTheme.accent`; urgent (the Live Update's urgent mode, urgent-channel
  notifications) is red `live_urgent`.
- Pull to refresh uses the Expressive loading indicator (`RefreshBox`), the Map's controls a vertical floating
  toolbar (with the search FAB below it when the navigation is a bar or absent), location detail actions a button
  group.

## Status pills and banners

- `StatusBadges.all` (`domain/Banners.kt`) builds the pills (`StatusBadge.Kind` ids `ended` / `refresh` /
  `instant`; refresh text `LiveUpdates.offlineNoticeText`, the preview phone's `PreviewPoll.showsCapsule`);
  `visible` filters `LocalState.dismissedBadges`; `afterRefreshChange` brings the refresh pill back. `StatusPills`
  (`ui/components/Banners.kt`) draws them top-centre of the tab content in `AttndApp`: on Home and the list tabs
  above the content, taking their height (`StatusBadges.reservesSpace`, iOS's top inset, so they never cover a
  first row; the content below no longer pads for the status bar); over the map they float. `is_demo` is still
  decoded, never shown.
- `SwipeUpToDismiss` (`ui/components/Banners.kt`) applies `SwipeDismissRule` in dp; a fling's predicted end is the
  release point plus 0.2 s of its velocity (`FLING_PROJECTION_S`, iOS's predicted end); Reduce Motion = the
  animator duration scale 0 (`rememberReduceMotion`); TalkBack gets "Dismiss". Tests `BannersTest`.
- **In-app banner** (`InAppBanner`, `InAppBannerCard`): an organizer update pushed while the app is started
  (`AndroidLogSink.isForeground`) is posted silently (`setSilent`, the shade keeps it, no heads-up or sound) and
  shown through `AppGraph.inAppBanners`; an urgent push too (`LiveNotifications.showUrgent(silent)`, the red card for
  10 s, `InAppBanner.urgent`); `ui.banner` is logged.

## Differences from the shared rules

- **Material container colours**: Material 3 has a container and an on-container colour for every role (navigation
  indicators, selected chips, tonal buttons), so Android fills `primaryContainer`, `secondaryContainer` and
  `tertiaryContainer` from the theme with readable text (`readableOn`); SwiftUI has no such roles, so iOS sets only
  the tint, the on-tint colour, the wash and the highlight. Text on the tint follows the same WCAG rule on both.
- **Over the map the pills don't move the map's chips down** (iOS shifts them by the pills' height); the map's own
  layout is the map's.
