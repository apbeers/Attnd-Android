package com.arcu.attnd.unit

import com.arcu.attnd.domain.LogCatalogue
import com.arcu.attnd.domain.LogEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The generated catalogue (`domain/LogCatalogue.kt`, from attnd-web `diagnostics/log_catalogue.json` by
 * `scripts/logging/gen.py --android`) agrees with the JSON copy in the test resources, and that copy with
 * attnd-web's when the repo sits next to this one (the equivalent of `gen.py --check`).
 */
class LogCatalogueTest {

    companion object {
        fun catalogueText(): String =
            LogCatalogueTest::class.java.classLoader!!.getResource("log_catalogue.json")!!.readText()

        fun catalogue(): JsonObject = Json.parseToJsonElement(catalogueText()).jsonObject
    }

    @Test
    fun everyGeneratedEventMatchesTheJson() {
        val events = catalogue()["events"]!!.jsonObject
        LogEvent.entries.forEach { e ->
            val spec = events[e.key]?.jsonObject ?: error("${e.key} is not in log_catalogue.json: re-run gen.py")
            assertEquals(e.key, spec["category"]!!.jsonPrimitive.content, e.category.wire)
            assertEquals(e.key, spec["level"]!!.jsonPrimitive.content, e.defaultLevel.wire)
            val required = spec["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            val optional = spec["optional"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            assertEquals(e.key, required, e.requiredFields)
            assertEquals(e.key, (required + optional).toSet(), e.allowedFields)
        }
        // Every app event of the JSON has a generated case.
        val appEvents = events.filter { (_, spec) ->
            spec.jsonObject["sources"]?.jsonArray?.any { it.jsonPrimitive.content in setOf("android", "ios") } == true
        }.keys
        assertEquals(appEvents, LogEvent.entries.map { it.key }.toSet())
        assertEquals(LogEvent.ERROR_CAUGHT, LogEvent.of("error.caught"))
        assertEquals(catalogue()["version"]!!.jsonPrimitive.content.toInt(), LogCatalogue.RECORD_VERSION)
        assertEquals(catalogue()["production_upload"]!!.jsonObject["breadcrumbs"]!!.jsonPrimitive.content.toInt(), LogCatalogue.BREADCRUMBS)
    }

    @Test
    fun eventNamesHaveTheCataloguesShape() {
        val shape = Regex("""^[a-z][a-z0-9_]*(\.[a-z0-9_]+){1,4}$""")
        LogEvent.entries.forEach { assertTrue(it.key, shape.matches(it.key) && it.key.length <= 64) }
    }

    @Test
    fun theTestCopyIsAttndWebsCatalogue_whenItIsNextToThisRepo() {
        val web = listOf("../../Attnd-Web", "../Attnd-Web", "../../attnd-web")
            .map { File(it, "diagnostics/log_catalogue.json") }.firstOrNull { it.isFile } ?: return
        assertEquals(
            "app/src/test/resources/log_catalogue.json is stale: run attnd-web scripts/logging/gen.py --android",
            Json.parseToJsonElement(web.readText()), Json.parseToJsonElement(catalogueText()),
        )
    }
}
