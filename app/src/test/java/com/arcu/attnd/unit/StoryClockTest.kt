package com.arcu.attnd.unit

import com.arcu.attnd.data.api.ApiMapper
import com.arcu.attnd.domain.EventNotification
import com.arcu.attnd.domain.NotificationPriority
import com.arcu.attnd.domain.ScheduleItem
import com.arcu.attnd.domain.ScreenshotRequest
import com.arcu.attnd.domain.ScreenshotScreen
import com.arcu.attnd.domain.StoryClock
import com.arcu.attnd.domain.Tab
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "See it work" story clock and states: the same cases as iOS's DisplayLogicTests (StoryClock, wrapSeed). */
class StoryClockTest {

    @Test
    fun parsesMinutes() {
        assertEquals(785, StoryClock.minutes("13:05"))
        assertEquals(570, StoryClock.minutes("9:30"))
        assertNull(StoryClock.minutes("24:00"))
        assertNull(StoryClock.minutes("13:5"))
        assertNull(StoryClock.minutes(null))
        assertNull(StoryClock.parse("nope", "10:30"))
        assertEquals(600, StoryClock.parse("13:00", null)?.opens)
    }

    @Test
    fun shift() {
        val chicago = ZoneId.of("America/Chicago")
        val start = Instant.ofEpochSecond(1_796_180_400) // Dec 2, 2026 03:00 UTC = Dec 1 21:00 in Chicago
        val clock = StoryClock(clock = 780, opens = 630) // 13:00, opens 10:30
        // A day later than the event's day: the shown date moves a day; -5:20 shows "now" as 13:00.
        assertEquals(StoryClock.Shift(46_200_000, -19_200), clock.shift(start, chicago, Instant.ofEpochSecond(1_796_235_600)))
        // The same day, seconds past the minute: rounded so "now" never reads a minute early.
        assertEquals(StoryClock.Shift(-33_780_000, -25_620), clock.shift(start, chicago, Instant.ofEpochSecond(1_796_155_651)))
        // An offset beyond ±18 h: no shift.
        val late = StoryClock(clock = 1320, opens = 600)
        assertNull(late.shift(Instant.ofEpochSecond(1_796_241_600), ZoneId.of("Pacific/Kiritimati"), Instant.ofEpochSecond(1_796_266_800)))
    }

    private fun at(epoch: Long): OffsetDateTime = Instant.ofEpochSecond(epoch).atOffset(ZoneOffset.UTC)

    @Test
    fun rebasesTheBundle() {
        val start = 1_796_180_400L
        val now = Instant.ofEpochSecond(1_796_235_600)
        val base = ApiMapper.parseBundle(SampleBundles.FULL)!!
        val bundle = base.copy(
            event = base.event.copy(startTime = at(start), endTime = at(start + 36_000), timezone = "America/Chicago"),
            schedule = listOf(ScheduleItem(1, "Set", "", at(start + 7200), at(start + 11_700), 3, null, emptyList())),
            notifications = listOf(
                EventNotification(1, "Welcome", "", at(start + 300)),
                EventNotification(2, "Later", "", at(start + 19_200)),
            ),
        )
        val rebased = StoryClock(clock = 780, opens = 630).apply(bundle, now)
        val zone = rebased.event.zone
        assertEquals(-19_200, zone.rules.getOffset(now).totalSeconds)
        fun clock(time: OffsetDateTime?) = time!!.atZoneSameInstant(zone).toLocalTime().toString()
        assertEquals("10:30", clock(rebased.event.startTime))
        assertEquals("12:30", clock(rebased.schedule[0].startTime))
        assertEquals("13:45", clock(rebased.schedule[0].endTime))
        assertEquals("13:00", now.atZone(zone).toLocalTime().withSecond(0).toString())
        assertEquals("not sent yet at the story time", listOf(1), rebased.notifications.map { it.id })
    }

    @Test
    fun wrapSeedPicksTheDaysLastSets() {
        val now = 1_000_000L
        fun item(id: Int, start: Long, minutes: Long, place: Int?) =
            ScheduleItem(id, "Set $id", "", at(now + start * 60), at(now + (start + minutes) * 60), place, null, emptyList())
        val schedule = listOf(
            item(1, -15, 30, 10), // still on: not ended
            item(2, -90, 75, 11), // ends 15 min ago: the last
            item(3, -120, 75, 12), // overlaps 2: skipped
            item(4, -180, 75, 11), // same place as 2: skipped
            item(5, -200, 75, 10),
            item(6, -300, 75, 12),
            item(7, -400, 75, 13), // a fourth: over the limit
            item(8, -60, 30, null), // no place: skipped
        )
        val bundle = ApiMapper.parseBundle(SampleBundles.FULL)!!.copy(schedule = schedule)
        assertEquals(listOf(6, 5, 2), ScreenshotRequest.wrapSeed(bundle, Instant.ofEpochSecond(now)))
    }

    @Test
    fun storyStates() {
        val walk = ScreenshotRequest.parse("walk", storyClock = "13:00", storyOpens = "10:30")!!
        assertEquals(StoryClock(780, 630), walk.storyClock)
        assertTrue(walk.current)
        assertTrue(walk.showsPosition)
        assertEquals(Tab.MAP, walk.tab)
        assertEquals(Tab.SCHEDULE, ScreenshotRequest(ScreenshotScreen.HEART).tab)
        assertTrue(ScreenshotRequest(ScreenshotScreen.WRAP).postsLiveUpdate)
        assertTrue(ScreenshotRequest(ScreenshotScreen.ASK).showsAssistant)
        assertNull("no clock: the store screenshots", ScreenshotRequest.parse("home")?.storyClock)
        // urgent: the story's urgent update, newest first, sent 2 minutes before now.
        val now = Instant.ofEpochSecond(1_796_235_600)
        val base = ApiMapper.parseBundle(SampleBundles.FULL)!!
        val urgent = ScreenshotRequest(ScreenshotScreen.URGENT, storyClock = StoryClock(900, 630)).story(base, now)
        val first = urgent.notifications.first()
        assertEquals(ScreenshotRequest.URGENT_TITLE, first.title)
        assertEquals(NotificationPriority.URGENT, first.priority)
        assertEquals(now.minusSeconds(120), first.sendTime!!.toInstant())
        // Without a clock the bundle is unchanged.
        assertEquals(base, ScreenshotRequest(ScreenshotScreen.URGENT).story(base, now))
    }
}
