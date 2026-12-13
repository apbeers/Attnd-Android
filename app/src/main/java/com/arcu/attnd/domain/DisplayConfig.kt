package com.arcu.attnd.domain

/**
 * The organizer's layout choices from the bundle's `display` object, with the client
 * defaults from API_V2.md applied for every missing or unknown value.
 */
enum class Tab(val key: String) {
    MAP("map"),
    LOCATIONS("locations"),
    SCHEDULE("schedule"),
    FLYER("flyer"),
    NOTIFICATIONS("notifications");

    companion object {
        fun fromKey(key: String?): Tab? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

enum class LocationsStyle(val key: String) {
    CARDS("cards"), LIST("list"), GROUPED("grouped");

    companion object {
        fun fromKey(key: String?): LocationsStyle? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

enum class ScheduleStyle(val key: String) {
    TIMELINE("timeline"), BY_DAY("by_day"), BY_LOCATION("by_location"), NOW_NEXT("now_next");

    companion object {
        fun fromKey(key: String?): ScheduleStyle? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

enum class SecondaryPane(val key: String) {
    LOCATIONS("locations"), SCHEDULE("schedule"), NOW_NEXT("now_next"), NONE("none");

    companion object {
        fun fromKey(key: String?): SecondaryPane? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

data class DisplayConfig(
    /**
     * The organizer tabs the navigation shows ([layout]'s, without Home): what "is this tab visible"
     * checks read. Listed, at most five with Home, Flyer cut first ([TabLayout.withHome]).
     */
    val tabs: List<Tab>,
    val defaultTab: Tab,
    val locationsStyle: LocationsStyle,
    val scheduleStyle: ScheduleStyle,
    val mapClustering: Boolean,
    val mapFitAll: Boolean,
    val showLocationImages: Boolean,
    val enableSearch: Boolean,
    val groupByCategory: Boolean,
    val secondaryPane: SecondaryPane,
    /** `#RRGGBB`, or null for the default brand colour. */
    val accentColor: String?,
    val logoUrl: String?,
    /** The navigation (iOS `TabLayout`): Home first and the default, then the event's tabs. */
    val layout: TabLayout = TabLayout.resolve(null, null, hasFlyer = false),
    /** The navigation of the tab screens' store screenshots: the listed tabs without Home (Home's own shot uses [layout]). */
    val legacyLayout: TabLayout = TabLayout.resolve(null, null, hasFlyer = false, screenshotMode = true),
    /**
     * API-034: the event has a map (`display.map`, else [hasMap]'s fallback). False for a schedule-only event:
     * no Map tab (even when listed), no location UI (onboarding card, permission row, GPS), no `pins` layout fact,
     * and the assistant never offers the map.
     */
    val hasMap: Boolean = true,
) {
    /** The navigation for the mode. */
    fun tabLayout(screenshotMode: Boolean): TabLayout = if (screenshotMode) legacyLayout else layout

    companion object {
        val DEFAULT_LOCATIONS_STYLE = LocationsStyle.LIST
        val DEFAULT_SCHEDULE_STYLE = ScheduleStyle.BY_DAY
        const val DEFAULT_MAP_CLUSTERING = false
        const val DEFAULT_MAP_FIT_ALL = true
        const val DEFAULT_SHOW_LOCATION_IMAGES = true
        const val DEFAULT_ENABLE_SEARCH = true
        const val DEFAULT_GROUP_BY_CATEGORY = false
        val DEFAULT_SECONDARY_PANE = SecondaryPane.LOCATIONS

        /** Most items a Material navigation bar holds; extra listed tabs are dropped (no overflow item). */
        const val MAX_TABS = 5

        /** `[map, locations, schedule, notifications]`, plus `flyer` when the event has a flyer. */
        fun defaultTabs(hasFlyer: Boolean): List<Tab> = buildList {
            add(Tab.MAP)
            add(Tab.LOCATIONS)
            add(Tab.SCHEDULE)
            if (hasFlyer) add(Tab.FLYER)
            add(Tab.NOTIFICATIONS)
        }

        /**
         * Resolves the raw values of a `display` object. Every argument is nullable because
         * every key may be missing; [rawTabs] may also contain unknown values, which are dropped.
         */
        fun resolve(
            rawTabs: List<String?>?,
            rawDefaultTab: String?,
            rawLocationsStyle: String?,
            rawScheduleStyle: String?,
            mapClustering: Boolean?,
            mapFitAll: Boolean?,
            showLocationImages: Boolean?,
            enableSearch: Boolean?,
            groupByCategory: Boolean?,
            rawSecondaryPane: String?,
            accentColor: String?,
            logoUrl: String?,
            hasFlyer: Boolean,
            hasMap: Boolean = true,
        ): DisplayConfig {
            // `display.tabs` as sent, `home` included (unknown keys dropped; none = the defaults).
            var listed = rawTabs?.mapNotNull { EventTab.fromKey(it) }?.distinct()?.takeIf { it.isNotEmpty() }
            if (!hasMap) listed = withoutMap(listed, hasFlyer)
            val requestedEventTab = EventTab.fromKey(rawDefaultTab)
            val layout = TabLayout.resolve(listed, requestedEventTab, hasFlyer)
            val legacyLayout = TabLayout.resolve(listed, requestedEventTab, hasFlyer, screenshotMode = true)
            // The navigation bar holds only event tabs, never a "more" item: at most MAX_TABS with Home.
            val tabs = layout.organizerTabs
            val requestedDefault = Tab.fromKey(rawDefaultTab)
            val defaultTab = when {
                requestedDefault != null && requestedDefault in tabs -> requestedDefault
                Tab.MAP in tabs -> Tab.MAP
                else -> tabs.firstOrNull() ?: Tab.MAP
            }
            return DisplayConfig(
                tabs = tabs,
                defaultTab = defaultTab,
                locationsStyle = LocationsStyle.fromKey(rawLocationsStyle) ?: DEFAULT_LOCATIONS_STYLE,
                scheduleStyle = ScheduleStyle.fromKey(rawScheduleStyle) ?: DEFAULT_SCHEDULE_STYLE,
                mapClustering = mapClustering ?: DEFAULT_MAP_CLUSTERING,
                mapFitAll = mapFitAll ?: DEFAULT_MAP_FIT_ALL,
                showLocationImages = showLocationImages ?: DEFAULT_SHOW_LOCATION_IMAGES,
                enableSearch = enableSearch ?: DEFAULT_ENABLE_SEARCH,
                groupByCategory = groupByCategory ?: DEFAULT_GROUP_BY_CATEGORY,
                secondaryPane = SecondaryPane.fromKey(rawSecondaryPane) ?: DEFAULT_SECONDARY_PANE,
                accentColor = accentColor?.takeIf { parseHexColor(it) != null },
                logoUrl = logoUrl?.takeIf { it.isNotBlank() },
                layout = layout,
                legacyLayout = legacyLayout,
                hasMap = hasMap,
            )
        }

        /**
         * API-034: no Map tab without a map, even when listed (or by default); none left but Home → the server's
         * fallback, Schedule and Updates.
         */
        private fun withoutMap(listed: List<EventTab>?, hasFlyer: Boolean): List<EventTab> {
            val tabs = (listed ?: defaultTabs(hasFlyer).map(EventTab::of)).filter { it != EventTab.MAP }
            return if (tabs.any { it != EventTab.HOME }) tabs else tabs + listOf(EventTab.SCHEDULE, EventTab.NOTIFICATIONS)
        }

        /**
         * API-034: `display.map` when sent; when missing (an older server), true when any place has a valid
         * coordinate ([GeoPoint.of]: `0,0` is unknown, already null in [EventLocation.coordinate]).
         */
        fun hasMap(rawMap: Boolean?, locations: List<EventLocation>): Boolean =
            rawMap ?: locations.any { it.coordinate != null }

        /** Defaults for a bundle that has no `display` object at all. */
        fun defaults(hasFlyer: Boolean, accentColor: String? = null, logoUrl: String? = null, hasMap: Boolean = true): DisplayConfig =
            resolve(
                rawTabs = null, rawDefaultTab = null, rawLocationsStyle = null, rawScheduleStyle = null,
                mapClustering = null, mapFitAll = null, showLocationImages = null, enableSearch = null,
                groupByCategory = null, rawSecondaryPane = null,
                accentColor = accentColor, logoUrl = logoUrl, hasFlyer = hasFlyer, hasMap = hasMap,
            )

        /**
         * Parses `#RRGGBB` (or `#AARRGGBB`) into an ARGB long, e.g. `0xFFFF5A1F`.
         * Returns null for anything else.
         */
        fun parseHexColor(value: String?): Long? {
            val hex = value?.trim()?.removePrefix("#") ?: return null
            if (hex.length != 6 && hex.length != 8) return null
            val parsed = hex.toLongOrNull(16) ?: return null
            return if (hex.length == 6) 0xFF000000L or parsed else parsed
        }
    }
}
