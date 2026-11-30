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

The rules (matching, weights, time words, ranking, rows, the My Schedule list, jumps, usage) are shared with iOS:
[`../Attnd-Web/docs/shared/search.md`](../../../Attnd-Web/docs/shared/search.md). This doc says how Android builds
them and where it differs.

## The button (`SearchScreen.kt`)

- `SearchFab`: a Material 3 `FloatingActionButton` on every tab; a search icon ("Search") that opens the search
  sheet, or, with `AppUiState.planButton` (Gemini Nano `AVAILABLE` / `DOWNLOADABLE` / `DOWNLOADING`, never in
  screenshot mode), the **Ask Attnd** button (`AutoAwesome`) that opens Ask Attnd
  ([`assistant.md`](assistant.md)). Hidden while the sheet is open (`showFab = !state.searchOpen`).
- Where it sits: in the wide navigation rail's header when the rail is shown
  (`NavigationSuiteScaffold(primaryActionContent = …)`); on the Map tab otherwise as the FAB of the map's
  `VerticalFloatingToolbar` (`floatingActionButton`, so the two never overlap); elsewhere in the inner `Scaffold`'s
  `floatingActionButton` slot (bottom-end, above the navigation bar).
- `EventTopBar` (same file): the organizer tabs' plain `TopAppBar` with the event logo, event name, and the Options
  gear only on `TabLayout.optionsTab`'s root; Home has no top bar.

## The sheet (`SearchSheet.kt`)

- A full-height `ModalBottomSheet` (Hidden / Expanded only, no drag handle) with a "Search" title row, Back while a
  detail or list is open, and Close. Back (`BackHandler`) pops a detail, then leaves a list, then closes the sheet.
- The field (`OutlinedTextField`, placeholder "Search the event", Clear button, IME action Search) is focused
  150 ms after opening; opened straight onto an item (`SearchRequest.detail`) the keyboard stays hidden.
- The query is searched 150 ms after it stops changing; results recompute with `rememberNow()`. All results are
  listed (`LazyColumn`). Nothing found: "Nothing matches “…”." The keyword retry uses `SearchQuery.keywords` and
  shows its results without a header.
- Empty query: `AssistChip`s in a `FlowRow`: **My Schedule** (`EventSearch.HEARTED_TITLE`, heart icon) once
  anything is liked, then `EventSearch.suggestions`.
- `SearchRequest` (`EventViewModel.kt`) opens the sheet with a query, a detail, or a list (`SearchList.MY_SCHEDULE`,
  or `SAVED_PLACES`: My schedule's places saved without a time, from Home's "saved places" row, titled
  `MyScheduleText.SAVED_PLACES`). Searches from links (`attnd-open://…/search?q=`) open the sheet with the query.

## Search logic (`domain/`)

- `SearchText`: `fold` (NFD, combining marks dropped, lower case; punctuation kept, for clock times), `mapped` →
  `NormalizedText` (each normalised character's source index, for highlights), `words`.
- `SearchQuery.parse(query, vocabulary)` → tokens (deduplicated) + `TimeFilter` (`now`, `next`, `tonight`, `days`
  of `DayWord.Today` / `Tomorrow` / `Weekday`, `clocks`). Clock times are regexes (`CLOCK_12H`, also `3p` and
  `3 p.m.`; `CLOCK_24H`, `12:30` = 00:30 and 12:30; `NOON`, `MIDNIGHT`) run on the folded text before it is split
  into words. A weekday abbreviation is a day word only when it is not in `vocabulary`. `isTimeOnly`: only time
  words.
- `TimeMatcher` evaluates a `TimeFilter` in the event's zone (words of one kind any, every kind all; day words
  and `tonight` by the start day): `TONIGHT_STARTS` 17:00, `CLOCK_WINDOW` 30 min (`[t, t + 30 min)`),
  `effectiveEnd` (no end → `ScheduleGrouping.DEFAULT_ITEM_DURATION`, 1 h). Clock times are checked on
  `searchDays` (the event's date range, at most 31 days, plus every day an item starts on; cached in the index);
  `eventDays` is the planner's and the assistant's list, not search's.
- `EventSearch`: `WEIGHT_PRIMARY` 3 (names, the event code) / `WEIGHT_SECONDARY` 2 / `WEIGHT_TERTIARY` 1,
  `BOOST_NOW` 8, `BOOST_NEXT` 4, `PENALTY_ENDED` −1000, qualities 4 / 3 / 2 / 1, `withinOneEdit`. Ties: kind,
  `Candidate.sortTitle` (normalised), id. `EventSearch.Index` is built once per bundle
  (one cached slot keyed by the bundle's identity); the view model warms it on `Dispatchers.Default` when a bundle
  is applied (`AppLog.section("search_index")`), so typing only scores. The index also keeps the content vocabulary for
  weekday abbreviations.
- `SearchMode.ANY_TOKEN` (any token matches, with `limit`) is for the on-device assistant's context retrieval; the
  sheet uses `ALL_TOKENS`.
- `timing` → `ItemTiming` NOW / NEXT / ENDED; `detail`, `scheduleDetail`, `eventDetail`, `eventDates`,
  `compactTimeRange` ("7:30–8:30 PM", "11:30 AM–12:30 PM", "9:00 PM–Sun 1:00 AM") write the rows' lines in the
  event's zone; `hearted` builds the My Schedule list (items via `ScheduleGrouping.sortChronologically`, locations
  by `sortOrder`, id).
- `SearchQuery.keywords` (stop words in `STOP_WORDS`) is used by the keyword retry, the assistant's retrieval and
  AppFunctions; it returns the question unchanged when only stop words are left ("the who").

## Rows and details

- `ResultRow`: a `ListItem` with the kind icon (`CalendarMonth`, `Place`, `Campaign`, `Event`), the title with
  matches in bold primary, one supporting line `EventSearch.detail`, and a trailing column: the Now / Next label
  (primary) or Ended (on-surface-variant), the `HeartButton` for schedule items and locations, and the
  `DistanceArrow` for locations (nothing without a position or in screenshot mode).
- A tapped result pushes a `SearchEntry` (`SearchScreen.kt`; the stack is saved as text, `encodeStack`) and logs
  `search.open`; `SearchDetail` shows `ScheduleItemDetail` / `LocationDetail` (whose location ↔ schedule links push
  further entries), `NotificationsScreen` scrolled to the update and highlighted (`updatesList = true`; the
  assistant's `SearchDetail` still shows the single update), or `EventInfoScreen`.
- External requests (notifications, Live Update links; `NavigationController.route`) open the item on its own tab
  (Places / Schedule / Map / Updates) when the layout shows it, otherwise in the sheet (`SearchRequest.detail`).

## Usage

`rememberSearchReporter` (`ui/components/Common.kt`, `source` "sheet" here, "tab" in the per-tab `SearchField`s
gated by `display.enableSearch`) reports on IME search or after `SEARCH_SETTLE_MS` (1,500 ms), once per trimmed
query, and logs `search.query` at debug level (the text through `Redact.textFields`). No `tab_view` for search;
details count `location_view` / `schedule_item_view` as elsewhere (`onLocationShown` / `onScheduleItemShown`).

## Tests

`unit/EventSearchTest.kt` (`EventSearchTest`): the shared cases with a fixed `now` of Sat Nov 14, 2026, 1:00 PM
and the "Fort Worth Food & Music Festival" fixture in America/Chicago; plus `withinOneEdit`,
`parse_splitsTimeWordsFromText`, `scores_weightsQualityAndBoosts`, `suggestions_forEmptyQuery`,
`anyTokenMode_findsItemsForQuestions`, `assistantPrompt_containsContextAndParsesCitations`, `openLinks_roundTrip`,
`performerNamesAndGenresAreSearched` and `locationTags_matchWithWeight2_api010`. The `shared…` cases use the same
"Night Fest" fixture and assertions as iOS's `testShared…`.

## Differences from the shared rules

- **Ask Attnd button** also while Gemini Nano is downloadable or downloading: Ask Attnd then shows the Download
  card or its progress and answers with the rule-based router meanwhile ([`assistant.md`](assistant.md)). Kept:
  AICore downloads the model on demand, while iOS's model is managed by the system.
