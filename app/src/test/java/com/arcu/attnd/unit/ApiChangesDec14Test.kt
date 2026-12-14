package com.arcu.attnd.unit

import com.arcu.attnd.data.api.ApiMapper
import com.arcu.attnd.domain.AboutSummary
import com.arcu.attnd.domain.AssistantContext
import com.arcu.attnd.domain.AssistantConversation
import com.arcu.attnd.domain.AssistantModel
import com.arcu.attnd.domain.AssistantRouter
import com.arcu.attnd.domain.Hearts
import java.time.Instant
import com.arcu.attnd.domain.AssistantBlock
import com.arcu.attnd.domain.AssistantTurn
import com.arcu.attnd.domain.ContextLink
import com.arcu.attnd.domain.ConversationContext
import com.arcu.attnd.domain.EntityRef
import com.arcu.attnd.domain.EventBundle
import com.arcu.attnd.domain.InvolvedParty
import com.arcu.attnd.domain.InvolvedRole
import com.arcu.attnd.domain.LinkKind
import com.arcu.attnd.domain.LinkTap
import com.arcu.attnd.domain.LinkTaps
import com.arcu.attnd.domain.LinkTarget
import com.arcu.attnd.domain.MyScheduleText
import com.arcu.attnd.domain.OpenContext
import com.arcu.attnd.domain.OpenText
import com.arcu.attnd.domain.RefKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * attnd-web API-035 (About summary), API-036 (links for everyone involved, link taps), API-037 (what's open when the
 * chat starts) and API-038 (the heart hint): decoding, the pure rules and the exact words.
 */
class ApiChangesDec14Test {

    private fun bundle(json: String): EventBundle = ApiMapper.parseBundle(json)!!

    // ── API-038 ─────────────────────────────────────────────────────────────

    @Test
    fun heartHint_exactCopy() {
        assertEquals("Tap the heart on any item or place to add it to your schedule.", MyScheduleText.EMPTY)
    }

    // ── API-035 ─────────────────────────────────────────────────────────────

    @Test
    fun aboutSummary_decodedLeniently_bundleOnly() {
        assertEquals("Free fair Sat.", bundle("""{"event":{"id":1,"about_summary":"  Free fair Sat. "}}""").event.aboutSummary)
        assertNull(bundle("""{"event":{"id":1,"about_summary":null}}""").event.aboutSummary)
        assertNull(bundle("""{"event":{"id":1}}""").event.aboutSummary)
        assertNull(bundle("""{"event":{"id":1,"about_summary":"  "}}""").event.aboutSummary)
        // A wrong type never fails the bundle.
        assertEquals("X", bundle("""{"event":{"id":1,"name":"X","about_summary":{"a":1}}}""").event.name)
    }

    @Test
    fun aboutSummary_collapse() {
        val full = "Fort Worth's fair is back.\n\nTwo days of music, food and art on the river. Free entry."
        // A summary: collapsed shows it, Show more / Show less.
        val withSummary = AboutSummary.collapse(full, "Two free days of music and food on the river.")
        assertEquals("Two free days of music and food on the river.", withSummary.collapsedText)
        assertNull(withSummary.collapsedLines)
        assertTrue(withSummary.toggles)
        // The summary equals the full text (trimmed, whitespace collapsed): no button.
        val same = AboutSummary.collapse(full, "  Fort Worth's fair is back. Two days of music, food and art on the river.   Free entry. ")
        assertFalse(same.toggles)
        assertEquals(full, same.collapsedText)
        // Missing / null (older servers): the full text cut to 4 lines with the same buttons.
        for (missing in listOf(null, "", "  ")) {
            val clamp = AboutSummary.collapse(full, missing)
            assertEquals(full, clamp.collapsedText)
            assertEquals(4, clamp.collapsedLines)
            assertTrue(clamp.toggles)
        }
        assertEquals("Show more", AboutSummary.SHOW_MORE)
        assertEquals("Show less", AboutSummary.SHOW_LESS)
        assertEquals("Show the full About text", AboutSummary.SHOW_MORE_DESCRIPTION)
    }

    // ── API-036 ─────────────────────────────────────────────────────────────

    @Test
    fun linkKinds_unknownOrMissingAreWebsite() {
        assertEquals(LinkKind.INSTAGRAM, LinkKind.of("instagram"))
        assertEquals(LinkKind.APPLE_MUSIC, LinkKind.of(" Apple_Music "))
        assertEquals(LinkKind.TICKETS, LinkKind.of("tickets"))
        assertEquals(LinkKind.WEBSITE, LinkKind.of("myspace"))
        assertEquals(LinkKind.WEBSITE, LinkKind.of(null))
        assertEquals(
            listOf("website", "instagram", "facebook", "tiktok", "x", "youtube", "spotify", "apple_music", "bandcamp", "soundcloud",
                "linkedin", "threads", "bluesky", "linktree", "tickets"),
            LinkKind.entries.map { it.key },
        )
        assertEquals(InvolvedRole.SPONSOR, InvolvedRole.of("Sponsor"))
        assertEquals(InvolvedRole.OTHER, InvolvedRole.of("benefactor"))
        assertEquals(InvolvedRole.OTHER, InvolvedRole.of(null))
    }

    @Test
    fun links_decodeKindsPerformersAndInvolved() {
        val b = bundle(
            """
            {"event":{"id":1,"context":{
               "links":[{"title":"Tickets","url":"https://www.eventbrite.com/e/1","kind":"tickets"},{"title":"Site","url":"https://fair.example"},
                        {"url":"https://instagram.com/fair","kind":"instagram"},{"title":"Bad","url":"http://x.example","kind":"x"}],
               "involved":[
                 {"name":"Near Southside Inc.","role":"organizer","note":"Runs the fair","links":[{"title":"Website","url":"https://nearsouthside.example","kind":"website"}]},
                 {"name":"Topo Chico","role":"Sponsor"},
                 {"name":"","role":"sponsor"},
                 {"name":"Mystery","role":"benefactor","links":"nope"},
                 "junk"
               ]}},
             "schedule":[{"id":1001,"name":"Juniper Lane","context":{"performers":[
               {"name":"Juniper Lane","links":[{"title":"Instagram","url":"https://www.instagram.com/junipertx","kind":"instagram"},
                                               {"title":"Odd","url":"https://odd.example","kind":"carrier_pigeon"}]},
               {"name":"No Links"}]}}]}
            """.trimIndent(),
        )
        val context = b.event.context!!
        assertEquals(
            listOf(
                ContextLink("Tickets", "https://www.eventbrite.com/e/1", LinkKind.TICKETS),
                ContextLink("Site", "https://fair.example", LinkKind.WEBSITE),
                ContextLink("Instagram", "https://instagram.com/fair", LinkKind.INSTAGRAM),
            ),
            context.links,
        )
        assertEquals(
            listOf(
                InvolvedParty("Near Southside Inc.", InvolvedRole.ORGANIZER, "Runs the fair", listOf(ContextLink("Website", "https://nearsouthside.example", LinkKind.WEBSITE))),
                InvolvedParty("Topo Chico", InvolvedRole.SPONSOR),
                InvolvedParty("Mystery", InvolvedRole.OTHER),
            ),
            context.involved,
        )
        val performers = b.schedule.first().context!!.performers
        assertEquals(LinkKind.INSTAGRAM, performers[0].links[0].kind)
        assertEquals(LinkKind.WEBSITE, performers[0].links[1].kind)
        assertTrue(performers[1].links.isEmpty())
    }

    @Test
    fun links_olderServers_noKindNoInvolvedNoPerformerLinks() {
        val b = bundle(
            """{"event":{"id":1,"context":{"links":[{"title":"Map","url":"https://fair.example/map"}]}},
               "schedule":[{"id":5,"name":"Set","context":{"performers":[{"name":"Band"}]}}]}""",
        )
        assertEquals(listOf(ContextLink("Map", "https://fair.example/map", LinkKind.WEBSITE)), b.event.context!!.links)
        assertTrue(b.event.context!!.involved.isEmpty())
        assertTrue(b.schedule.first().context!!.performers.first().links.isEmpty())
        // Only involved → the context isn't empty.
        assertEquals(1, bundle("""{"event":{"id":1,"context":{"involved":[{"name":"Org","role":"organizer"}]}}}""").event.context!!.involved.size)
    }

    @Test
    fun linkTap_usageDetail_isTargetDotSha256Prefix() {
        // First 8 hex of SHA-256 (UTF-8) of the URL exactly as sent (attnd-web events/usage.url_hash).
        assertEquals("db988dde", LinkTaps.hash("https://www.instagram.com/junipertx"))
        assertEquals("2dce0a4c", LinkTaps.hash("https://example.com/a"))
        val url = "https://example.com/a"
        assertEquals("e.2dce0a4c", LinkTap(LinkTarget.EVENT, null, url, LinkKind.WEBSITE).usageDetail)
        assertEquals("e.2dce0a4c", LinkTap(LinkTarget.INVOLVED, null, url, LinkKind.WEBSITE).usageDetail)
        assertEquals("l42.2dce0a4c", LinkTap(LinkTarget.LOCATION, 42, url, LinkKind.WEBSITE).usageDetail)
        assertEquals("s1001.2dce0a4c", LinkTap(LinkTarget.SCHEDULE_ITEM, 1001, url, LinkKind.WEBSITE).usageDetail)
        assertEquals("s1001.db988dde", LinkTap(LinkTarget.PERFORMER, 1001, "https://www.instagram.com/junipertx", LinkKind.INSTAGRAM).usageDetail)
        // A place / item target without its id can't be counted.
        assertNull(LinkTap(LinkTarget.LOCATION, null, url, LinkKind.WEBSITE).usageDetail)
        assertEquals("link_tap", LinkTaps.METRIC)
        assertEquals(listOf("event", "involved", "location", "schedule_item", "performer"), LinkTarget.entries.map { it.logName })
    }

    // ── API-037 ─────────────────────────────────────────────────────────────

    private val demo = bundle(
        """
        {"event":{"id":1,"name":"Fair","timezone":"America/Chicago"},
         "locations":[{"id":5,"name":"Taco Row","category":"Food"},{"id":7,"name":"Panther Island Pavilion"}],
         "schedule":[{"id":1001,"name":"Juniper Lane","start_time":"2026-11-15T01:00:00Z","end_time":"2026-11-15T02:00:00Z","location_id":7},
                     {"id":1002,"name":"Other Set","start_time":"2026-11-15T03:00:00Z","location_id":5}],
         "notifications":[{"id":9001,"title":"Set time change","body":"Moved.","send_time":"2026-11-14T20:45:00Z"}]}
        """.trimIndent(),
    )

    @Test
    fun openContext_typesJsonAndUnknownIds() {
        val item = OpenContext.of(EntityRef(RefKind.SCHEDULE, 1001), "schedule", demo)
        assertEquals(OpenContext(OpenContext.Type.SCHEDULE_ITEM, 1001, "schedule"), item)
        assertEquals("""{"type":"schedule_item","id":1001,"tab":"schedule"}""", item.json().toString())
        assertEquals(OpenContext.Type.LOCATION, OpenContext.of(EntityRef(RefKind.LOCATION, 5), "map", demo).type)
        assertEquals(OpenContext.Type.UPDATE, OpenContext.of(EntityRef(RefKind.UPDATE, 9001), "notifications", demo).type)
        val tab = OpenContext.of(null, "home", demo)
        assertEquals("""{"type":"tab","tab":"home"}""", tab.json().toString())
        // An id no longer in the bundle is the tab.
        assertEquals(OpenContext(OpenContext.Type.TAB, null, "schedule"), OpenContext.of(EntityRef(RefKind.SCHEDULE, 4), "schedule", demo))
    }

    @Test
    fun openContext_promptLine() {
        assertEquals(
            "OPEN: Juniper Lane (s1001), Sat 7:00 PM–8:00 PM, Panther Island Pavilion. Questions without a subject are about it.",
            OpenText.promptLine(OpenContext.of(EntityRef(RefKind.SCHEDULE, 1001), "schedule", demo), demo),
        )
        assertEquals(
            "OPEN: Taco Row (l5), Food. Questions without a subject are about it.",
            OpenText.promptLine(OpenContext.of(EntityRef(RefKind.LOCATION, 5), "locations", demo), demo),
        )
        assertEquals(
            "OPEN: Set time change (u9001), Sat 2:45 PM. Questions without a subject are about it.",
            OpenText.promptLine(OpenContext.of(EntityRef(RefKind.UPDATE, 9001), "notifications", demo), demo),
        )
        assertEquals("OPEN: the Schedule tab.", OpenText.promptLine(OpenContext.of(null, "schedule", demo), demo))
        assertEquals("OPEN: the Updates tab.", OpenText.promptLine(OpenContext.of(null, "notifications", demo), demo))
        // ≤ 160 characters, the last sentence kept.
        val long = bundle(
            """{"event":{"id":1,"timezone":"America/Chicago"},"schedule":[{"id":1,"name":"${"Very long name ".repeat(15)}","start_time":"2026-11-15T01:00:00Z"}]}""",
        )
        val line = OpenText.promptLine(OpenContext.of(EntityRef(RefKind.SCHEDULE, 1), "schedule", long), long)
        assertTrue(line.length <= 160)
        assertTrue(line.endsWith("…. Questions without a subject are about it."))
    }

    @Test
    fun openContext_chipWords() {
        assertEquals("Asking about Juniper Lane", OpenText.chip("Juniper Lane"))
        assertEquals("Stop asking about Juniper Lane", OpenText.stop("Juniper Lane"))
    }

    @Test
    fun openFocus_leadsShown_untilAnotherEntityIsShown() {
        val juniper = EntityRef(RefKind.SCHEDULE, 1001)
        val taco = EntityRef(RefKind.LOCATION, 5)
        val earlier = ConversationContext().record(AssistantTurn(listOf(AssistantBlock.PlaceCard(5))))
        val opened = earlier.copy(opened = juniper)
        val effective = opened.effective()
        assertEquals(juniper, effective.focus)
        assertEquals(listOf(juniper, taco), effective.shown)
        assertEquals(listOf(juniper), effective.resolve("it", setOf(RefKind.SCHEDULE, RefKind.LOCATION), demo))
        // Closing the chip falls back to what earlier turns showed.
        assertEquals(earlier, opened.copy(opened = null).effective())
        // An answer about the open item (or one that shows nothing) keeps it; another entity ends it.
        assertEquals(juniper, opened.record(AssistantTurn(listOf(AssistantBlock.ItemCard(1001)))).opened)
        assertEquals(juniper, opened.record(AssistantTurn(listOf(AssistantBlock.Text("When?")))).opened)
        assertNull(opened.record(AssistantTurn(listOf(AssistantBlock.ItemCard(1002)))).opened)
        // Not stored with the conversation.
        assertFalse(opened.encode().containsKey("opened"))
    }

    @Test
    fun openFocus_routerAnswers() {
        val juniper = EntityRef(RefKind.SCHEDULE, 1001)
        fun ctx(opened: EntityRef?) = AssistantContext(
            bundle = demo, hearts = Hearts(), plan = null, now = Instant.parse("2026-11-14T22:00:00Z"),
            memory = ConversationContext(opened = opened).effective(),
            open = OpenContext.of(opened, "schedule", demo),
        )
        fun text(turn: AssistantTurn) = turn.blocks.filterIsInstance<AssistantBlock.Text>().joinToString(" ") { it.text }
        val whenTurn = AssistantRouter.route("When does it start?", ctx(juniper)).turn
        assertEquals("Juniper Lane starts at 7:00 PM on Saturday at Panther Island Pavilion.", text(whenTurn))
        assertTrue(whenTurn.blocks.any { it == AssistantBlock.ItemCard(1001) })
        assertEquals("Juniper Lane starts at 7:00 PM on Saturday at Panther Island Pavilion.", text(AssistantRouter.route("what time", ctx(juniper)).turn))
        val whereTurn = AssistantRouter.route("where's it", ctx(juniper)).turn
        assertEquals("Juniper Lane is at Panther Island Pavilion.", text(whereTurn))
        assertTrue(whereTurn.blocks.any { it == AssistantBlock.PlaceCard(7) })
        // A place opened: "where is it" → its card.
        val place = AssistantRouter.route("where is it", ctx(EntityRef(RefKind.LOCATION, 5))).turn
        assertTrue(place.blocks.any { it == AssistantBlock.PlaceCard(5) })
        // Nothing open: not this rule.
        assertFalse(text(AssistantRouter.route("when does it start", ctx(null)).turn).startsWith("Juniper Lane starts"))
    }

    @Test
    fun openFocus_modelPromptHasOpenLineAfterNow() {
        val juniper = EntityRef(RefKind.SCHEDULE, 1001)
        val c = AssistantContext(
            bundle = demo, hearts = Hearts(), plan = null, now = Instant.parse("2026-11-14T22:00:00Z"),
            memory = ConversationContext(opened = juniper).effective(), open = OpenContext.of(juniper, "schedule", demo),
        )
        val prompt = AssistantModel.toolPrompt("when does it start", c, AssistantConversation(), emptyList(), freshSession = true, limit = 3000).text
        val lines = prompt.lines()
        val now = lines.indexOfFirst { it.startsWith("NOW: ") }
        assertTrue(lines[now + 1].startsWith("OPEN: Juniper Lane (s1001), Sat 7:00 PM"))
        // Leads ITEMS, marked "(it)" in SHOWN.
        assertTrue(lines[lines.indexOf("ITEMS:") + 1].contains("Juniper Lane"))
        assertTrue(prompt.contains("[s1001] Juniper Lane (it)"))
    }
}
