---
kind: reference
summary: Phones and foldables only; how Android builds the shared two-pane and posture rules (PanePair, FoldAwareBox, tabletop, fold continuity, the Undo toast pane).
read-when: changing layouts, panes, navigation or anything posture-related
owns:
  - "app/src/main/java/com/arcu/attnd/domain/FoldRules.kt"
  - "app/src/main/java/com/arcu/attnd/domain/FoldFeatures.kt"
  - "app/src/main/java/com/arcu/attnd/ui/components/PanePair.kt"
  - "app/src/main/java/com/arcu/attnd/ui/components/FoldAwareBox.kt"
  - "app/src/main/java/com/arcu/attnd/ui/components/PaneSnackbarHost.kt"
  - "app/src/test/java/com/arcu/attnd/unit/FoldRulesTest.kt"
shared:
  - shared/foldables.md
---
# Foldables (adaptive layouts)

The rules both apps follow (PanePair, the primary pane per screen, `FoldPosture`, `DetailColumns`, `HomeColumns`, the
tabletop glance and split, the Undo toast pane, keeping state) are in
[`../Attnd-Web/docs/shared/foldables.md`](../../../Attnd-Web/docs/shared/foldables.md). This doc is how Android
builds them. What is planned or left out against iOS: [`ios-parity-plan-foldables.md`](../ios-parity-plan-foldables.md).

**Phones and foldables only; no tablets.** Tablets are excluded from distribution in Play Console's device catalog
(manifest settings can't do it without also excluding unfolded foldables). No tablet-specific layouts: the adaptive
layouts exist for unfolded foldables and simply also work on any large window. No orientation lock (Android 16
ignores it on large screens anyway).

## Navigation and scaffolds

- **Folded / cover screen (compact width)**: the Material 3 Expressive short navigation bar
  (`NavigationSuiteScaffoldDefaults.navigationSuiteType`; horizontal items when the height is compact or in tabletop
  posture); Locations / Schedule show the list *or* the detail.
- **Unfolded (medium width or more)**: `NavigationSuiteScaffold` switches to a collapsed wide navigation rail (the
  search / Ask Attnd button in its header); `ListDetailPaneScaffold` shows Locations / Schedule list + detail side by
  side (`ui/components/ListDetail.kt`).
- Content respects display cutouts and system bars via `WindowInsets.safeDrawing`.

## How Android builds the shared rules

- **`PanePair`** (`ui/components/PanePair.kt`; iOS's is SwiftUI `ArrangementView`): a main pane and an optional
  supporting pane placed by Material3 adaptive's `SupportingPaneScaffold` (Google's canonical supporting-pane
  layout), with Google's directive (`calculatePaneScaffoldDirective`: two panes from expanded width, or
  `calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth` with `twoPanesOnMediumWidth`) and value
  (`calculateThreePaneScaffoldValue`, main = the destination, the supporting pane's default `Reflow` strategy). The
  scaffold keeps panes off a separating vertical hinge (`excludedBounds`), shows the main pane alone on compact
  windows and, in tabletop (two vertical partitions), reflows the supporting pane below the main one; `PanePair`
  itself reads no hinge. Material3 adaptive 1.3 also gives a single-column window of expanded height (≥ 900 dp: a tall
  phone) two vertical partitions; `PanePair` turns that off outside tabletop (`directive.copy(maxVerticalPartitions =
  1)`), so a tall phone shows the main pane alone like any other phone. `main(split)` is told whether the supporting pane is on screen. Used by:
  - the **Map** (`ui/MapTab.kt`): `twoPanesOnMediumWidth`, the supporting pane unless `secondary_pane` is `none`; a
    place tapped in the pane becomes the map's selected pin (`MapUiState.paneFocusId`, one-shot);
  - **Home** (`HomeScreen.kt`) and **Ask Attnd** (`ui/assistant/PlanChat.kt`: the chat + `LastComponentPane`):
    Google's default directive (expanded width).
- **`FoldAwareBox`** (`ui/components/FoldAwareBox.kt`): turns the window's hinges
  (`currentWindowAdaptiveInfoV2().windowPosture`) into the box's own dp coordinates and gives its content a
  `FoldPosture` (`FoldPosture.of(width, height, folds, halfOpened = windowPosture.isTabletop)`, `FoldRect` in
  `domain/FoldRules.kt`), so layouts follow their container and the fold, never the device. Read only by custom
  pieces: Home's tabletop glance and (through the hinge) the Undo toast.
- **Detail columns**: `DetailSections` (`LocationDetail.kt`, used by the item detail too) calls `DetailColumns.split`
  with the detail pane's width: two equal columns 48 dp apart, both from the same top; otherwise one readable column,
  at most 680 dp and centred on a wide window.
- **Home**: tabletop (`FoldPosture.Tabletop` in a `FoldAwareBox`, not in screenshot mode) → `TabletopGlanceView`
  (`HomeScreen.kt`) sized to `foldMinY`, a spacer over the hinge, then one list without `TabletopSplit.GLANCE_TYPES`;
  else a `PanePair` whose main pane is `LEADING_FIRST` + `HomeColumns.split`'s leading list (every section when
  alone) and whose supporting pane is the trailing list. The top section is kept by key (`rememberSaveable`
  `topSection`, `LazyListState.scrollToItem` in the first column).
- **Tabletop glance** (`TabletopGlance.of`, `countdown` in `domain/FoldFeatures.kt`): the event, the clock, urgent in
  solid red, Now with progress, Next with the live countdown (`CountdownText`: "12:05", "1:05:09", "3d 4h 12m";
  `rememberCountdownSeconds`, so it redraws each second under a day).
- **Undo toast** (`PaneSnackbarHost`): the Scaffold's snackbars stay in one pane (`UndoToastPane.span`); the tap is
  where the last pointer went down anywhere in the window (`TouchTracker` via `trackTouches`, initial pass, not
  consumed); a 700 dp+ window without a hinge splits in the middle (`DetailColumns.MIN_WIDTH`); above the FAB.
- Pure rules and tests: `domain/FoldRules.kt` (`FoldRules`, `FoldRect`, `FoldPosture`) and
  `domain/FoldFeatures.kt` (`UndoToastPane`, `TabletopGlance`), tests `FoldRulesTest`; `DetailColumns`,
  `HomeColumns`, `TabletopSplit` in `domain/ScreenLayout.kt`, tests `ScreenLayoutTest`.

## Keeping state (continuity)

- `MainActivity` declares `configChanges="screenSize|smallestScreenSize|screenLayout|orientation|density|keyboardHidden"`,
  so a fold / unfold / rotation is a resize that Compose handles, not a new activity (sheets, pushed details, the
  chat, composer and search text survive).
- **No size or orientation resource qualifiers** (only `values-night`; `uiMode` stays out of `configChanges` so a
  dark-mode switch still recreates): a `values-w600dp` would silently not apply on resize, so don't add one.
- **One map** for every posture: the map is `PanePair`'s main pane, so the `GoogleMap` (one `MapView`) keeps its
  identity, camera and tiles. The selection and chips live in `MapUiState` (saveable, owned by `MapTab`).
- Unverified on hardware: the map's and the chat's identity across fold / unfold.

## Differences from the shared rules

- **Split thresholds** come from Material3 adaptive's directive, not iOS's size class and aspect: Home and Ask Attnd
  split from expanded width (≥ 840 dp) in any aspect, the Map from medium width (≥ 600 dp), Google's canonical
  supporting-pane behaviour. There is no `PanePairRule`.
- **Hinges are reported while flat open**: a horizontal hinge means tabletop only when the window is half-opened
  (`halfOpened`), a vertical one splits columns flat or half-open, and a zero-width hinge counts
  (`FoldRulesTest.foldPosture_android`).
- **The Undo toast's pane comes from the last pointer down anywhere** (Compose sees every one cheaply), iOS records
  only the heart's tap: the same pane in practice, since every other Undo source (Home's urgent card, the chat's
  proposals) sits in the primary pane, iOS's fallback.
- **Not built**: At the Event mode and its offer (`TabletopGlance.isLive` / `shouldOffer` exist, nothing draws the
  offer) and the other iOS-only Duo screens (time travel, stage vs stage, flyer + map, drag between panes, the
  planning board); see the parity plan.
