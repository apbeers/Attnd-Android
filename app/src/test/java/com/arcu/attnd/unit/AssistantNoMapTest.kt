package com.arcu.attnd.unit

import com.arcu.attnd.domain.AssistantBlock
import com.arcu.attnd.domain.AssistantContext
import com.arcu.attnd.domain.AssistantIntent
import com.arcu.attnd.domain.AssistantRouter
import com.arcu.attnd.domain.BlockJson
import com.arcu.attnd.domain.EventBundle
import com.arcu.attnd.domain.GeoPoint
import com.arcu.attnd.domain.Tab
import com.arcu.attnd.unit.AssistantFixture.atMainStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * API-034 schedule-only events (assistant spec, "No map"): the same cases as iOS `AssistantRouterTests`'
 * no-map cases. The fixture with every coordinate gone, `display.map` false and no Map tab, as the server
 * sends an event whose organizer switched the map off.
 */
class AssistantNoMapTest {

    private val noMap: EventBundle = PlannerFixture.bundle.let { b ->
        b.copy(
            locations = b.locations.map { it.copy(coordinate = null) },
            display = b.display.copy(tabs = b.display.tabs - Tab.MAP, hasMap = false),
        )
    }

    private fun ctx(bundle: EventBundle = noMap, user: GeoPoint? = null) =
        AssistantContext(bundle, PlannerFixture.hearts, AssistantFixture.plan, PlannerFixture.now, user = user)

    private fun texts(input: String, c: AssistantContext) =
        AssistantRouter.route(input, c).blocks.filterIsInstance<AssistantBlock.Text>().map { it.text }

    private fun json(input: String, c: AssistantContext) = BlockJson.encode(AssistantRouter.route(input, c).turn).toString()

    @Test
    fun whatsOn_offersTheMapOnlyWithAMapTab() {
        assertTrue(json("what's on tonight", AssistantFixture.ctx()).contains("Show the map"))
        val routed = AssistantRouter.route("what's on tonight", ctx())
        assertEquals(AssistantIntent.WHATS_ON, routed.intent)
        assertFalse(json("what's on tonight", ctx()).contains("Show the map"))
        // A Map tab hidden by the organizer while places still have pins: no chip either.
        val noTab = PlannerFixture.bundle.let { it.copy(display = it.display.copy(tabs = it.display.tabs - Tab.MAP)) }
        assertFalse(json("what's on tonight", ctx(noTab)).contains("Show the map"))
    }

    @Test
    fun howFar_placeWithoutCoordinate_saysNoMapLocation() {
        assertEquals("Taco Row has no map location.", texts("how far is taco row", ctx(user = atMainStage)).first())
        assertEquals("Taco Row has no map location.", texts("how far is taco row", ctx()).first())
        assertFalse(json("how far is taco row", ctx()).contains("directions"))
        // With a pin and no position: still the location prompt.
        assertEquals("Turn on location to see how far Taco Row is.", texts("how far is taco row", AssistantFixture.ctx()).first())
    }

    @Test
    fun showOnMap_requiresACoordinate() {
        val routed = AssistantRouter.route("show taco row on the map", ctx())
        assertEquals(AssistantIntent.OPEN, routed.intent)
        assertEquals(listOf("Taco Row has no map location."), texts("show taco row on the map", ctx()))
        assertTrue(routed.actions.isEmpty())
        // A schedule item's place without a pin.
        assertEquals(listOf("Main Stage has no map location."), texts("show the prairie lights on the map", ctx()))
        // With a pin: opens the map on it.
        assertEquals(1, AssistantRouter.route("show taco row on the map", AssistantFixture.ctx()).actions.size)
    }

    @Test
    fun nearMe_withoutPins_saysTheEventHasNoMap() {
        for (input in listOf("near me", "food near me", "what's closest")) {
            val routed = AssistantRouter.route(input, ctx(user = atMainStage))
            assertEquals(input, AssistantIntent.NEAR_ME, routed.intent)
            assertEquals(input, AssistantRouter.NO_MAP_TEXT, texts(input, ctx(user = atMainStage)).first())
            assertFalse(input, routed.blocks.any { it is AssistantBlock.MapBlock })
        }
        assertEquals("This event has no map, so I can't tell what's near you.", AssistantRouter.NO_MAP_TEXT)
    }
}
