package com.arcu.attnd.unit

import com.arcu.attnd.data.api.ApiMapper
import com.arcu.attnd.domain.AssistantBlock
import com.arcu.attnd.domain.AssistantFlow
import com.arcu.attnd.domain.AssistantIntent
import com.arcu.attnd.domain.AssistantRouter
import com.arcu.attnd.domain.EventTab
import com.arcu.attnd.domain.PlanTabFlow
import com.arcu.attnd.domain.TurnPath
import com.arcu.attnd.domain.ScheduleItem
import com.arcu.attnd.domain.ScheduleTarget
import com.arcu.attnd.domain.ScreenshotRequest
import com.arcu.attnd.domain.ScreenshotScreen
import com.arcu.attnd.domain.Tab
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenshotRequestTest {

    @Test
    fun parse_knownScreens_withDefaults() {
        val request = ScreenshotRequest.parse(" Map ")
        assertEquals(ScreenshotScreen.MAP, request?.screen)
        assertEquals("DEMO", request?.eventCode)
        assertEquals("Main Stage", request?.locationName)

        val custom = ScreenshotRequest.parse("location", eventCode = " FWFM2026 ", locationName = "Info Booth")
        assertEquals(ScreenshotScreen.LOCATION, custom?.screen)
        assertEquals("FWFM2026", custom?.eventCode)
        assertEquals("Info Booth", custom?.locationName)

        val blanks = ScreenshotRequest.parse("schedule", eventCode = "  ", locationName = "")
        assertEquals("DEMO", blanks?.eventCode)
        assertEquals("Main Stage", blanks?.locationName)
    }

    @Test
    fun parse_homeAssistantAndLive() {
        assertEquals(ScreenshotScreen.HOME, ScreenshotRequest.parse("home")?.screen)
        assertEquals(ScreenshotScreen.ASSISTANT, ScreenshotRequest.parse(" Assistant")?.screen)
        assertEquals(ScreenshotScreen.LIVE, ScreenshotRequest.parse("live")?.screen)
    }

    @Test
    fun current_homeAssistantAndLive_showHome_othersKeepTodaysTabs() {
        for (screen in listOf(ScreenshotScreen.HOME, ScreenshotScreen.ASSISTANT, ScreenshotScreen.LIVE)) {
            val request = ScreenshotRequest(screen)
            assertTrue(request.current)
            assertNull(request.tab)
            assertEquals(EventTab.HOME, request.eventTab)
        }
        for (screen in listOf(ScreenshotScreen.MAP, ScreenshotScreen.LOCATIONS, ScreenshotScreen.LOCATION, ScreenshotScreen.SCHEDULE, ScreenshotScreen.NOTIFICATIONS)) {
            val request = ScreenshotRequest(screen)
            assertFalse(request.current)
            assertEquals(request.tab?.let(EventTab::of), request.eventTab)
        }
        assertNull(ScreenshotRequest(ScreenshotScreen.LAUNCH).eventTab)
        assertTrue(ScreenshotRequest(ScreenshotScreen.ASSISTANT).showsAssistant)
        assertFalse(ScreenshotRequest(ScreenshotScreen.HOME).showsAssistant)
        assertTrue(ScreenshotRequest(ScreenshotScreen.LIVE).postsLiveUpdate)
        assertFalse(ScreenshotRequest(ScreenshotScreen.HOME).postsLiveUpdate)
    }

    private fun item(id: Int, start: String?, end: String?, locationId: Int? = 6) = ScheduleItem(
        id = id, name = "Item $id", description = "",
        startTime = start?.let { OffsetDateTime.parse("2026-11-14T${it}:00-06:00") },
        endTime = end?.let { OffsetDateTime.parse("2026-11-14T${it}:00-06:00") },
        locationId = locationId, locationName = null, tags = emptyList(),
    )

    private fun seedBundle() = ApiMapper.parseBundle(SampleBundles.FULL)!!.copy(
        schedule = listOf(
            item(1, "10:00", "11:00"),
            item(2, "10:45", "11:30"),
            item(3, "11:00", "12:00"),
            item(4, "12:00", "12:30"),
            item(5, "13:00", null),
            item(6, null, null),
        ),
    )

    private fun at(time: String): Instant = OffsetDateTime.parse("2026-11-14T${time}:00-06:00").toInstant()

    @Test
    fun seed_onNowThenNextWithoutOverlaps_thenPlacesWithNothingScheduled() {
        val seed = ScreenshotRequest(ScreenshotScreen.HOME).seed(seedBundle(), at("10:30"))
        assertEquals(
            listOf(ScheduleTarget.item(1), ScheduleTarget.item(3), ScheduleTarget.item(4), ScheduleTarget.place(5), ScheduleTarget.place(7)),
            seed,
        )
    }

    @Test
    fun seed_beforeTheEvent_takesTheFirstItems_afterIt_theEventsFirstOnes() {
        val before = ScreenshotRequest(ScreenshotScreen.LIVE).seed(seedBundle(), at("08:00"))
        assertEquals(listOf(1, 3, 4), before.filter { it == ScheduleTarget.item(it.id) }.map { it.id })
        val after = ScreenshotRequest(ScreenshotScreen.ASSISTANT).seed(seedBundle(), at("23:00"))
        assertEquals(listOf(1, 3, 4), after.filter { it == ScheduleTarget.item(it.id) }.map { it.id })
        // Between items: only what is ahead.
        val between = ScreenshotRequest(ScreenshotScreen.HOME).seed(seedBundle(), at("12:40"))
        assertEquals(listOf(5), between.filter { it == ScheduleTarget.item(it.id) }.map { it.id })
    }

    @Test
    fun seed_tabScreens_isEmpty() {
        assertTrue(ScreenshotRequest(ScreenshotScreen.SCHEDULE).seed(seedBundle(), at("10:30")).isEmpty())
        assertTrue(ScreenshotRequest(ScreenshotScreen.LAUNCH).seed(seedBundle(), at("10:30")).isEmpty())
    }

    /** The Ask Attnd shot has no Gemini Nano: its first question must be answered by the rules, with items, at any time. */
    @Test
    fun askNext_isATimelineFromTheRules_beforeDuringAndAfterTheFirstItems() {
        for (minutes in listOf(-120L, 0L, 120L)) {
            for (plan in listOf(AssistantFixture.plan, null)) {
                val ctx = AssistantFixture.ctx(plan = plan).copy(modelAvailable = false, canPlan = true, now = PlannerFixture.now.plus(Duration.ofMinutes(minutes)))
                val routed = AssistantRouter.route(ScreenshotRequest.ASK_NEXT, ctx)
                assertEquals(AssistantIntent.WHATS_ON, routed.intent)
                assertEquals(TurnPath.SEARCH, AssistantFlow.path(routed.intent, ScreenshotRequest.ASK_NEXT, modelAvailable = false))
                val turn = PlanTabFlow.withoutModel(routed, ScreenshotRequest.ASK_NEXT, ctx)
                val timeline = turn.blocks.filterIsInstance<AssistantBlock.Timeline>().single()
                assertTrue(timeline.ids.isNotEmpty())
            }
        }
    }

    @Test
    fun parse_unknownOrMissingScreen_isNull() {
        assertNull(ScreenshotRequest.parse(null))
        assertNull(ScreenshotRequest.parse(""))
        assertNull(ScreenshotRequest.parse("options"))
    }

    @Test
    fun tab_perScreen() {
        assertNull(ScreenshotRequest(ScreenshotScreen.LAUNCH).tab)
        assertNull(ScreenshotRequest(ScreenshotScreen.HOME).tab)
        assertEquals(Tab.MAP, ScreenshotRequest(ScreenshotScreen.MAP).tab)
        assertEquals(Tab.LOCATIONS, ScreenshotRequest(ScreenshotScreen.LOCATIONS).tab)
        assertEquals(Tab.LOCATIONS, ScreenshotRequest(ScreenshotScreen.LOCATION).tab)
        assertEquals(Tab.SCHEDULE, ScreenshotRequest(ScreenshotScreen.SCHEDULE).tab)
        assertEquals(Tab.NOTIFICATIONS, ScreenshotRequest(ScreenshotScreen.NOTIFICATIONS).tab)
    }

    @Test
    fun focusLocation_byNameIgnoringCase_onlyForLocationScreen() {
        val bundle = ApiMapper.parseBundle(SampleBundles.FULL)!!
        assertEquals(6, ScreenshotRequest(ScreenshotScreen.LOCATION, locationName = "main stage").focusLocation(bundle.locations)?.id)
        assertNull(ScreenshotRequest(ScreenshotScreen.LOCATION, locationName = "Nowhere").focusLocation(bundle.locations))
        assertNull(ScreenshotRequest(ScreenshotScreen.LOCATIONS).focusLocation(bundle.locations))
    }

    @Test
    fun adjust_mapShowsEveryPin_otherScreensKeepTheLayout() {
        val display = ApiMapper.parseBundle(SampleBundles.FULL)!!.display
        assertTrue(display.mapClustering)
        assertFalse(display.mapFitAll)

        val map = ScreenshotRequest(ScreenshotScreen.MAP).adjust(display)
        assertTrue(map.mapFitAll)
        assertFalse(map.mapClustering)
        assertEquals(display.tabs, map.tabs)

        assertSame(display, ScreenshotRequest(ScreenshotScreen.SCHEDULE).adjust(display))
    }

    @Test
    fun present_hidesDemoPill_andAdjustsTheLayout() {
        val bundle = ApiMapper.parseBundle(SampleBundles.FULL)!!
        assertTrue(bundle.event.isDemo)

        val shown = ScreenshotRequest(ScreenshotScreen.MAP).present(bundle)
        assertFalse(shown.event.isDemo)
        assertFalse(shown.display.mapClustering)
        assertEquals(bundle.event.name, shown.event.name)
        assertEquals(bundle.locations, shown.locations)
    }
}
