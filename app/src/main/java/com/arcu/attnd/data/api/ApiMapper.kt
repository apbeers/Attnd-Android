package com.arcu.attnd.data.api

import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.AppUpdate
import com.arcu.attnd.domain.DisplayConfig
import com.arcu.attnd.domain.Event
import com.arcu.attnd.domain.EventBundle
import com.arcu.attnd.domain.EventLocation
import com.arcu.attnd.domain.EventNotification
import com.arcu.attnd.domain.EventStatus
import com.arcu.attnd.domain.EventTime
import com.arcu.attnd.domain.GeoPoint
import com.arcu.attnd.domain.LogCategory
import com.arcu.attnd.domain.LogLevel
import com.arcu.attnd.domain.NearbyEvent
import com.arcu.attnd.domain.NotificationPriority
import com.arcu.attnd.domain.ScheduleItem
import com.arcu.attnd.domain.ScreenLayouts
import com.arcu.attnd.domain.UpdateLevel
import com.arcu.attnd.domain.WebLinks

/**
 * Converts v2 DTOs into domain models, applying the documented default for every missing key.
 * Objects without an `id` cannot be addressed and are skipped. Pure JVM code (unit tested).
 */
object ApiMapper {

    /**
     * Decodes a bundle response body (or the stored copy). A value of the wrong type is dropped, never the bundle
     * ([LenientJson]). Returns null when it is not valid JSON or has no event.
     */
    fun parseBundle(json: String): EventBundle? {
        val dto: BundleDto? = try {
            val result = LenientJson.decode(ApiJson, BundleDto.serializer(), json)
            result.error?.let { AppLog.caught(it, LogCategory.NET, "parse_bundle.lenient", LogLevel.WARNING) }
            result.value
        } catch (e: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException.
            AppLog.caught(e, LogCategory.NET, "parse_bundle")
            null
        }
        return dto?.let { bundle(it) }
    }

    fun bundle(dto: BundleDto): EventBundle? {
        val event = event(dto.event) ?: return null
        val categories = dto.categories.orEmpty().filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val locations = dto.locations.orEmpty().mapNotNull { location(it) }
        return EventBundle(
            schemaVersion = dto.schemaVersion ?: 2,
            contentVersion = dto.contentVersion ?: event.contentVersion,
            updatedAt = EventTime.parse(dto.updatedAt),
            event = event,
            display = display(dto.display, event, locations),
            categories = categories,
            locations = locations,
            schedule = dto.schedule.orEmpty().mapNotNull { scheduleItem(it) },
            notifications = dto.notifications.orEmpty().mapNotNull { notification(it) },
            liveActivity = ContextMapper.liveActivity(dto.liveActivity),
            layout = ScreenLayouts.decode(dto.layout),
        )
    }

    fun event(dto: EventDto?): Event? {
        dto ?: return null
        val id = dto.id ?: return null
        val paid = dto.paid ?: false
        return Event(
            id = id,
            name = dto.name.orEmpty(),
            eventCode = dto.eventCode.orEmpty(),
            description = dto.description.orEmpty(),
            address = dto.address.orEmpty(),
            coordinate = GeoPoint.of(dto.latitude, dto.longitude),
            startTime = EventTime.parse(dto.startTime),
            endTime = EventTime.parse(dto.endTime),
            timezone = dto.timezone?.takeIf { it.isNotBlank() },
            status = when (dto.status?.lowercase()) {
                "archived" -> EventStatus.ARCHIVED
                "published", null -> EventStatus.PUBLISHED
                else -> EventStatus.UNKNOWN
            },
            paid = paid,
            // Older servers only sent `paid`; an unpaid event is a demo.
            isDemo = dto.isDemo ?: !paid,
            flyerUrl = dto.flyerUrl?.takeIf { it.isNotBlank() },
            accentColor = dto.accentColor?.takeIf { DisplayConfig.parseHexColor(it) != null },
            logoUrl = dto.logoUrl?.takeIf { it.isNotBlank() },
            contentVersion = dto.contentVersion ?: 0,
            joinUrl = dto.joinUrl?.takeIf { it.isNotBlank() },
            websiteUrl = WebLinks.httpsUrl(dto.websiteUrl),
            context = ContextMapper.eventContext(dto.context),
            theme = ContextMapper.theme(dto.theme),
            aboutSummary = dto.aboutSummary?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    fun display(dto: DisplayDto?, event: Event, locations: List<EventLocation> = emptyList()): DisplayConfig {
        val hasFlyer = event.flyerUrl != null
        val hasMap = DisplayConfig.hasMap(dto?.map, locations)
        if (dto == null) return DisplayConfig.defaults(hasFlyer, event.accentColor, event.logoUrl, hasMap)
        return DisplayConfig.resolve(
            rawTabs = dto.tabs,
            rawDefaultTab = dto.defaultTab,
            rawLocationsStyle = dto.locationsStyle,
            rawScheduleStyle = dto.scheduleStyle,
            mapClustering = dto.mapClustering,
            mapFitAll = dto.mapFitAll,
            showLocationImages = dto.showLocationImages,
            enableSearch = dto.enableSearch,
            groupByCategory = dto.groupByCategory,
            rawSecondaryPane = dto.secondaryPane,
            accentColor = dto.accentColor ?: event.accentColor,
            logoUrl = dto.logoUrl ?: event.logoUrl,
            hasFlyer = hasFlyer,
            hasMap = hasMap,
        )
    }

    fun nearby(dto: NearbyItemDto?): NearbyEvent? {
        val event = event(dto?.event) ?: return null
        return NearbyEvent(event, dto?.distanceMiles, dto?.startsInHours)
    }

    fun location(dto: LocationDto?): EventLocation? {
        dto ?: return null
        val id = dto.id ?: return null
        return EventLocation(
            id = id,
            name = dto.name.orEmpty(),
            snippet = dto.snippet.orEmpty(),
            description = dto.description.orEmpty(),
            category = dto.category?.trim()?.takeIf { it.isNotEmpty() },
            website = dto.website?.takeIf { it.isNotBlank() },
            imageUrl = dto.imageUrl?.takeIf { it.isNotBlank() },
            address = dto.address.orEmpty(),
            coordinate = GeoPoint.of(dto.latitude, dto.longitude),
            sortOrder = dto.sortOrder ?: 0,
            tags = tags(dto.tags),
            imageCredit = dto.imageCredit?.trim()?.takeIf { it.isNotEmpty() },
            imageAttributionUrl = WebLinks.httpsUrl(dto.imageAttributionUrl),
            context = ContextMapper.locationContext(dto.context),
        )
    }

    fun scheduleItem(dto: ScheduleItemDto?): ScheduleItem? {
        dto ?: return null
        val id = dto.id ?: return null
        return ScheduleItem(
            id = id,
            name = dto.name.orEmpty(),
            description = dto.description.orEmpty(),
            startTime = EventTime.parse(dto.startTime),
            endTime = EventTime.parse(dto.endTime),
            locationId = dto.locationId,
            locationName = dto.locationName?.takeIf { it.isNotBlank() },
            tags = tags(dto.tags),
            context = ContextMapper.scheduleItemContext(dto.context),
        )
    }

    fun notification(dto: NotificationDto?): EventNotification? {
        dto ?: return null
        val id = dto.id ?: return null
        return EventNotification(
            id = id,
            title = dto.title.orEmpty(),
            body = dto.body.orEmpty(),
            sendTime = EventTime.parse(dto.sendTime),
            priority = if (dto.priority?.trim()?.lowercase() == "urgent") NotificationPriority.URGENT else NotificationPriority.NORMAL,
        )
    }

    /** Tags as sent (API-010: lower case from current servers); nulls and blanks dropped. */
    private fun tags(values: List<String?>?): List<String> = values.orEmpty().filterNotNull().filter { it.isNotBlank() }

    /** Unknown or missing `update` values mean no prompt, so a future state can't lock users out. */
    fun appUpdate(dto: AppStatusDto): AppUpdate = AppUpdate(
        level = when (dto.update?.trim()?.lowercase()) {
            "required" -> UpdateLevel.REQUIRED
            "available" -> UpdateLevel.AVAILABLE
            else -> UpdateLevel.NONE
        },
        latestVersion = dto.latestVersion?.takeIf { it.isNotBlank() },
        updateUrl = dto.updateUrl?.takeIf { it.startsWith("https://") } ?: AppUpdate.PLAY_STORE_URL,
        message = dto.message?.takeIf { it.isNotBlank() },
    )
}
