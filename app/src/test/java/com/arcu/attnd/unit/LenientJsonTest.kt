package com.arcu.attnd.unit

import com.arcu.attnd.data.api.ApiJson
import com.arcu.attnd.data.api.ApiMapper
import com.arcu.attnd.data.api.BundleDto
import com.arcu.attnd.data.api.LenientJson
import com.arcu.attnd.data.api.StatusResponseDto
import com.arcu.attnd.domain.GeoPoint
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Keep decoding lenient": one wrongly typed value drops that value, never the bundle (iOS `lenient` / `lossyArray`). */
class LenientJsonTest {

    private val wronglyTyped = """
        {
          "schema_version": 2, "content_version": {"oops": 1},
          "event": {"id": 1, "name": {"en": "Fair"}, "event_code": "FAIR", "latitude": "north", "longitude": -97.3,
                    "timezone": "America/Chicago", "paid": "maybe", "context": {"anything": [1, "two"]}},
          "display": {"tabs": "schedule", "map_clustering": 3},
          "categories": ["Food", {"name": "Stage"}, 7],
          "locations": [
            {"id": 5, "name": "Taco Stand", "latitude": 32.75, "longitude": -97.33, "tags": "vegan"},
            ["not", "a", "place"],
            {"id": "six", "name": "No id"},
            {"id": 7, "name": "Main Stage", "sort_order": "1", "latitude": "32.76", "longitude": -97.34}
          ],
          "schedule": [{"id": 9, "name": "Opening", "location_id": [5], "start_time": "2026-12-12T10:00:00-06:00"}],
          "notifications": {"id": 1}
        }
    """.trimIndent()

    @Test
    fun wronglyTypedFields_areDropped_theRestOfTheBundleSurvives() {
        // The strict decoder fails the whole bundle on these.
        assertTrue(runCatching { ApiJson.decodeFromString(BundleDto.serializer(), wronglyTyped) }.exceptionOrNull() is SerializationException)

        val bundle = ApiMapper.parseBundle(wronglyTyped)
        assertNotNull(bundle)
        bundle!!
        assertEquals(1, bundle.event.id)
        assertEquals("FAIR", bundle.event.eventCode)
        // The bad latitude is dropped, so the event has no coordinate (never a half-wrong one).
        assertNull(bundle.event.coordinate)
        // A number where a string is expected is read as text (ApiJson is lenient); objects are dropped.
        assertEquals(listOf("Food", "7"), bundle.categories)
        // The array is not a place, "six" is not an id (no id = skipped); quoted numbers still count.
        assertEquals(listOf(5, 7), bundle.locations.map { it.id })
        assertEquals(GeoPoint(32.76, -97.34), bundle.locations.last().coordinate)
        assertEquals(emptyList<String>(), bundle.locations.first().tags)
        assertEquals(listOf(9), bundle.schedule.map { it.id })
        assertNull(bundle.schedule.first().locationId)
        assertEquals(emptyList<Any>(), bundle.notifications)
    }

    @Test
    fun validJson_takesTheFastPath() {
        val result = LenientJson.decode(ApiJson, StatusResponseDto.serializer(), """{"status": "ok", "event_id": 4}""")
        assertFalse(result.repaired)
        assertNull(result.error)
        assertEquals(4, result.value.eventId)
    }

    @Test
    fun repairedResponse_saysSo() {
        val result = LenientJson.decode(ApiJson, StatusResponseDto.serializer(), """{"status": ["ok"], "event_id": 4, "subscribed": "yes"}""")
        assertTrue(result.repaired)
        assertNotNull(result.error)
        assertNull(result.value.status)
        assertNull(result.value.subscribed)
        assertEquals(4, result.value.eventId)
    }

    @Test
    fun malformedJson_stillFails() {
        assertNull(ApiMapper.parseBundle("{not json"))
        assertTrue(runCatching { LenientJson.decode(ApiJson, StatusResponseDto.serializer(), "{\"status\": ") }.isFailure)
    }
}
