package com.arcu.attnd.domain

import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * "See it work" (attnd-web docs/web/see-it-work-story.md): screenshot mode at a given event-local time. The device
 * clock stays real; instead the bundle is rebased in memory ([apply]): every time moves by [Shift.deltaMillis] and
 * the event's zone becomes a fixed offset, so that the event's first day opens at [opens] and the real "now" reads
 * [clock] (to the minute, a few seconds past it). The shown date is the event day moved by whole days to keep the
 * offset within ±12 h of the zone's own. Updates not sent by then are dropped. Pure; the same cases as iOS's
 * `StoryClock` tests (DisplayLogicTests).
 *
 * [clock] and [opens] are minutes after the event-local midnight.
 */
data class StoryClock(val clock: Int, val opens: Int) {

    data class Shift(
        /** Added to every time of the bundle. */
        val deltaMillis: Long,
        /** The fixed offset the event's times are shown in (whole minutes). */
        val offsetSeconds: Int,
    )

    /** The shift for an event starting at [eventStart] in [zone], at real time [now]; null beyond ±18 h. */
    fun shift(eventStart: Instant, zone: ZoneId, now: Instant): Shift? {
        val day = eventStart.atZone(zone).toLocalDate().atStartOfDay(zone)
        val opensAt = day.plusMinutes(opens.toLong()).toInstant()
        val clockAt = day.plusMinutes(clock.toLong()).toInstant()
        val offset = zone.rules.getOffset(clockAt).totalSeconds
        val ahead = Duration.between(clockAt, now.plusMillis(LEAD_MILLIS)).toMillis() / 1000.0
        val days = floor(ahead / DAY_SECONDS + 0.5)
        val rest = ahead - days * DAY_SECONDS
        // Rounded up to the minute, so "now" reads the clock or a few seconds past it, never a minute early.
        val shown = ceil((offset - rest) / 60.0).toInt() * 60
        if (abs(shown) > MAX_OFFSET_SECONDS) return null
        val deltaSeconds = Duration.between(eventStart, opensAt).toMillis() / 1000.0 + days * DAY_SECONDS + (offset - shown)
        return Shift(Math.round(deltaSeconds * 1000), shown)
    }

    /** The bundle rebased (see the class): times moved into the fixed zone, unsent updates dropped. */
    fun apply(bundle: EventBundle, now: Instant): EventBundle {
        val start = bundle.event.startTime?.toInstant()
            ?: bundle.schedule.mapNotNull { it.startTime?.toInstant() }.minOrNull()
            ?: return bundle
        val shift = shift(start, bundle.event.zone, now) ?: return bundle
        val zone = ZoneOffset.ofTotalSeconds(shift.offsetSeconds)
        fun move(time: OffsetDateTime?): OffsetDateTime? = time?.plus(Duration.ofMillis(shift.deltaMillis))?.withOffsetSameInstant(zone)
        return bundle.copy(
            event = bundle.event.copy(startTime = move(bundle.event.startTime), endTime = move(bundle.event.endTime), timezone = zone.id),
            schedule = bundle.schedule.map { it.copy(startTime = move(it.startTime), endTime = move(it.endTime)) },
            notifications = bundle.notifications.mapNotNull { note ->
                val sent = move(note.sendTime)
                if (sent != null && sent.toInstant().isAfter(now)) null else note.copy(sendTime = sent)
            },
        )
    }

    companion object {
        /** The capture happens a few seconds after the bundle is applied: "now" reads the clock then. */
        const val LEAD_MILLIS = 8_000L
        private const val DAY_SECONDS = 86_400.0
        private const val MAX_OFFSET_SECONDS = 18 * 3600

        /** "13:05" → 785; null for anything else. */
        fun minutes(text: String?): Int? {
            val parts = text?.trim()?.split(":") ?: return null
            if (parts.size != 2 || parts[0].isEmpty() || parts[0].length > 2 || parts[1].length != 2) return null
            val hour = parts[0].toIntOrNull() ?: return null
            val minute = parts[1].toIntOrNull() ?: return null
            if (hour !in 0..23 || minute !in 0..59) return null
            return hour * 60 + minute
        }

        /** Null unless [clock] is "HH:MM"; [opens] defaults to 10:00. */
        fun parse(clock: String?, opens: String?): StoryClock? {
            val at = minutes(clock) ?: return null
            return StoryClock(at, minutes(opens) ?: 600)
        }
    }
}
