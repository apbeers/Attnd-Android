---
kind: plan
summary: The parity plan, part 2: foldables (the iOS Duo work and its Android equivalents) and what Android leaves out.
read-when: planning foldable work or checking why a feature is left out on Android
owns:
---

# Android ↔ iOS parity plan: foldables and what is left out

Part 1: [`ios-parity-plan.md`](ios-parity-plan.md). Part 3: [`ios-parity-plan-phases.md`](ios-parity-plan-phases.md).

## 3. Foldables (the iOS Duo work, Android equivalents)

Tablets stay excluded from distribution (Play Console device catalog). The layouts below must work on unfolded
foldables and therefore on any large window. Use size classes and container sizes, never device checks.

**Large-screen quality guidelines:** checked online Nov 22, 2026. They are now the **Adaptive app quality guidelines**
(developer.android.com/docs/quality-guidelines/large-screen-app-quality redirects there):
- **Tier 3** "Adaptive ready": full screen / full window, no letterboxing, critical flows work, basic keyboard / mouse /
  stylus.
- **Tier 2** "Adaptive optimized": layouts for every size, enhanced input.
- **Tier 1** "Adaptive differentiated": multitasking, foldable postures, drag and drop, stylus.
- Google Play will require **at least Tier 3 for foldables from April 2027**.
- The Play large-screen badge needs Tier 2 (all sizes) or Tier 1.
- Archive: Tier 2 of 2026-04-07 and the 2026-01-21 large-screen guidelines.
- Test targets include foldables with 1:1 (802×802 dp) and 4:3 (1024×768 dp) inner displays. Emulators: Phone >
  Foldable (1:1), Phone > Foldable (4:3), Pixel Fold.
- Play listings should carry folded and unfolded screenshots. That is the ROADMAP item "foldable screenshots for Play".

I couldn't fetch the per-tier checklist pages' item IDs in this session. Phase 10 starts by reading
`…/adaptive-app-quality/tier-3`, `tier-2` and `tier-1` and turning each item into a checklist row in
`docs/FOLDABLE_CHECKLIST.md`, the Android counterpart of iOS's `IPHONE_DUO_CHECKLIST.md`. **Target: Tier 2 fully,
Tier 1 where the iOS Duo features map.**

### 3.1 Window info and postures

Window info:
- Already `currentWindowAdaptiveInfoV2()`: `windowSizeClass` with the `WIDTH_DP_MEDIUM_LOWER_BOUND` /
  `EXPANDED` / L / XL breakpoints; `windowPosture.isTabletop`, `allVerticalHingeBounds`, `allHorizontalHingeBounds`,
  `hingeList` (separating, occluding).
- Keep it the only source.
- Add a pure `FoldPosture.of(hinges, windowSize)` in domain (flat / book / tabletop, fold position), equivalent to
  iOS `FoldPosture.of` from `.division` regions, with tests.
- Occluding hinges (no content under them) are covered by `FoldAwareSplit` (A`ui/components/FoldAwareSplit.kt`).
  Move its pure `splitAt` into domain with tests.

Breakpoints, the same rules as iOS:
- detail two columns ≥ 700 dp **and** ≥ 3 sections besides the header side (`DetailColumns`);
- Home two columns from 700 dp of its own width (`HomeColumns` + `HomeColumnWidths`: the vertical hinge + 20 dp
  gutter each side, else two halves 40 dp apart);
- readable single column ≤ 680 dp.

Measure with `BoxWithConstraints` / `onSizeChanged` on the container, not the window.

### 3.2 Scaffolds

**Navigation:** `NavigationSuiteScaffold` stays.
- Short bar folded, collapsed `WideNavigationRail` unfolded.
- The floating My plan / search button goes in the rail header when the rail shows (exists today for search), else
  the bottom-end FAB.
- On the Map it joins the map's control group (§3.3).

**Schedule / Places:**
- `NavigableListDetailPaneScaffold` (exists, A`ui/components/ListDetail.kt`).
- Unfolded with nothing selected, the Schedule detail pane shows **stage vs stage** (iOS feature 6) instead of an
  empty pane.

**Map + pane:** iOS's batch-7 rule:
- unfolded, the Now & Next / schedule pane **leads** and the map **trails**;
- no divider;
- the pane is a plain list with a compact header row.

Android today has the map first (fraction 0.6). Flip it to match.

**My plan:** unfolded and wider than tall, the chat column plus a **planning board** pane ("Your Day" timeline with
its route + "Coming Up" sets to drag or add with +, plus a "Last Answer" segment; iOS feature 4). Use
`SupportingPaneScaffold` (material3-adaptive) or `FoldAwareSplit` on the hinge. Taller than wide → the chat alone.

**Flyer:** unfolded and wider than tall, the flyer leads and a map trails.
- Chips for the places the flyer names: `FlyerPlaces` with on-device text recognition of the cached flyer image.
- Needs ML Kit `text-recognition` (first-party Google, allowed by the dependency policy).
- Every place when there's no text or the flyer is a PDF.

### 3.3 Keeping state across fold / unfold

**Problem:** the activity has no `configChanges`, so a fold recreates it. Compose then rebuilds, and `MapTab` calls
`map()` in different `when` branches (A`ui/MapTab.kt` l.77–105), so the `GoogleMap` / `MapView` is a new instance on
every fold (tiles reload, the camera is restored from `rememberCameraPositionState`'s saver).

**Fix:**
1. Declare `android:configChanges="screenSize|smallestScreenSize|screenLayout|orientation|density|keyboardHidden"` on
   `MainActivity`. Compose handles these itself. The app has no size or orientation resource qualifiers; check with
   `find res -type d`, where only `values-v36` exists. `uiMode` stays out, so a dark-mode switch still recreates and
   picks up resources.
2. Draw the map in **one call site**: a custom `Layout` (or `movableContentOf { EventMap(...) }`) that places the
   optional pane before or beside the map by posture. This is iOS's `MapTab` with `AnyLayout`, keeping one `MKMapView`.
   Move the map's selection, chips and time travel into a saveable `MapUiState` so the pane's pick is the selected pin
   when folded.
3. Keep `NavigationState` (pushed details, selected tab), composer and search text, open sheets and the chat in the
   VM / controllers, never in composition-only state.

**Primary pane rules** (`FoldRules`, ported and tested):

| Screen | Primary pane | When folded |
|---|---|---|
| Map | the map | — |
| Schedule / Places | the list | a selected detail is pushed over it (`ListDetailPaneScaffold` does this when the navigator keeps the selection) |
| Home | one ordering of sections | — |
| My plan | the chat | — |
| Details | the detail | — |

**Scroll positions:**
- Home keeps its top section across fold / unfold / tabletop: `LazyListState` saved by key (`rememberSaveable`) and
  restored to the first visible section's key, not the index, because two-column ↔ one-column changes indices.
- The chat stays anchored to the bottom unless the person scrolled up (`followsBottom`).

**Undo toast pane** (`UndoToastPane`):
- where the action was tapped (record the tap's window x), else the screen's primary pane;
- centred there, never across the hinge;
- above the floating button row.

On Android: a `SnackbarHost` placed in a `Box` aligned to that pane's bounds.

### 3.4 Tabletop mode

`windowPosture.isTabletop`:
- **Map:** map top, pane bottom, split on the horizontal hinge (exists).
- **Home** (`TabletopSplit` + `TabletopGlance`): top half = a glance that never scrolls.
  - The glance shows the event, the time, urgent in solid red, Now with progress, and Next with a live countdown, in
    big type scaled to the half.
  - Bottom half = the rest of Home as a list, **or At the Event mode**: big Map / heart / Directions / What's next
    controls (`TabletopControls`).
  - The mode is offered once (`TabletopOfferCard`; `DevicePrefs.tabletopOffered`) the first time the phone is
    half-folded while the event is on. The choice is kept in `tabletopAtEvent`.

### 3.5 Drag and drop between panes (Tier 1)

Compose foundation `Modifier.dragAndDropSource` / `dragAndDropTarget`, with `ClipData.newPlainText` payloads from
`DragPayload` (`"attnd:item:12"` / `"attnd:place:5"`, parsed and tested in domain).

Sources:
- schedule rows;
- item / place cards;
- the board's sets;
- the places pane's rows.

Targets:

| Drop on | Result |
|---|---|
| the map | flies there |
| Home's Up Next | added to My schedule, with Undo |
| the planning board | a plan proposal (chat card, Apply / Undo) |

`DRAG_FLAG_GLOBAL` is not needed (in-app only).

### 3.6 The other iOS Duo features

| Feature | iOS | Android |
|---|---|---|
| Time-travel map | `TimeTravel`, `TimeTravelScrubber`, `TimeTravelDock` | A docked `Slider` row at the map's bottom edge (expanded width), clear of the Maps logo / legal text. It lights the pins on at that time, dims the rest, snaps to set starts within 10 min with `HapticFeedbackType.SegmentTick`, and resets to "Now". Collapsed to a "Time" chip while a place card shows. |
| Linked panes | `LinkedPanes.nextItem` | Tapping a set in the map's pane flies to its stage, selects the pin and highlights the row. Tapping a pin scrolls the pane to that place's next set. |
| Category chip refits the camera | `MapRegionMath.filterRegion` | One pin → street zoom; several → `LatLngBounds` with padding. |

### 3.7 Foldable store screenshots

Extend `store-screenshots.yml` / `screenshots.sh`:
- a Pixel Fold or "Foldable (4:3)" emulator, unfolded and folded;
- screenshot mode keeps the built-in layouts.

---

## 4. Left out on Android (owner's rule: follow iOS; leave out what Android can't match)

### 4.1 Left out: Android can't match iOS

- **App Clip and its handover**: Android has no equivalent; Google Play Instant was shut down in December 2025.
  The join flow stays QR → `/join/<code>/` → App Link (installed) or the Play Store with
  `referrer=event_code%3D<code>` → Play Install Referrer joins on first launch (A`data/InstallReferrer.kt`).
- **API-019 `app_clip`**: no clip, so the key is never sent.
- **The `attnd://` scheme**: it exists on iOS only because Universal Links don't open from the same domain. The
  console already sends Android to `intent://…;scheme=https;package=…`, which Android handles.
- **iOS-only plumbing**: ActivityKit push tokens (`live_activity_token`), the "tap to follow" local notification
  (iOS has no background start; Android posts the Live Update itself), App Intents buttons, the Dynamic Island,
  Watch Smart Stack, CarPlay.
- **Liquid Glass**: an iOS look; Android keeps Material 3 Expressive.

### 4.2 Removed on Android, following iOS's removals

- **Assistant, planner and "Plan your day" without the on-device model**: hidden, as iOS hides them without Apple
  Intelligence. Android currently keeps a router-only planner.
- **Explore and My plan tabs**: replaced by iOS's tab model (event tabs + Home first) and the floating My plan button.
- **Home-screen widget** (A`widget/PlanWidget.kt`, Glance dependency): iOS removed its widget on Nov 19, 2026.
- **AppFunctions, dynamic shortcuts and Gemini integration** (A`assistant/*`, KSP + `appfunctions` dependencies,
  `res/xml/app_functions_metadata.xml`, `values-v36` bool): iOS removed Siri, Shortcuts, Spotlight and quick actions.
  `attnd-open://` stays: notification taps and Live Update links use it.
- **Add to calendar** (action, block, sheet): iOS removed it ("nobody will do that"); `add_to_calendar` is never
  available.
- **Venue geofence / "Tell me when I arrive"** (A`live/VenueGeofence.kt`, `RECEIVE_BOOT_COMPLETED` stays for alarms):
  iOS removed it; it was a no-op on Android anyway.
- **"Ask about this"** on details: iOS removed it on Nov 21; the `ask_about` section still validates and draws nothing.
- **Demo pill** (and any Demo label on the launch screen): iOS removed it on Nov 21; the free limit is the server's.
- **Live Update Heart / Unheart action**: iOS removed the Heart / Add button on Nov 21.
- **Token streaming of the model's reply**: iOS shows a working line, then the whole answer.
- **Upload from local `debug` builds**: iOS Xcode builds never upload; only `dev` builds do.
- **Weather**: never built; the Weather API is disabled.

### 4.3 Decided: Gemini Nano download (owner, Nov 22, 2026)

Apple Intelligence downloads its model by itself; ML Kit only downloads Gemini Nano when the app calls `download()`.
Owner's rule: the **My plan button shows when `checkStatus()` is AVAILABLE, DOWNLOADABLE or DOWNLOADING** (never when
the phone can't run Gemini Nano, and never in screenshot mode). Tapping it with the model not installed shows a small
prompt ("Download Attnd's on-device assistant? · about N GB, over Wi-Fi recommended" · Download / Not now); Download
calls `download()` and shows its progress in the prompt, then opens My plan once AVAILABLE (re-checked on every
resume, so a download finished in the background just works). No silent background download. Everything else that
needs the model (planner, "Plan your day" onboarding card) stays hidden until AVAILABLE, as on iOS.

Note for the owner: Gemini Nano runs on a narrower set of phones than Apple Intelligence (recent Pixel / Galaxy
flagships), so most Android attendees will see the plain search button and no planner.

---


