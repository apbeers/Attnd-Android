package com.arcu.attnd.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * API-037: what was on screen when the floating button opened Ask Attnd (attnd-web `docs/shared/assistant-open.md`).
 * The item detail → [Type.SCHEDULE_ITEM], the place detail (or an open map pin card) → [Type.LOCATION], an update's
 * detail → [Type.UPDATE], otherwise [Type.TAB] with the selected tab. Sent as `context` with a reported answer.
 */
data class OpenContext(val type: Type, val id: Int? = null, val tab: String) {

    enum class Type(val wire: String) {
        SCHEDULE_ITEM("schedule_item"), LOCATION("location"), UPDATE("update"), TAB("tab"),
    }

    /** The entity the chat was opened from (null for a tab). */
    val ref: EntityRef?
        get() = id?.let { id ->
            when (type) {
                Type.SCHEDULE_ITEM -> EntityRef(RefKind.SCHEDULE, id)
                Type.LOCATION -> EntityRef(RefKind.LOCATION, id)
                Type.UPDATE -> EntityRef(RefKind.UPDATE, id)
                Type.TAB -> null
            }
        }

    /** `{"type", "id", "tab"}` for `assistant/reports/` (`id` only for an entity). */
    fun json(): JsonObject = buildJsonObject {
        put("type", type.wire)
        if (type != Type.TAB) id?.let { put("id", it) }
        put("tab", tab)
    }

    companion object {
        /** The tabs the server accepts. */
        val TABS = setOf("home", "map", "locations", "schedule", "notifications", "flyer", "options")

        /** The open context for [ref] on [tab]; an id no longer in [bundle] (or none) is the tab. */
        fun of(ref: EntityRef?, tab: String, bundle: EventBundle): OpenContext {
            val known = ref?.takeIf { it.exists(bundle) }
            return when (known?.kind) {
                RefKind.SCHEDULE -> OpenContext(Type.SCHEDULE_ITEM, known.id, tab)
                RefKind.LOCATION -> OpenContext(Type.LOCATION, known.id, tab)
                RefKind.UPDATE -> OpenContext(Type.UPDATE, known.id, tab)
                null -> OpenContext(Type.TAB, null, tab)
            }
        }
    }
}

/** The open context's words: the chip, its close button, and the model prompt's `OPEN:` line. */
object OpenText {
    const val MAX_LINE = 160
    private const val TAIL = ". Questions without a subject are about it."

    /** The chip above the composer: "Asking about Juniper Lane". */
    fun chip(name: String): String = "Asking about $name"

    /** The chip's close button (accessibility): "Stop asking about Juniper Lane". */
    fun stop(name: String): String = "Stop asking about $name"

    /** "the Schedule tab", "the Updates tab". */
    fun tabName(tab: String): String {
        val title = EventTab.entries.firstOrNull { it.key == tab }?.title ?: if (tab == "options") "Options" else tab.replaceFirstChar { it.uppercase() }
        return "the $title tab"
    }

    /**
     * `OPEN: Juniper Lane (s1001), Sat 7:00 PM–8:00 PM, Panther Island Pavilion. Questions without a subject are
     * about it.` (a place: `OPEN: Taco Row (l5), Food. …`; an update: its title and time; a tab: `OPEN: the Schedule
     * tab.`), ≤ [MAX_LINE] characters (the description is cut, the last sentence stays).
     */
    fun promptLine(open: OpenContext, bundle: EventBundle, locale: Locale = Locale.US): String {
        val ref = open.ref?.takeIf { it.exists(bundle) } ?: return fit("OPEN: ${tabName(open.tab)}", ".")
        val zone = bundle.event.zone
        val dayTime = DateTimeFormatter.ofPattern("EEE h:mm a", locale)
        val time = DateTimeFormatter.ofPattern("h:mm a", locale)
        val parts = mutableListOf<String>()
        when (ref.kind) {
            RefKind.SCHEDULE -> bundle.scheduleItem(ref.id)?.let { item ->
                parts += "${clean(item.name)} (${ref.code})"
                item.startTime?.let { start ->
                    val end = item.endTime?.let { "–" + it.atZoneSameInstant(zone).format(time) }.orEmpty()
                    parts += start.atZoneSameInstant(zone).format(dayTime) + end
                }
                (bundle.location(item.locationId)?.name ?: item.locationName)?.let(::clean)?.takeIf { it.isNotEmpty() }?.let { parts += it }
            }
            RefKind.LOCATION -> bundle.location(ref.id)?.let { place ->
                parts += "${clean(place.name)} (${ref.code})"
                place.category?.let(::clean)?.takeIf { it.isNotEmpty() }?.let { parts += it }
            }
            RefKind.UPDATE -> bundle.notifications.firstOrNull { it.id == ref.id }?.let { update ->
                parts += "${clean(update.title)} (${ref.code})"
                update.sendTime?.let { parts += it.atZoneSameInstant(zone).format(dayTime) }
            }
        }
        return fit("OPEN: " + parts.joinToString(", "), TAIL)
    }

    private fun clean(text: String): String = text.replace(Regex("""\s+"""), " ").trim()

    /** [head] + [tail] within [MAX_LINE], cutting [head] (with "…") when needed. */
    private fun fit(head: String, tail: String): String {
        if (head.length + tail.length <= MAX_LINE) return head + tail
        return head.take(MAX_LINE - tail.length - 1).trimEnd() + "…" + tail
    }

    /** Day name for router answers ("Saturday"). */
    internal fun dayName(day: java.time.DayOfWeek, locale: Locale): String = day.getDisplayName(TextStyle.FULL, locale)
}
