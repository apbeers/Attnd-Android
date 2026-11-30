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
    /** Home with the Live Update posted; the script opens the notification shade over it. */
    LIVE("live");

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
) {
    /** The organizer tab to show, or null for the launch screen and Home. */
    val tab: Tab?
        get() = when (screen) {
            ScreenshotScreen.LAUNCH, ScreenshotScreen.HOME, ScreenshotScreen.ASSISTANT, ScreenshotScreen.LIVE -> null
            ScreenshotScreen.MAP -> Tab.MAP
            ScreenshotScreen.LOCATIONS, ScreenshotScreen.LOCATION -> Tab.LOCATIONS
            ScreenshotScreen.SCHEDULE -> Tab.SCHEDULE
            ScreenshotScreen.NOTIFICATIONS -> Tab.NOTIFICATIONS
        }

    /** The navigation item to select, or null for the launch screen. */
    val eventTab: EventTab?
        get() = if (current) EventTab.HOME else tab?.let(EventTab::of)

    /**
     * Home, Ask Attnd and the Live Update: the navigation with Home and the event's layouts, and a My schedule
     * [seed]ed in memory. The other screens keep today's tabs and the built-in screens.
     */
    val current: Boolean
        get() = screen == ScreenshotScreen.HOME || screen == ScreenshotScreen.ASSISTANT || screen == ScreenshotScreen.LIVE

    /** Ask Attnd is open with its two turns (plans can be made: the rules read the request, no Gemini Nano). */
    val showsAssistant: Boolean get() = screen == ScreenshotScreen.ASSISTANT

    /** The Live Update is posted (without reminders, alarms or the urgent mode). */
    val postsLiveUpdate: Boolean get() = screen == ScreenshotScreen.LIVE

    /** The location whose detail to open (only for [ScreenshotScreen.LOCATION]): exact name, any case. */
    fun focusLocation(locations: List<EventLocation>): EventLocation? {
        if (screen != ScreenshotScreen.LOCATION) return null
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
     * My schedule for the [current] screens (put in memory, never stored): the item on now and the next
     * items that don't overlap it or each other ([SEED_ITEMS] in all; the event's first ones when nothing is
     * on or ahead), then [SEED_PLACES] places without a time, preferring places with nothing scheduled (food,
     * vendors) over the stages. Empty for the other screens.
     */
    fun seed(bundle: EventBundle, now: Instant): List<ScheduleTarget> {
        if (!current) return emptyList()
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
        fun parse(screen: String?, eventCode: String? = null, locationName: String? = null): ScreenshotRequest? {
            val parsed = ScreenshotScreen.fromKey(screen) ?: return null
            return ScreenshotRequest(
                screen = parsed,
                eventCode = eventCode?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_EVENT_CODE,
                locationName = locationName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_LOCATION,
            )
        }
    }
}
