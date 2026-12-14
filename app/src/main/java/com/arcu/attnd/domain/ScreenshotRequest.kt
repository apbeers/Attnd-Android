package com.arcu.attnd.domain

import java.time.Instant

/** The screens `scripts/ci/screenshots.sh` captures for the Play listing. */
enum class ScreenshotScreen(val key: String) {
    LAUNCH("launch"),
    /** The Home tab (the event's `home` layout) with a My schedule made up in memory ([ScreenshotRequest.seed]). */
    HOME("home"),
    MAP("map"),
    LOCATIONS("locations"),
    LOCATION("location"),
    SCHEDULE("schedule"),
    NOTIFICATIONS("notifications"),
    /** Ask Attnd over Home: [ScreenshotRequest.ASK_NEXT] and [ScreenshotRequest.ASK_PLAN], answered by the rules (no Gemini Nano). */
    ASSISTANT("assistant"),
    /** Home with the Live Update posted; the script captures it on the lock screen. */
    LIVE("live"),
    /** Story: the Map tab on the location with the walk from the emulator's position (the only screen with a position). */
    WALK("walk"),
    /** Story: Home with the story's urgent update ([ScreenshotRequest.URGENT_TITLE]) just sent. */
    URGENT("urgent"),
    /** Story: the Live Update after the day, My schedule = the day's last sets ([ScreenshotRequest.wrapSeed]). */
    WRAP("wrap"),
    /** Story: the Schedule tab's My schedule, the next set just added. */
    HEART("heart"),
    /** Story: Ask Attnd over Home answering [ScreenshotRequest.ASK_STORY] (the rules). */
    ASK("ask");

    companion object {
        fun fromKey(key: String?): ScreenshotScreen? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

/**
 * Store-screenshot mode, debug builds only (MainActivity checks `BuildConfig.DEBUG`):
 *
 *     adb shell am start -n com.arcu.attnd.debug/com.arcu.attnd.MainActivity --es attnd_screenshot map
 *
 * joins [eventCode] (default `DEMO`, the always-current demo event) through the normal lookup/join
 * path, then shows [screen] with no launch screen, update banner, status pill, offline notice,
 * snackbar or usage reporting.
 * Optional extras: `attnd_screenshot_event` (event code) and `attnd_screenshot_location` (the
 * location whose detail [ScreenshotScreen.LOCATION] opens, default "Main Stage").
 *
 * Two kinds of screens: [current] ones (Home, Ask Attnd, the Live Update) show the app as it is today, with
 * Home first, the event's own tabs and layouts, and a My schedule [seed]ed in memory (never stored); the
 * others keep the tabs without Home (Map / Locations / Schedule / Updates) and the built-in screens.
 */
data class ScreenshotRequest(
    val screen: ScreenshotScreen,
    val eventCode: String = DEFAULT_EVENT_CODE,
    val locationName: String = DEFAULT_LOCATION,
    /** "See it work": the event-local time the screen shows ([StoryClock]); null for the store screenshots. */
    val storyClock: StoryClock? = null,
) {
    /** The organizer tab to show, or null for the launch screen and Home. */
    val tab: Tab?
        get() = when (screen) {
            ScreenshotScreen.LAUNCH, ScreenshotScreen.HOME, ScreenshotScreen.ASSISTANT, ScreenshotScreen.LIVE,
            ScreenshotScreen.URGENT, ScreenshotScreen.WRAP, ScreenshotScreen.ASK -> null
            ScreenshotScreen.MAP, ScreenshotScreen.WALK -> Tab.MAP
            ScreenshotScreen.LOCATIONS, ScreenshotScreen.LOCATION -> Tab.LOCATIONS
            ScreenshotScreen.SCHEDULE, ScreenshotScreen.HEART -> Tab.SCHEDULE
            ScreenshotScreen.NOTIFICATIONS -> Tab.NOTIFICATIONS
        }

    /** The navigation item to select, or null for the launch screen. */
    val eventTab: EventTab?
        get() = if (current) tab?.let(EventTab::of) ?: EventTab.HOME else tab?.let(EventTab::of)

    /**
     * Home, Ask Attnd and the Live Update: the navigation with Home and the event's layouts, and a My schedule
     * [seed]ed in memory. The other screens keep today's tabs and the built-in screens.
     */
    val current: Boolean
        get() = screen in CURRENT_SCREENS

    /** Ask Attnd is open with its turns (plans can be made: the rules read the request, no Gemini Nano). */
    val showsAssistant: Boolean get() = screen == ScreenshotScreen.ASSISTANT || screen == ScreenshotScreen.ASK

    /** The Live Update is posted (without reminders, alarms or the urgent mode). */
    val postsLiveUpdate: Boolean get() = screen == ScreenshotScreen.LIVE || screen == ScreenshotScreen.WRAP

    /** Only the story's walk tracks the user's position (walk time and route on the map). */
    val showsPosition: Boolean get() = screen == ScreenshotScreen.WALK

    /** The location whose detail ([ScreenshotScreen.LOCATION]) or map card ([ScreenshotScreen.WALK]) opens: exact name, any case. */
    fun focusLocation(locations: List<EventLocation>): EventLocation? {
        if (screen != ScreenshotScreen.LOCATION && screen != ScreenshotScreen.WALK) return null
        val wanted = locationName.trim()
        return locations.firstOrNull { it.name.trim().equals(wanted, ignoreCase = true) }
    }

    /** The map shot shows every pin: fit all pins, no clustering. Other screens keep the organizer's layout. */
    fun adjust(display: DisplayConfig): DisplayConfig =
        if (screen == ScreenshotScreen.MAP) display.copy(mapFitAll = true, mapClustering = false) else display

    /**
     * The bundle as the screenshot shows it: [adjust]ed layout, and no "Demo event" pill (the DEMO
     * event is a demo; the listing shows the app as attendees of a real event see it).
     */
    fun present(bundle: EventBundle): EventBundle =
        bundle.copy(event = bundle.event.copy(isDemo = false), display = adjust(bundle.display))

    /**
     * "See it work": the bundle as the story shows it, in memory only (the repository applies it to every bundle in
     * screenshot mode): rebased by the [storyClock] and, for [ScreenshotScreen.URGENT], with the story's urgent
     * update sent 2 minutes earlier. Unchanged without a clock.
     */
    fun story(bundle: EventBundle, now: Instant): EventBundle {
        val clock = storyClock ?: return bundle
        val rebased = clock.apply(bundle, now)
        if (screen != ScreenshotScreen.URGENT) return rebased
        val urgent = EventNotification(
            id = (rebased.notifications.maxOfOrNull { it.id } ?: 0) + 1,
            title = URGENT_TITLE,
            body = URGENT_BODY,
            sendTime = now.minusSeconds(120).atOffset(java.time.ZoneOffset.UTC),
            priority = NotificationPriority.URGENT,
        )
        return rebased.copy(notifications = listOf(urgent) + rebased.notifications)
    }

    /**
     * My schedule for the [current] screens (put in memory, never stored): the item on now and the next
     * items that don't overlap it or each other ([SEED_ITEMS] in all; the event's first ones when nothing is
     * on or ahead), then [SEED_PLACES] places without a time, preferring places with nothing scheduled (food,
     * vendors) over the stages. Empty for the other screens.
     */
    fun seed(bundle: EventBundle, now: Instant): List<ScheduleTarget> {
        if (!current) return emptyList()
        if (screen == ScreenshotScreen.WRAP) return wrapSeed(bundle, now).map { ScheduleTarget.item(it) }
        val timed = bundle.schedule.filter { it.startTime != null }.sortedWith(compareBy({ it.startTime!!.toInstant() }, { it.id }))
        fun end(item: ScheduleItem): Instant = TimeMatcher.effectiveEnd(item) ?: item.startTime!!.toInstant()
        val onNow = timed.firstOrNull { !it.startTime!!.toInstant().isAfter(now) && end(it).isAfter(now) }
        val ahead = timed.filter { it.startTime!!.toInstant().isAfter(now) }
        val pool = if (onNow == null && ahead.isEmpty()) timed else listOfNotNull(onNow) + ahead
        val items = mutableListOf<ScheduleItem>()
        for (item in pool) {
            if (items.size >= SEED_ITEMS) break
            val last = items.lastOrNull()
            if (last == null || !item.startTime!!.toInstant().isBefore(end(last))) items += item
        }
        val busy = bundle.schedule.mapNotNull { it.locationId }.toSet()
        val places = bundle.locations.sortedBy { it.id in busy }.take(SEED_PLACES)
        return items.map { ScheduleTarget.item(it.id) } + places.map { ScheduleTarget.place(it.id) }
    }

    companion object {
        private val CURRENT_SCREENS = setOf(
            ScreenshotScreen.HOME, ScreenshotScreen.ASSISTANT, ScreenshotScreen.LIVE, ScreenshotScreen.WALK,
            ScreenshotScreen.URGENT, ScreenshotScreen.WRAP, ScreenshotScreen.HEART, ScreenshotScreen.ASK,
        )
        const val EXTRA_STORY_CLOCK = "attnd_story_clock"
        const val EXTRA_STORY_OPENS = "attnd_story_opens"
        /** The story's `ask` turn (iOS `ScreenshotMode.askTurns`). */
        const val ASK_STORY = "Tacos near the main stage"
        const val URGENT_TITLE = "Gates moved to Lot B"
        const val URGENT_BODY = "The main gate is closed for the storm cleanup. Use the Lot B gate on Main St; shuttles run every 10 minutes."

        /**
         * The story's `wrap` My schedule (iOS `ScreenshotMode.wrapSeed`): the day's last items that ended by [now]
         * (within 12 h; the latest end first when picking, at most 3, each at another place and not overlapping the
         * one picked after it), in time order, so the Live Update shows the end-of-day summary.
         */
        fun wrapSeed(bundle: EventBundle, now: Instant): List<Int> {
            data class Timed(val start: Instant, val end: Instant, val item: ScheduleItem)
            val ended = bundle.schedule.mapNotNull { item ->
                val start = item.startTime?.toInstant() ?: return@mapNotNull null
                if (item.locationId == null) return@mapNotNull null
                val end = item.endTime?.toInstant()?.takeIf { it.isAfter(start) } ?: start.plusSeconds(3600)
                if (end.isAfter(now) || !end.isAfter(now.minusSeconds(12 * 3600))) null else Timed(start, end, item)
            }.sortedWith(compareByDescending<Timed> { it.end }.thenByDescending { it.item.id })
            val picked = mutableListOf<Timed>()
            for (entry in ended) {
                if (picked.size >= 3) break
                val later = picked.lastOrNull()
                if (later != null && (entry.end.isAfter(later.start) || entry.item.locationId == later.item.locationId)) continue
                picked += entry
            }
            return picked.reversed().map { it.item.id }
        }

        const val EXTRA_SCREEN = "attnd_screenshot"
        const val EXTRA_EVENT_CODE = "attnd_screenshot_event"
        const val EXTRA_LOCATION = "attnd_screenshot_location"
        const val DEFAULT_EVENT_CODE = "DEMO"
        const val DEFAULT_LOCATION = "Main Stage"

        /**
         * Ask Attnd's first turn (the rules' "what's on" timeline: the next items, so never empty before the gates
         * open, unlike "now") and its plan request (a proposal card).
         */
        const val ASK_NEXT = "What's up next?"
        const val ASK_PLAN = "Plan the rest of my day"

        const val SEED_ITEMS = 3
        const val SEED_PLACES = 2

        /** Null unless [screen] names a known screen. Blank optional values fall back to the defaults. */
        fun parse(
            screen: String?,
            eventCode: String? = null,
            locationName: String? = null,
            storyClock: String? = null,
            storyOpens: String? = null,
        ): ScreenshotRequest? {
            val parsed = ScreenshotScreen.fromKey(screen) ?: return null
            return ScreenshotRequest(
                screen = parsed,
                eventCode = eventCode?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_EVENT_CODE,
                locationName = locationName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_LOCATION,
                storyClock = StoryClock.parse(storyClock, storyOpens),
            )
        }
    }
}
