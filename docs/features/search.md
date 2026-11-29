---
kind: reference
summary: The search sheet, matching, time words, results, liked list, navigation, usage.
read-when: changing search or the search sheet
owns:
  - "app/src/main/java/com/arcu/attnd/domain/EventSearch.kt"
  - "app/src/main/java/com/arcu/attnd/domain/SearchQuery.kt"
  - "app/src/main/java/com/arcu/attnd/domain/SearchText.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/SearchScreen.kt"
  - "app/src/main/java/com/arcu/attnd/ui/screens/SearchSheet.kt"
  - "app/src/test/java/com/arcu/attnd/unit/EventSearchTest.kt"
shared:
  - shared/search.md
---
# Search (Android)

## Search (local, app-wide)

Shared spec with iOS (same rules and the same unit-test cases, `unit/EventSearchTest.kt`, fixed `now`, America/Chicago). No server call; it searches the bundle on disk, so it works offline.
- **Entry point** (phase 4, iOS `EventSearchSheet`): a Material 3 floating button on every tab (`SearchFab`) opens the **search sheet** (`ui/screens/SearchSheet.kt`, a full-height `ModalBottomSheet`, no AI: its own back stack, Close, the field focused with the keyboard up; opened straight onto an item the keyboard stays hidden). With Gemini Nano AVAILABLE / DOWNLOADABLE / DOWNLOADING (plan §4.3, `AppUiState.planButton`, never in screenshot mode) the same button is the **Ask Attnd** button (`AutoAwesome`; "My plan" until the one-list change) instead and opens Ask Attnd (below). A question that matches nothing as typed shows the results for its keywords (`SearchQuery.keywords`). Where the button sits: in the wide navigation rail's header when the rail is shown (`NavigationSuiteScaffold(primaryActionContent = …)`); on the Map tab otherwise as the FAB of the map's `VerticalFloatingToolbar` (`floatingActionButton`, so the two never overlap); elsewhere in the inner `Scaffold`'s `floatingActionButton` slot (bottom-end, above the navigation bar). Back pops a detail, then closes the sheet. The organizer tabs' top bar is a plain `TopAppBar` (`EventTopBar`: event logo, event name, and the Options gear only on `TabLayout.optionsTab`'s root); Home has no top bar.
- **Matching** (`domain/EventSearch.kt`, `SearchQuery.kt`, `SearchText.kt`): both sides normalised; every token must match (AND across fields); a word equal to the token (4), starting with it (3), containing it (2) or, for 5+ character tokens, Levenshtein ≤ 1 (1; a transposition is 2 edits). Weights: names 3; tags (schedule items and locations, API-010), location name, category, snippet, address, event code 2; descriptions and notification bodies 1. Schedule items without a location are searchable as "General". Boosts: now +8, next +4, ended −1000 (always last). Ties: kind (schedule, location, notification, event), title, id.
- **Time words** in the event's time zone: `now`/`happening now`, `next`/`up next`/`soon` (2 h), `today`, `tonight` (starts ≥ 17:00 today), `tomorrow`, weekdays (`sat` only when no content word is "sat"), clock times `3pm`, `3 pm`, `15:00`, `3:30` (both 03:30 and 15:30), `noon` (in progress then, or starting ≤ 30 min after, on the event's days). A bare `7` is not a time. Time words filter only schedule items; a time-only query returns only schedule items. The search field never drops stop words; `SearchQuery.keywords()` (stop words removed) is only for questions (assistant).
- **Results**: kind icon, title with the match in bold primary, one detail line (`EventSearch.detail`: "Sat 7:30–8:30 PM · Main Stage", "Food · Street tacos", "Sat 3:55 PM · body…", "Nov 14–15 · address"; absolute times, never relative), Now/Next/Ended label, distance + arrow for locations, a heart for locations and schedule items.
- **Liked** (hearts; the UI says "like" since the assistant spec §0, identifiers / prefs / API-009 names keep "heart"): once anything is liked, the empty-state suggestions include a **Liked** chip that opens the hearted list (`EventSearch.hearted`: hearted schedule items in time order, then hearted locations in the organizer's order); it is not a query word.
- **Navigation**: a tapped result opens its detail on the sheet's own back stack (`SearchEntry`, `SearchDetail`; Back returns), so items of tabs the layout hides still open; location ↔ schedule links push further entries (`search.open` logged). External requests (notifications, Live Update links; `NavigationController.route`) open the item on its own tab (Places / Schedule / Map / Updates) when the layout shows it (notifications scroll to and briefly highlight the item), otherwise in the search sheet (`SearchRequest.detail`); searches (`attnd-open://…/search?q=`) open the sheet with the query.
- **Usage**: the existing `search` metric only, counted exactly like the per-tab fields (`rememberSearchReporter`: IME search or a non-empty query settled for 1.5 s; never the text). No `tab_view` for search; detail views count `location_view` / `schedule_item_view` as elsewhere.
