package com.arcu.attnd.unit

import com.arcu.attnd.data.api.AnswerReportRequest
import com.arcu.attnd.data.api.ApiJson
import com.arcu.attnd.data.api.ApiMapper
import com.arcu.attnd.domain.AnswerReport
import com.arcu.attnd.domain.AssistantBlock
import com.arcu.attnd.domain.EntityRef
import com.arcu.attnd.domain.RefKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** API-033 "Report this answer" (docs/shared/assistant.md §14a). */
class AnswerReportTest {

    private val bundle = ApiMapper.parseBundle(SampleBundles.FULL)!!

    @Test
    fun reasons_inTheSheetsOrder_withTheirWireNames() {
        assertEquals(listOf("wrong", "harmful", "inappropriate", "other"), AnswerReport.Reason.entries.map { it.wire })
        assertEquals(
            listOf("Wrong or made up", "Harmful or dangerous", "Offensive or inappropriate", "Something else"),
            AnswerReport.Reason.entries.map { it.label },
        )
    }

    @Test
    fun answerTurnsCanBeReported_notChipsOnlyStreamingOrScreenshots() {
        val text = listOf(AssistantBlock.Text("Taco Truck is by the gate."), AssistantBlock.Chips(emptyList()))
        assertTrue(AnswerReport.canReport(text, streaming = false, screenshotMode = false))
        assertFalse(AnswerReport.canReport(text, streaming = true, screenshotMode = false))
        assertFalse(AnswerReport.canReport(text, streaming = false, screenshotMode = true))
        assertFalse(AnswerReport.canReport(listOf(AssistantBlock.Chips(emptyList())), streaming = false, screenshotMode = false))
        assertFalse(AnswerReport.canReport(emptyList(), streaming = false, screenshotMode = false))
    }

    @Test
    fun answerText_isTheVisibleTextThenEachComponentsTitleAndNames() {
        val blocks = listOf(
            AssistantBlock.Text("**Taco Truck** has tacos."),
            AssistantBlock.PlaceCard(5),
            AssistantBlock.ListBlock(listOf(EntityRef(RefKind.LOCATION, 6), EntityRef(RefKind.SCHEDULE, 1)), title = "Nearby"),
            AssistantBlock.Chips(emptyList()),
        )
        assertEquals("Taco Truck has tacos.\nTaco Truck\nNearby\nMain Stage\nOpening", AnswerReport.answerText(blocks, bundle))
        assertEquals("Taco Truck has tacos.\nNearby", AnswerReport.answerText(blocks, bundle = null))
    }

    @Test
    fun logFields_neverCarryTheText() {
        assertEquals(mapOf("reason" to "harmful", "answer_len" to 11), AnswerReport.logFields(AnswerReport.Reason.HARMFUL, "Some answer"))
        assertEquals(mapOf("answer_len" to 0), AnswerReport.logFields(null, ""))
        assertEquals(listOf("sent", "failed", "refused"), AnswerReport.Result.entries.map { it.wire })
    }

    @Test
    fun request_matchesTheContract_andLeavesOutWhatIsMissing() {
        val body = ApiJson.encodeToString(
            AnswerReportRequest.serializer(),
            AnswerReportRequest(answer = "Taco Row is by the north gate.", question = "where are the tacos", reason = "wrong", deviceId = "uuid", appVersion = "2.0.190"),
        )
        val json = Json.parseToJsonElement(body) as JsonObject
        assertEquals(setOf("answer", "question", "reason", "device_id", "platform", "app_version"), json.keys)
        assertEquals("android", json["platform"]!!.jsonPrimitive.content)
    }
}
