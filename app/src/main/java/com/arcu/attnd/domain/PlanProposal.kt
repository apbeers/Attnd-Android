package com.arcu.attnd.domain

import java.time.Instant
import java.time.LocalDate

// ── Proposals (edits preview in place) ──────────────────────────────────────

enum class ProposalKind {
    /** Dashed "suggested" rows where they would go (up to [PlanProposals.MAX_OPTIONS]). */
    ADD,

    /** The current row crossed out, with option rows under it. */
    REPLACE,

    /** Remove / move / constraints / versions: the affected rows marked, plus the diff pill. */
    CHANGE,

    /** A shared plan link (API-015): Use this plan / Merge with mine. */
    SHARED,

    /** "Music, food, then more music" (as iOS, Nov 21, 2026): option 0's plan is applied as it is (no action). */
    SEQUENCE,

    /** A new plan from the planner (one list §3): previewed, Apply adds it to My schedule (no action). */
    PLAN,
}

/**
 * One way to apply a proposal: [action] (a `plan_edit` / `plan_version`, applied through the
 * dispatcher with Undo) and its previewed [edit]. [itemId] is the suggested item of an add / replace
 * option, [reason] the planner's reason for it.
 */
data class ProposalOption(
    val label: String,
    val action: AssistantAction?,
    val edit: PlanEdit,
    val itemId: Int? = null,
    val reason: String? = null,
)

/** A plan edit shown in the timeline before it is applied. */
data class PlanProposal(
    val kind: ProposalKind,
    val options: List<ProposalOption>,
    /** REPLACE: the planned item that would go. */
    val target: Int? = null,
    /** The plan day the preview is about (the timeline switches to it). */
    val day: LocalDate? = null,
    /** The pill above the input bar ("−2 items, +1 lunch break"). */
    val pill: String,
    /** The describe text ("Removed A. Added B."), for accessibility and the log. */
    val summary: String,
) {
    val first: ProposalOption get() = options.first()
}

/**
 * Builds proposals from what a turn wants to change (router, model, chips, live hints, shared links).
 * Rules (iOS implements the same):
 * - `plan_version` → CHANGE with that version's preview.
 * - `plan_edit` of a single `add` of an item not in the plan → ADD with that one option.
 * - `plan_edit` of a single `replace` of a planned item → REPLACE: the edit's own replacement first,
 *   then the item's Swap alternatives ([PlannedItem.alternatives]) not in the plan, at most
 *   [MAX_OPTIONS], each previewed as `replace(item, with = option)`. No replacement and no
 *   alternatives → CHANGE (the removal).
 * - every other `plan_edit` → CHANGE.
 * - a turn without such an action whose chips (the "Which one do you mean?" pick) are all single
 *   `add`s → ADD with one option per chip (≤ [MAX_OPTIONS]); all single `replace`s of the same item →
 *   REPLACE with one option per chip.
 * - No plan → no proposal (the turn answers "You don't have a plan yet").
 */
object PlanProposals {
    const val MAX_OPTIONS = 4

    fun isEdit(action: AssistantAction): Boolean = action.name == ActionName.PLAN_EDIT || action.name == ActionName.PLAN_VERSION

    fun fromTurn(turn: AssistantTurn, ctx: AssistantContext): PlanProposal? {
        turn.actions.firstOrNull(::isEdit)?.let { return fromAction(it, ctx) }
        val chips = turn.blocks.filterIsInstance<AssistantBlock.Chips>().flatMap { it.chips }
        if (chips.isEmpty() || !chips.all { it.action.name == ActionName.PLAN_EDIT }) return null
        val plan = ctx.plan ?: return null
        val ops = chips.map { it.action.ops(ctx.bundle, ctx.now)?.singleOrNull() ?: return null }
        if (ops.all { it is PlanOp.Add && it.item !in plan.itemIds }) {
            val options = ops.map { it as PlanOp.Add }.distinctBy { it.item }.take(MAX_OPTIONS)
                .map { op -> option(plan, AssistantAction.planEdit(listOf(op), ctx.bundle), listOf(op), op.item, ctx) }
            return add(plan, options, ctx)
        }
        val replaces = ops.filterIsInstance<PlanOp.Replace>()
        if (replaces.size == ops.size && replaces.map { it.item }.distinct().size == 1 && replaces.all { it.with != null }) {
            val target = replaces.first().item
            val options = replaces.distinctBy { it.with }.take(MAX_OPTIONS)
                .map { op -> option(plan, AssistantAction.planEdit(listOf(op), ctx.bundle), listOf(op), op.with, ctx) }
            return replace(plan, target, options, ctx)
        }
        return null
    }

    fun fromAction(action: AssistantAction, ctx: AssistantContext): PlanProposal? {
        val plan = ctx.plan ?: return null
        val bundle = ctx.bundle
        return when (action.name) {
            ActionName.PLAN_VERSION -> {
                val kind = PlanVersionKind.of(action.string("kind")) ?: return null
                val edit = PlanVersions.make(kind, plan, bundle, ctx.hearts, ctx.now)
                change(listOf(ProposalOption("${kind.label} version", action, edit)), ctx, prefix = "${kind.label}: ")
            }
            ActionName.PLAN_EDIT -> {
                val ops = action.ops(bundle, ctx.now) ?: return null
                val single = ops.singleOrNull()
                when {
                    single is PlanOp.Add && single.item !in plan.itemIds ->
                        add(plan, listOf(option(plan, action, ops, single.item, ctx)), ctx)
                    single is PlanOp.Replace && single.item in plan.itemIds -> {
                        val own = PlanEditor.preview(plan, ops, bundle, ctx.hearts, ctx.now)
                        val chosen = own.diff.added.firstOrNull()
                        val alternatives = plan.items.firstOrNull { it.itemId == single.item }?.alternatives.orEmpty()
                        val ids = (listOfNotNull(chosen) + alternatives).distinct()
                            .filter { it != single.item && it !in plan.itemIds && bundle.scheduleItem(it) != null }
                            .take(MAX_OPTIONS)
                        if (ids.isEmpty()) return change(listOf(ProposalOption(describe(own, bundle), action, own)), ctx)
                        val options = ids.map { id ->
                            if (id == chosen) option(plan, action, ops, id, ctx, own)
                            else {
                                val op = PlanOp.Replace(single.item, with = id)
                                option(plan, AssistantAction.planEdit(listOf(op), bundle), listOf(op), id, ctx)
                            }
                        }
                        replace(plan, single.item, options, ctx)
                    }
                    else -> {
                        val edit = PlanEditor.preview(plan, ops, bundle, ctx.hearts, ctx.now)
                        change(listOf(ProposalOption(describe(edit, bundle), action, edit)), ctx)
                    }
                }
            }
            else -> null
        }
    }

    /** A shared plan (API-015): option 0 = "Use this plan", option 1 (when given) = "Merge with mine". */
    fun shared(current: Plan?, use: Plan, merge: Plan?, bundle: EventBundle): PlanProposal {
        val before = current ?: use.copy(days = emptyList(), fingerprints = emptyMap())
        fun edit(after: Plan) = PlanEdit(before, after, PlanDiff.between(before, after, bundle), emptyList())
        val options = listOfNotNull(
            ProposalOption("Use this plan", null, edit(use)),
            merge?.let { ProposalOption("Merge with mine", null, edit(it)) },
        )
        val edit = options.first().edit
        return PlanProposal(
            ProposalKind.SHARED, options, day = affectedDay(edit, bundle),
            pill = ProposalText.pill(options),
            summary = "Someone shared a plan with ${use.itemIds.size} items.",
        )
    }

    /**
     * One list §3: a new plan from the planner ([Planner.Companion.propose]) previewed against My schedule's
     * day ([current], null when nothing is timed): "Add 6 things to your schedule. 8 items, 10:00 AM – …"
     * with the schedule proposal's pill ("+5 items, +1 lunch break").
     */
    fun newPlan(current: Plan?, plan: Plan, schedule: ScheduleProposal, bundle: EventBundle): PlanProposal {
        // Only the new plan's days: My schedule's other days don't change.
        val days = plan.days.map { it.date }.toSet()
        val before = current?.let { it.copy(days = it.days.filter { d -> d.date in days }) } ?: plan.copy(days = emptyList(), fingerprints = emptyMap())
        val edit = PlanEdit(before, plan, PlanDiff.between(before, plan, bundle), emptyList())
        return PlanProposal(
            ProposalKind.PLAN, listOf(ProposalOption("Add to My Schedule", null, edit)),
            day = affectedDay(edit, bundle), pill = schedule.pillText,
            summary = "${schedule.title}. ${Planner.summary(plan, bundle.event.zone)}.",
        )
    }

    private fun option(plan: Plan, action: AssistantAction, ops: List<PlanOp>, itemId: Int?, ctx: AssistantContext, edit: PlanEdit? = null): ProposalOption {
        val preview = edit ?: PlanEditor.preview(plan, ops, ctx.bundle, ctx.hearts, ctx.now)
        val reason = itemId?.let { id -> preview.after.items.firstOrNull { it.itemId == id }?.reason }
        return ProposalOption(itemId?.let { ctx.bundle.scheduleItem(it)?.name } ?: describe(preview, ctx.bundle), action, preview, itemId, reason)
    }

    private fun add(plan: Plan, options: List<ProposalOption>, ctx: AssistantContext): PlanProposal {
        val bundle = ctx.bundle
        val day = options.firstNotNullOfOrNull { o -> o.itemId?.let { bundle.scheduleItem(it)?.startTime }?.let { EventTime.localDate(it, bundle.event.zone) } }
        return PlanProposal(
            ProposalKind.ADD, options, day = day ?: plan.days.firstOrNull()?.date,
            pill = ProposalText.pill(options),
            summary = if (options.size == 1) describe(options.single().edit, bundle) else "Suggestions: " + options.joinToString(", ") { it.label },
        )
    }

    private fun replace(plan: Plan, target: Int, options: List<ProposalOption>, ctx: AssistantContext): PlanProposal {
        val bundle = ctx.bundle
        val name = bundle.scheduleItem(target)?.name ?: "this item"
        return PlanProposal(
            ProposalKind.REPLACE, options, target = target,
            day = plan.days.firstOrNull { d -> d.items.any { it.itemId == target } }?.date,
            pill = ProposalText.pill(options),
            summary = "Instead of $name: " + options.joinToString(", ") { it.label },
        )
    }

    private fun change(options: List<ProposalOption>, ctx: AssistantContext, prefix: String = ""): PlanProposal {
        val edit = options.first().edit
        return PlanProposal(
            ProposalKind.CHANGE, options, day = affectedDay(edit, ctx.bundle),
            pill = ProposalText.pill(options),
            summary = prefix + describe(edit, ctx.bundle),
        )
    }

    private fun describe(edit: PlanEdit, bundle: EventBundle) = AssistantRouter.describe(edit, bundle)

    /** The first plan day the edit touches (before or after), else the first day of the plan. */
    fun affectedDay(edit: PlanEdit, bundle: EventBundle): LocalDate? {
        val diff = edit.diff
        val ids = diff.removed + diff.added + diff.moved.flatMap { listOf(it.first, it.second) }
        val days = (edit.before.days + edit.after.days)
        val byItem = days.filter { d -> d.items.any { it.itemId in ids } }.map { it.date }
        val byMeal = (diff.mealsRemoved + diff.mealsAdded + diff.mealsMoved).map { it.date }
        return (byItem + byMeal).minOrNull() ?: edit.after.days.firstOrNull()?.date ?: edit.before.days.firstOrNull()?.date
            ?: ids.firstNotNullOfOrNull { bundle.scheduleItem(it)?.startTime }?.let { EventTime.localDate(it, bundle.event.zone) }
    }
}

/** How a timeline row is shown while a proposal is previewed. */
enum class RowMark { NONE, REMOVED, MOVED, REPLACED, ADDED }

/** One row of the My plan timeline (with a proposal's preview merged in). */
sealed interface PreviewRow {
    val start: Instant

    /** A planned item; [movedTo] = the other showing a MOVED row moves to. */
    data class Item(val itemId: Int, override val start: Instant, val mark: RowMark = RowMark.NONE, val movedTo: Int? = null) : PreviewRow

    data class Meal(val slot: MealSlot, override val start: Instant, val locationId: Int?, val mark: RowMark = RowMark.NONE) : PreviewRow

    /** A dashed suggested row: option [index] of the proposal (tap to apply). */
    data class Option(val index: Int, val itemId: Int, override val start: Instant, val reason: String?) : PreviewRow
}

/**
 * The rows of one plan day with a proposal merged in (pure, unit tested):
 * - No proposal: the day's entries as they are.
 * - ADD: each option's item as an [PreviewRow.Option], placed by start time (before the first row
 *   that starts later; after rows starting at the same time; options among themselves by start, id).
 * - REPLACE: the target row marked REPLACED, its options right under it in option order.
 * - CHANGE / SHARED / SEQUENCE (option 0's edit): rows of the day before the edit, removed items REMOVED, moved
 *   items MOVED (with [PreviewRow.Item.movedTo]), removed / moved meals REMOVED / MOVED; items the
 *   edit adds and meal breaks it adds, from the plan after the edit, inserted by start time as ADDED.
 * Options whose item doesn't start on [date] aren't shown on that day.
 */
object PreviewRows {

    fun of(plan: Plan?, proposal: PlanProposal?, date: LocalDate, bundle: EventBundle): List<PreviewRow> {
        val zone = bundle.event.zone
        val edit = proposal?.first?.edit
        val changing = proposal?.kind == ProposalKind.CHANGE || proposal?.kind == ProposalKind.SHARED || proposal?.kind == ProposalKind.SEQUENCE ||
            proposal?.kind == ProposalKind.PLAN
        val basePlan = if (changing) edit!!.before else plan
        val day = basePlan?.days?.firstOrNull { it.date == date }
        val diff = edit?.diff
        val base = day?.entries.orEmpty().map { entry ->
            when (entry) {
                is PlannedItem -> {
                    val moved = if (changing) diff!!.moved.firstOrNull { it.first == entry.itemId }?.second else null
                    val mark = when {
                        proposal?.kind == ProposalKind.REPLACE && entry.itemId == proposal.target -> RowMark.REPLACED
                        !changing -> RowMark.NONE
                        moved != null -> RowMark.MOVED
                        entry.itemId in diff!!.removed -> RowMark.REMOVED
                        else -> RowMark.NONE
                    }
                    PreviewRow.Item(entry.itemId, entry.start, mark, moved)
                }
                is MealBreak -> {
                    val slot = MealSlot(date, entry.kind)
                    val mark = when {
                        !changing -> RowMark.NONE
                        slot in diff!!.mealsMoved -> RowMark.MOVED
                        slot in diff.mealsRemoved -> RowMark.REMOVED
                        else -> RowMark.NONE
                    }
                    PreviewRow.Meal(slot, entry.start, entry.locationId, mark)
                }
            }
        }
        if (proposal == null) return base
        return when (proposal.kind) {
            ProposalKind.ADD -> {
                val options = proposal.options.mapIndexedNotNull { index, option ->
                    val id = option.itemId ?: return@mapIndexedNotNull null
                    val start = bundle.scheduleItem(id)?.startTime?.toInstant() ?: return@mapIndexedNotNull null
                    if (start.atZone(zone).toLocalDate() != date) return@mapIndexedNotNull null
                    PreviewRow.Option(index, id, start, option.reason)
                }.sortedWith(compareBy<PreviewRow.Option> { it.start }.thenBy { it.itemId })
                insert(base, options)
            }
            ProposalKind.REPLACE -> {
                val at = base.indexOfFirst { it is PreviewRow.Item && it.itemId == proposal.target }
                if (at < 0) return base
                val options = proposal.options.mapIndexedNotNull { index, option ->
                    val id = option.itemId ?: return@mapIndexedNotNull null
                    val start = bundle.scheduleItem(id)?.startTime?.toInstant() ?: return@mapIndexedNotNull null
                    PreviewRow.Option(index, id, start, option.reason)
                }
                base.subList(0, at + 1) + options + base.subList(at + 1, base.size)
            }
            ProposalKind.CHANGE, ProposalKind.SHARED, ProposalKind.SEQUENCE, ProposalKind.PLAN -> {
                val after = edit!!.after.days.firstOrNull { it.date == date }
                val added = after?.entries.orEmpty().mapNotNull { entry ->
                    when (entry) {
                        is PlannedItem -> if (entry.itemId in diff!!.added) PreviewRow.Item(entry.itemId, entry.start, RowMark.ADDED) else null
                        is MealBreak -> {
                            val slot = MealSlot(date, entry.kind)
                            if (slot in diff!!.mealsAdded) PreviewRow.Meal(slot, entry.start, entry.locationId, RowMark.ADDED) else null
                        }
                    }
                }
                insert(base, added)
            }
        }
    }

    /** The days the timeline's day switcher offers: the plan's days plus the proposal's added days. */
    fun days(plan: Plan?, proposal: PlanProposal?): List<LocalDate> {
        val own = plan?.days?.filter { it.entries.isNotEmpty() }?.map { it.date }.orEmpty()
        val proposed = proposal?.first?.edit?.after?.days?.filter { it.entries.isNotEmpty() }?.map { it.date }.orEmpty()
        return (own + proposed + listOfNotNull(proposal?.day)).distinct().sorted()
    }

    private fun insert(base: List<PreviewRow>, extra: List<PreviewRow>): List<PreviewRow> {
        val rows = base.toMutableList()
        for (row in extra) {
            val at = rows.indexOfFirst { it.start.isAfter(row.start) }.let { if (it < 0) rows.size else it }
            rows.add(at, row)
        }
        return rows
    }
}

/** The diff pill's text and the Undo pill's label. */
object ProposalText {

    /** The pill (shared assistant §9, as iOS `PlanPreview.pill`): one option → its [diff] text, more → "Pick one of N". */
    fun pill(options: List<ProposalOption>): String =
        if (options.size == 1) diff(options.single().edit.diff) else "Pick one of ${options.size}"

    /** "−2 items, +1 lunch break" (items removed, added, moved; meal breaks removed, added, moved); "No change". */
    fun diff(diff: PlanDiff): String {
        fun items(n: Int) = if (n == 1) "1 item" else "$n items"
        val parts = buildList {
            if (diff.removed.isNotEmpty()) add("−" + items(diff.removed.size))
            if (diff.added.isNotEmpty()) add("+" + items(diff.added.size))
            if (diff.moved.isNotEmpty()) add("${diff.moved.size} moved")
            MealKind.entries.forEach { kind ->
                val label = kind.label.lowercase()
                diff.mealsRemoved.count { it.kind == kind }.takeIf { it > 0 }?.let { add("−$it " + if (it == 1) label else label + "s") }
            }
            MealKind.entries.forEach { kind ->
                val label = kind.label.lowercase()
                diff.mealsAdded.count { it.kind == kind }.takeIf { it > 0 }?.let { add("+$it " + if (it == 1) label else label + "s") }
            }
            MealKind.entries.forEach { kind ->
                if (diff.mealsMoved.any { it.kind == kind }) add("${kind.label.lowercase()} moved")
            }
        }
        return parts.joinToString(", ").ifEmpty { "No change" }
    }
}

/** A typed reply while a proposal is shown. */
sealed interface ProposalReply {
    /** Apply option [index]. */
    data class Apply(val index: Int) : ProposalReply

    /** Clear the preview. */
    data object Cancel : ProposalReply

    /** An option number that isn't there ("option 5" of 3): [text] says so; the preview stays. */
    data class Invalid(val text: String) : ProposalReply

    /** Not a reply: a new turn (the preview is cleared). */
    data object None : ProposalReply

    companion object {
        // The shared word lists (shared assistant §9; iOS `ProposalReply` has the same).
        private val APPLY = setOf(
            "yes", "y", "yeah", "yep", "yup", "sure", "ok", "okay", "do it", "do that", "apply", "apply it", "go ahead",
            "sounds good", "please", "yes please", "that one", "this one", "lets do it", "let s do it", "perfect", "great", "confirm",
        )
        private val CANCEL = setOf(
            "no", "n", "nope", "nah", "cancel", "never mind", "nevermind", "stop", "forget it", "not now", "no thanks",
            "no thank you", "don t", "dont", "not that", "leave it", "keep it",
        )
        private val ORDINALS = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")
            .withIndex().associate { (i, w) -> w to i + 1 } +
            listOf("1st", "2nd", "3rd", "4th", "5th", "6th", "7th", "8th", "9th", "10th").withIndex().associate { (i, w) -> w to i + 1 }
        private val NUMBERS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
            .withIndex().associate { (i, w) -> w to i + 1 }
        private const val PREFIX = """^(?:(?:yes|ok|okay)\s+)?(?:(?:let s |lets )?(?:go with|take|pick|choose|use|apply|add|do)\s+)?(?:the\s+)?"""
        private val ORDINAL = Regex(PREFIX + """(\w+)(?:\s+(?:one|option|choice))?(?:\s+please)?$""")
        private val NUMBERED = Regex(PREFIX + """(?:(?:option|number|choice)\s+(\w+)|no\s+(\d{1,2})|(\d{1,2}|\w+))(?:\s+please)?$""")

        /**
         * yes / do it / … → option 1; "the second (one)", "2nd", "option 3", "option two", "number 2", "#2", "2",
         * "the last one", "go with / take / pick / choose / use the first" → that option; no / cancel / … →
         * [Cancel]; an option number that isn't there → [Invalid] ("There are only 3 options." / "There's only
         * one suggestion.", the proposal stays); anything else → [None].
         */
        fun parse(text: String, optionCount: Int): ProposalReply {
            val cmd = AssistantRouter.command(text.replace("#", " number "))
            if (cmd.isEmpty() || optionCount <= 0) return None
            if (cmd in CANCEL) return Cancel
            if (cmd in APPLY) return Apply(0)
            val number = ORDINAL.find(cmd)?.groupValues?.get(1)?.let { w -> if (w == "last") optionCount else ORDINALS[w] }
                ?: NUMBERED.find(cmd)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { w -> w.toIntOrNull() ?: NUMBERS[w] }
                ?: return None
            if (number !in 1..optionCount) {
                return Invalid(if (optionCount == 1) "There's only one suggestion." else "There are only $optionCount options.")
            }
            return Apply(number - 1)
        }
    }
}

/**
 * The My plan tab's turn rules (pure):
 * - [NEEDS_AI]: without on-device AI, a question gets the note "Needs on-device AI. Here's what
 *   matches." instead of the router's Ask note; a request the router can't read (NO_MATCH) is searched
 *   by its keywords ([SearchQuery.keywords]) under the same note, and when that finds nothing too
 *   it keeps the router's suggestion chips under "Needs on-device AI.".
 * - [inPlace]: intents whose result is the plan itself (show, next, walking, recap) are answered by
 *   the timeline on My plan; their answer card still shows on other tabs.
 */
object PlanTabFlow {
    const val NEEDS_AI = "Needs on-device AI"
    const val PLACEHOLDER = "Change your plan or search…"

    fun withoutModel(routed: RoutedTurn, input: String, ctx: AssistantContext): AssistantTurn {
        if (ctx.modelAvailable) return routed.turn
        return when (routed.intent) {
            AssistantIntent.QUESTION -> AssistantTurn(
                routed.blocks.map { if (it is AssistantBlock.Text && it.text == AssistantRouter.ASK_UNAVAILABLE) AssistantBlock.Text("$NEEDS_AI. Here's what matches.") else it },
                routed.actions,
            )
            AssistantIntent.NO_MATCH -> {
                val keywords = SearchQuery.keywords(AssistantRouter.command(input))
                val tokens = SearchText.words(keywords)
                val results = tokens.flatMap { EventSearch.search(ctx.bundle, it, ctx.now) }.distinctBy { it.kind to it.id }
                    .sortedByDescending { it.score }
                if (results.isEmpty()) {
                    AssistantTurn(listOf(AssistantBlock.Text("$NEEDS_AI.")) + routed.blocks.filter { it !is AssistantBlock.Text }, routed.actions)
                } else {
                    AssistantTurn(BlockValidator.validate(listOf(AssistantBlock.Text("$NEEDS_AI. Here's what matches.")) + AssistantRouter.searchBlocks(results, ctx), ctx.blockContext))
                }
            }
            else -> routed.turn
        }
    }

    private val IN_PLACE = setOf(AssistantIntent.PLAN_SHOW)

    fun inPlace(intent: AssistantIntent): Boolean = intent in IN_PLACE
}

// ── Swap and sequences (as iOS `PlanProposal.swift`) ───────────────────────

/** A swap command's result. */
sealed interface SwapCommand {
    data class Proposal(val proposal: PlanProposal) : SwapCommand
    data class Message(val text: String) : SwapCommand
}

/** A step of a typed sequence. */
enum class SequenceKind { MUSIC, FOOD, DRINKS }

object PlanCommands {

    /**
     * "swap the next thing" / "swap my next one" / "replace Velvet Mesquite" (no "with" / "for"): up to 4 of
     * the planned item's alternatives (the planner's swap list) that haven't started and aren't planned, each a
     * replace (a REPLACE proposal). null: not a swap command (the router takes it).
     */
    fun swap(input: String, ctx: AssistantContext): SwapCommand? {
        val cmd = AssistantRouter.command(input)
        val m = Regex("""^(?:swap|replace|change)\s+(?:out\s+)?(.+)$""").find(cmd) ?: return null
        val phrase = m.groupValues[1]
        if (Regex("""\s(?:with|for)\s""").containsMatchIn(" $phrase ")) return null
        val plan = ctx.plan ?: return SwapCommand.Message(AssistantRouter.NO_PLAN_TEXT)
        val target = if (Regex("""^(?:the |my )?next(?: thing| one| item| act| show)?$""").matches(phrase)) {
            LiveAssist.nextPlanned(plan, ctx.bundle, ctx.now) ?: return SwapCommand.Message("Nothing else is in your plan.")
        } else {
            val ref = (AssistantRouter.resolve(phrase, setOf(RefKind.SCHEDULE), ctx, preferPlanned = true) as? Resolution.Found)?.ref ?: return null
            ctx.bundle.scheduleItem(ref.id) ?: return null
        }
        val planned = plan.items.firstOrNull { it.itemId == target.id } ?: return SwapCommand.Message("${target.name} isn't in your plan.")
        val alternatives = planned.alternatives.mapNotNull { ctx.bundle.scheduleItem(it) }
            .filter { it.id !in plan.itemIds && it.startTime?.toInstant()?.isAfter(ctx.now) == true }
            .take(PlanProposals.MAX_OPTIONS)
        if (alternatives.isEmpty()) return SwapCommand.Message("There's nothing to swap ${target.name} for.")
        val chips = alternatives.map { Chip(it.name, AssistantAction.planEdit(listOf(PlanOp.Replace(target.id, with = it.id)), ctx.bundle)) }
        return PlanProposals.fromTurn(AssistantTurn(listOf(AssistantBlock.Chips(chips))), ctx)?.let { SwapCommand.Proposal(it) }
    }

    private val SEQUENCE_FILLERS = setOf(
        "lets", "let", "s", "do", "some", "more", "a", "an", "the", "and", "then", "first", "go", "get", "grab", "see", "catch", "bit", "of",
        "to", "for", "with", "i", "we", "want", "like", "maybe", "after", "that", "later", "another", "one", "morning", "afternoon", "evening",
        "night", "finally", "end", "start", "live", "good", "great", "something", "quick", "have",
    )
    private val MUSIC = setOf("music", "band", "bands", "show", "shows", "concert", "concerts", "set", "sets", "gig", "act", "acts", "stage")
    private val FOOD = setOf("food", "lunch", "dinner", "tacos", "taco", "bbq", "snack", "snacks", "bite", "meal", "eat", "brunch")
    private val DRINKS = setOf("drinks", "drink", "beer", "beers", "cocktail", "cocktails")

    /** The steps of a sequence, or null (fewer than two, a step that isn't a kind, no "then" / comma). */
    fun sequenceSteps(input: String): List<SequenceKind>? {
        val lower = " " + input.lowercase() + " "
        if (!(lower.contains(" then ") || lower.contains(",") || lower.contains("→") || lower.contains("->"))) return null
        // Normalised text has no punctuation: split on the original's commas and on "then".
        val parts = input.lowercase()
            .replace("→", ",").replace("->", ",").replace(" and then ", ",").replace(" after that ", ",").replace(" then ", ",")
            .split(',').map { SearchText.normalize(it).trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2 || parts.size > 6) return null
        val known = SEQUENCE_FILLERS + MUSIC + FOOD + DRINKS
        return parts.map { part ->
            val words = part.split(' ').filter { it.isNotEmpty() }.toSet()
            val kind = when {
                words.any { it in MUSIC } -> SequenceKind.MUSIC
                words.any { it in FOOD } -> SequenceKind.FOOD
                words.any { it in DRINKS } -> SequenceKind.DRINKS
                else -> return null
            }
            // Every word must be a kind word or a filler (so "music by Juniper Lane" isn't read as a kind).
            if (!known.containsAll(words)) return null
            kind
        }
    }

    /**
     * A plan-like sequence of kinds ("music, food, then more music", "tacos then a band", "morning music,
     * lunch, …") becomes one SEQUENCE proposal (owner, Nov 21, 2026): each step filled from the schedule in
     * order — music = a live-music item in progress or next (later steps: starting after the previous step),
     * food / drinks = the place nearest the previous step at the next quarter hour after it (+ 5 min walk),
     * 45 min (lunch before 4 PM, dinner after) — previewed as the plan with those entries added. null: not a
     * sequence, or a step can't be filled (the router / model answer instead).
     */
    fun sequence(input: String, ctx: AssistantContext): PlanProposal? {
        val steps = sequenceSteps(input) ?: return null
        val bundle = ctx.bundle
        val zone = bundle.event.zone
        var cursor = ctx.now
        var lastPlace: GeoPoint? = ctx.user
        val used = mutableSetOf<Int>()
        val usedPlaces = mutableSetOf<Int>()
        val picked = mutableListOf<PlanEntry>()
        val parts = mutableListOf<String>()
        fun isMusic(item: ScheduleItem) = item.tags.any { SearchText.normalize(it).contains("music") } ||
            bundle.location(item.locationId)?.category?.let { SearchText.normalize(it) == "stage" } == true
        fun matches(location: EventLocation, kind: SequenceKind): Boolean {
            val texts = (listOf(location.category.orEmpty()) + location.tags).map(SearchText::normalize)
            return when (kind) {
                SequenceKind.FOOD -> texts.any { it.contains("food") }
                SequenceKind.DRINKS -> texts.any { it.contains("drink") || it.contains("beer") }
                SequenceKind.MUSIC -> false
            }
        }
        val clock = java.time.format.DateTimeFormatter.ofPattern("h:mm a", ctx.locale)
        fun clock(at: Instant) = at.atZone(zone).format(clock)

        for ((index, step) in steps.withIndex()) {
            when (step) {
                SequenceKind.MUSIC -> {
                    val item = bundle.schedule.filter { item ->
                        val start = item.startTime?.toInstant() ?: return@filter false
                        val end = TimeMatcher.effectiveEnd(item) ?: return@filter false
                        if (item.id in used || !isMusic(item) || !end.isAfter(cursor)) return@filter false
                        // The first step may be on already; later ones start after the previous step.
                        !start.isBefore(cursor) || (index == 0 && !start.isAfter(cursor))
                    }.minWithOrNull(compareBy<ScheduleItem> { it.startTime!!.toInstant() }.thenBy { it.id }) ?: return null
                    val start = item.startTime!!.toInstant()
                    val end = TimeMatcher.effectiveEnd(item)!!
                    used += item.id
                    picked += PlannedItem(item.id, start, end, "In your sequence", null, emptyList(), emptyList())
                    parts += "**${item.name}** (${clock(start)})"
                    cursor = end
                    bundle.location(item.locationId)?.coordinate?.let { lastPlace = it }
                }
                SequenceKind.FOOD, SequenceKind.DRINKS -> {
                    val places = bundle.locations.filter { matches(it, step) && it.id !in usedPlaces }
                    if (places.isEmpty()) return null
                    val from = lastPlace
                    fun distance(l: EventLocation) = if (from == null) Double.POSITIVE_INFINITY else l.coordinate?.let { Geo.distanceMeters(from, it) } ?: Double.POSITIVE_INFINITY
                    val place = places.minWithOrNull(compareBy<EventLocation> { distance(it) }.thenBy { it.sortOrder }.thenBy { it.id })!!
                    usedPlaces += place.id
                    // The next quarter hour after the previous step and a short walk.
                    val earliest = cursor.plusSeconds(5 * 60)
                    val local = earliest.atZone(zone)
                    val roundUp = (15 - local.minute % 15) % 15
                    var start = Instant.ofEpochSecond(earliest.epochSecond + roundUp * 60L - local.second)
                    if (start.isBefore(earliest)) start = start.plusSeconds(15 * 60)
                    val end = start.plusSeconds(MySchedule.DEFAULT_MINUTES * 60L)
                    picked += MealBreak(if (start.atZone(zone).hour < 16) MealKind.LUNCH else MealKind.DINNER, start, end, place.id)
                    parts += "**${place.name}** at ${clock(start)}"
                    cursor = end
                    place.coordinate?.let { lastPlace = it }
                }
            }
        }
        val before = ctx.plan ?: Plan(bundle.event.id, ctx.now, "", PlanPreferences(), emptyList(), emptyMap())
        var days = before.days
        val fingerprints = before.fingerprints.toMutableMap()
        for (entry in picked) {
            if (entry is PlannedItem && entry.itemId in before.itemIds) continue
            val date = entry.start.atZone(zone).toLocalDate()
            val at = days.indexOfFirst { it.date == date }
            days = if (at >= 0) {
                val d = days[at]
                days.toMutableList().also {
                    it[at] = d.copy(
                        entries = (d.entries + entry).sortedWith(compareBy<PlanEntry> { e -> e.start }.thenBy { e -> e.end }),
                        windowStart = minOf(d.windowStart, entry.start), windowEnd = maxOf(d.windowEnd, entry.end),
                    )
                }
            } else {
                (days + PlanDay(date, entry.start, entry.end, listOf(entry))).sortedBy { it.date }
            }
            if (entry is PlannedItem) bundle.scheduleItem(entry.itemId)?.let { fingerprints[entry.itemId] = Planner.fingerprint(it) }
        }
        val after = before.copy(days = days, fingerprints = fingerprints, request = before.request.ifEmpty { input })
        val edit = PlanEdit(before, after, PlanDiff.between(before, after, bundle), emptyList())
        val text = if (parts.size == 2) "${parts[0]}, then ${parts[1]}." else parts.dropLast(1).joinToString(", ") + ", then " + parts.last() + "."
        val sentence = text.replaceFirstChar { it.uppercase() }
        return PlanProposal(
            ProposalKind.SEQUENCE, listOf(ProposalOption("Add to My Schedule", null, edit)),
            day = PlanProposals.affectedDay(edit, bundle), pill = ProposalText.diff(edit.diff), summary = sentence,
        )
    }
}
