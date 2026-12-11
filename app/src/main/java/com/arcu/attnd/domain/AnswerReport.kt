package com.arcu.attnd.domain

/**
 * API-033 "Report this answer" (docs/shared/assistant.md §14a): the reasons, which turns can be reported, the answer's
 * visible text sent with the report, and the log fields (never the text). Pure Kotlin (`AnswerReportTest`).
 */
object AnswerReport {

    /** The four reasons, in the sheet's order; [wire] is what `assistant/reports/` takes. None chosen is allowed. */
    enum class Reason(val wire: String, val label: String) {
        WRONG("wrong", "Wrong or made up"),
        HARMFUL("harmful", "Harmful or dangerous"),
        INAPPROPRIATE("inappropriate", "Offensive or inappropriate"),
        OTHER("other", "Something else"),
    }

    /** What happened to a report (`assistant.report` `result`). */
    enum class Result(val wire: String) { SENT("sent"), FAILED("failed"), REFUSED("refused") }

    /** The longest note the sheet takes (the server cuts at the same length). */
    const val NOTE_MAX = 1_000

    /** Shown after Send, whatever the result (never an error dialog). */
    const val THANKS = "Thanks, the Attnd team will look at it."

    /** The overflow item, and what it reads once this chat reported the turn. */
    const val ACTION = "Report this answer"
    const val REPORTED = "Reported"

    /** An answer turn (finished, with something the person can read besides chips) can be reported; never in screenshot mode. */
    fun canReport(blocks: List<AssistantBlock>, streaming: Boolean, screenshotMode: Boolean): Boolean =
        !screenshotMode && !streaming && blocks.any { it !is AssistantBlock.Chips }

    /**
     * The answer as shown: its text (bold markers dropped), then each component's title and the names it lists, one
     * per line. Chips are buttons, not the answer.
     */
    fun answerText(blocks: List<AssistantBlock>, bundle: EventBundle?): String =
        blocks.flatMap { lines(it, bundle) }.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    private fun lines(block: AssistantBlock, bundle: EventBundle?): List<String> {
        val names = if (bundle == null) emptyList() else AssistantFlow.refs(block).mapNotNull { it.name(bundle) }
        return when (block) {
            is AssistantBlock.Text -> listOf(block.text.replace("**", ""))
            is AssistantBlock.Chips -> emptyList()
            is AssistantBlock.Confirm -> listOf(block.prompt)
            is AssistantBlock.ListBlock -> listOfNotNull(block.title) + names
            is AssistantBlock.Carousel -> listOfNotNull(block.title) + names
            is AssistantBlock.Timeline -> listOfNotNull(block.title) + names
            is AssistantBlock.ComponentBlock ->
                listOfNotNull(block.component.title) + (block.component.block?.let { lines(it, bundle) } ?: emptyList()) +
                    (if (bundle == null) emptyList() else block.component.ids.mapNotNull { it.name(bundle) })
            else -> names
        }
    }

    /** `assistant.report`'s optional fields (the call site adds `result`): the reason when one was chosen, the answer's length. */
    fun logFields(reason: Reason?, answer: String): Map<String, Any?> =
        buildMap {
            reason?.let { put("reason", it.wire) }
            put("answer_len", answer.length)
        }
}
