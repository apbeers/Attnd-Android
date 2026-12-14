package com.arcu.attnd.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.arcu.attnd.domain.AboutText
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.arcu.attnd.domain.AboutSummary
import com.arcu.attnd.domain.Event
import com.arcu.attnd.ui.sections.InvolvedSection
import com.arcu.attnd.domain.AssistantBlock
import com.arcu.attnd.domain.Component
import com.arcu.attnd.domain.EntityRef
import com.arcu.attnd.domain.EventBundle
import com.arcu.attnd.domain.EventNotification
import com.arcu.attnd.domain.EventTime
import com.arcu.attnd.domain.HomeHeaderText
import com.arcu.attnd.domain.HomeUrgent
import com.arcu.attnd.domain.MySchedule
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import com.arcu.attnd.domain.MyScheduleText
import com.arcu.attnd.domain.MyScheduleRow
import com.arcu.attnd.domain.RefKind
import com.arcu.attnd.domain.ScheduleEntryKind
import com.arcu.attnd.domain.ScheduleGrouping
import com.arcu.attnd.ui.assistant.AssistantBlockView
import com.arcu.attnd.ui.assistant.BlockActions
import com.arcu.attnd.ui.assistant.Carousel
import com.arcu.attnd.ui.assistant.EntityList
import com.arcu.attnd.ui.assistant.Gallery
import com.arcu.attnd.ui.assistant.ItemCard
import com.arcu.attnd.ui.assistant.LocalBlockActions
import com.arcu.attnd.ui.assistant.MapBlock
import com.arcu.attnd.ui.assistant.NowNextStrip
import com.arcu.attnd.ui.assistant.PlaceCard
import com.arcu.attnd.ui.assistant.Timeline
import com.arcu.attnd.ui.assistant.TurnControls
import com.arcu.attnd.ui.sections.AmenitiesSection
import com.arcu.attnd.ui.sections.FaqSection
import com.arcu.attnd.ui.sections.HoursSection
import com.arcu.attnd.ui.sections.LinksSection
import com.arcu.attnd.domain.LinkTarget
import com.arcu.attnd.ui.sections.MenuSection
import com.arcu.attnd.ui.sections.PerformersSection
import com.arcu.attnd.ui.sections.SectionCard
import com.arcu.attnd.ui.sections.SectionTitle
import com.arcu.attnd.ui.sections.TextSection
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ListItem
import com.arcu.attnd.domain.ContextFacts
import com.arcu.attnd.domain.EventLocation
import com.arcu.attnd.domain.LayoutScreen
import com.arcu.attnd.domain.ScheduleItem
import com.arcu.attnd.ui.screens.AtThisLocation
import com.arcu.attnd.ui.screens.DirectionsButton
import com.arcu.attnd.ui.screens.ItemCountdown
import com.arcu.attnd.ui.screens.ItemHeader
import com.arcu.attnd.ui.screens.NowNextLine
import com.arcu.attnd.ui.screens.PlaceHeader
import com.arcu.attnd.ui.screens.PlaceLink
import com.arcu.attnd.ui.screens.PlaceWalkCard
import com.arcu.attnd.ui.sections.FactsSection
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The one renderer (iOS `ComponentView` + `ScreenComponentView`): every component of the catalogue
 * (`domain/Component.kt`) — Home's sections, the same components in chat answers, and the chat's own
 * blocks — drawn by [ComponentView]. Screen components are drawn in the Home tab's style (the iOS
 * reference) and reuse the assistant's cards (`AssistantBlocksUi.kt`, through [LocalBlockActions]);
 * chat blocks go to [AssistantBlockView]. The detail screens (`LocationDetail.kt`, `ScheduleDetail.kt`,
 * `EventInfoScreen.kt`) hand their sections here too, with their screen ([Component.screen]) and subject
 * ([DetailHost]): where a type looks different there (List-style sections with more room), the branch says so and
 * calls the screen's own part (`ItemHeader`, `PlaceHeader`…).
 */

/** What screen components need beyond [LocalBlockActions] (Home provides it; chat answers may not). */
@Immutable
class ComponentHost(
    val mySchedule: MySchedule? = null,
    val dismissedUrgent: Set<Int> = emptySet(),
    /** Home's urgent card swiped away (Undo is the caller's). */
    val onDismissUrgent: ((Int) -> Unit)? = null,
    /** The event info screen (FAQ's "All questions"). */
    val onEventInfo: (() -> Unit)? = null,
    /** Home's gear when Home is the Options tab. */
    val onOptions: (() -> Unit)? = null,
    /** The newest unread update of the last day (`update_banner`, catalogue 2) and its ✕ / swipe. */
    val updateBanner: EventNotification? = null,
    val onDismissUpdate: ((Int) -> Unit)? = null,
    /** Home's "3 saved places" row: the saved places list. */
    val onSavedPlaces: (() -> Unit)? = null,
    /** The Home tab (not a chat answer): Home's `about` is collapsed to the summary first (API-035). */
    val isHome: Boolean = false,
)

val LocalComponentHost = staticCompositionLocalOf { ComponentHost() }

/** [BlockActions] with cards opening through [onOpen] (Home: on the item's tab). */
fun BlockActions.withOpen(onOpen: (EntityRef) -> Unit) = BlockActions(
    bundle = bundle, plan = plan, hearts = hearts, onOpen = onOpen,
    onChip = onChip, onOpenTab = onOpenTab, onShowOnMap = onShowOnMap,
    onDirections = onDirections, onShare = onShare, shareLink = shareLink,
    onSetting = onSetting, settingOn = settingOn,
    onCheck = onCheck, onUseVersion = onUseVersion, onOpenFlyer = onOpenFlyer, onOpenPlan = onOpenPlan,
)

/** Draws one component: a chat block (its own renderer) or a screen component. */
@Composable
fun ComponentView(component: Component, modifier: Modifier = Modifier, index: Int = 0, controls: TurnControls = TurnControls()) {
    val block = component.block
    if (block != null && block !is AssistantBlock.ComponentBlock) {
        AssistantBlockView(block, index, controls, modifier)
    } else {
        ScreenComponentView(component, modifier)
    }
}

/**
 * What a detail screen hands the renderer with its sections (iOS `ScreenSubject`): the bundle, its subject (the item
 * or the place; none on the event's info page and Options' event rows) and its taps. Home and chat answers have none
 * (they read [LocalBlockActions] and [LocalComponentHost]).
 */
@Immutable
class DetailHost(
    val bundle: EventBundle,
    val item: ScheduleItem? = null,
    val place: EventLocation? = null,
    /** A place (the item's place, an amenity's place). */
    val onLocation: (Int) -> Unit = {},
    /** An item (what's on at the place). */
    val onScheduleItem: (Int) -> Unit = {},
    /** Options' "About this event". */
    val onEventInfo: () -> Unit = {},
)

/**
 * A screen component: Home's sections and the same components in chat answers (in the Home tab's style), and the
 * sections of the screens that draw a type their own way ([Component.screen]: the item and place details, the
 * event's info page, Options' event rows; their subject and taps in [detail]). The one `when` over section types.
 */
@Composable
fun ScreenComponentView(component: Component, modifier: Modifier = Modifier, detail: DetailHost? = null) {
    val actions = LocalBlockActions.current
    val bundle = detail?.bundle ?: actions?.bundle ?: return
    val host = LocalComponentHost.current
    val event = bundle.event
    val context = event.context
    val now = rememberNow()
    val title = component.title
    val screen = component.screen
    val item = detail?.item
    val place = detail?.place
    val onLocation: (Int) -> Unit = detail?.onLocation ?: { actions?.onOpen?.invoke(EntityRef(RefKind.LOCATION, it)) }
    // The detail screens' sections keep 16 dp from the edges (their headers, place link and countdown pad themselves).
    val padded = modifier.padding(horizontal = 16.dp)
    fun subject(kind: RefKind): Int? = component.subject?.takeIf { it.kind == kind }?.id
    fun open(ref: EntityRef) { actions?.onOpen?.invoke(ref) }
    when (component.type) {
        "header" -> when (screen) {
            LayoutScreen.ITEM_DETAIL -> item?.let { ItemHeader(component, bundle, it, now) }
            LayoutScreen.PLACE_DETAIL -> place?.let { PlaceHeader(component, bundle, it, now) }
            // The about text is its own section on the info page, so the header leaves the description out.
            LayoutScreen.EVENT_INFO -> EventInfoCard(event, modifier, showWebsite = component.shows("website"), showDescription = false)
            LayoutScreen.OPTIONS_EVENT -> EventInfoCard(event, modifier, showWebsite = false)
            else -> HomeHeader(bundle, host.onOptions, modifier)
        }
        "urgent" -> HomeUrgent.pick(bundle.notifications, host.dismissedUrgent, now)?.let { urgent ->
            UrgentCard(urgent, bundle, onOpen = { open(EntityRef(RefKind.UPDATE, urgent.id)) }, onDismiss = host.onDismissUrgent, modifier = modifier)
        }
        "countdown" -> when (screen) {
            LayoutScreen.ITEM_DETAIL -> item?.let { ItemCountdown(bundle, it, title) }
            else -> EventCountdown(bundle, title, modifier)
        }
        "my_schedule" -> MyScheduleUpNext(bundle, host.mySchedule, now, title, component.limit ?: 5, modifier, host.onSavedPlaces)
        "my_day" -> MyScheduleDay(bundle, host.mySchedule, now, title, modifier)
        "whats_on" -> {
            val ids = remember(bundle, now, component.limit) {
                ScheduleGrouping.sortChronologically(bundle.schedule.filter { it.startTime != null && !ScheduleGrouping.hasEnded(it, now) })
                    .take(component.limit ?: 6).map { it.id }
            }
            if (ids.isNotEmpty()) SectionCard(modifier) { Timeline(ids, title ?: "What's On") }
        }
        "places" -> if (bundle.locations.isNotEmpty()) {
            Carousel(bundle.locations.take(component.limit ?: 8).map { EntityRef(RefKind.LOCATION, it.id) }, title ?: "Places", modifier)
        }
        "updates" -> if (bundle.notifications.isNotEmpty()) {
            val ids = remember(bundle) {
                bundle.notifications.sortedByDescending { it.sendTime?.toInstant() ?: Instant.MIN }.map { EntityRef(RefKind.UPDATE, it.id) }
            }
            SectionCard(modifier) { EntityList(ids, title ?: "Latest Updates", component.limit ?: 3) }
        }
        "faq" -> when (screen) {
            // The info page: every question unless the layout caps them.
            LayoutScreen.EVENT_INFO -> FaqSection(context?.faq.orEmpty(), modifier, title = title, limit = component.limit)
            else -> FaqSection(context?.faq.orEmpty(), modifier, title = title, limit = component.limit ?: 3, onAll = host.onEventInfo)
        }
        "getting_there" -> TextSection(title ?: "Getting There", context?.gettingThere.orEmpty(), modifier)
        "about" -> when (screen) {
            LayoutScreen.ITEM_DETAIL -> item?.let { TextSection(title ?: "About", AboutText.merged(it.description, it.context?.about), padded) }
            LayoutScreen.PLACE_DETAIL -> place?.let { TextSection(title ?: "About", AboutText.merged(it.description, it.context?.about), padded) }
            // API-035: Home's About is collapsed to the server's summary first; API-036: then Organizer & sponsors.
            null -> if (host.isHome) {
                HomeAboutCard(event, title, modifier)
            } else {
                TextSection(title ?: "About", AboutText.merged(event.description, context?.about), modifier)
            }
            else -> TextSection(title ?: "About", AboutText.merged(event.description, context?.about), modifier)
        }
        "links" -> when (screen) {
            LayoutScreen.ITEM_DETAIL -> item?.let {
                LinksSection(it.context?.links.orEmpty(), title = title, modifier = padded, target = LinkTarget.SCHEDULE_ITEM, ownerId = it.id)
            }
            LayoutScreen.PLACE_DETAIL -> place?.let {
                LinksSection(it.context?.links.orEmpty(), padded, website = it.website, title = title, target = LinkTarget.LOCATION, ownerId = it.id)
            }
            else -> LinksSection(context?.links.orEmpty(), title = title, modifier = modifier)
        }
        "flyer" -> if (event.flyerUrl != null) {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(title ?: "Flyer")
                Gallery(AssistantBlock.Gallery(flyer = true))
            }
        }
        "website" -> event.websiteUrl?.let { url ->
            when (screen) {
                LayoutScreen.OPTIONS_EVENT -> EventWebsiteButton(url, modifier)
                else -> SectionCard(modifier) {
                    SectionTitle(title ?: "Website")
                    EventWebsiteButton(url)
                }
            }
        }
        "event_info_link" -> if (screen == LayoutScreen.OPTIONS_EVENT) {
            ListItem(
                modifier = modifier.clickable(onClick = detail?.onEventInfo ?: host.onEventInfo ?: {}),
                leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                supportingContent = { Text("FAQ, getting there, amenities and more") },
            ) { Text("About this event") }
        }
        "menu" -> when (screen) {
            LayoutScreen.PLACE_DETAIL -> place?.let { MenuSection(it.context?.menu.orEmpty(), padded, title = title, limit = component.limit) }
            else -> bundle.location(subject(RefKind.LOCATION))?.let { menuPlace ->
                MenuSection(menuPlace.context?.menu.orEmpty(), modifier, title = title ?: "Menu · ${menuPlace.name}", limit = component.limit)
            }
        }
        "hours" -> when (screen) {
            LayoutScreen.PLACE_DETAIL -> place?.let { HoursSection(it.context?.hours.orEmpty(), padded, title = title) }
            else -> bundle.location(subject(RefKind.LOCATION))?.let { hoursPlace ->
                HoursSection(hoursPlace.context?.hours.orEmpty(), modifier, title = title ?: "Hours · ${hoursPlace.name}")
            }
        }
        "performers" -> when (screen) {
            LayoutScreen.ITEM_DETAIL -> item?.let { PerformersSection(it.context?.performers.orEmpty(), padded, title = title, itemId = it.id) }
            else -> bundle.scheduleItem(subject(RefKind.SCHEDULE))?.let { performersItem ->
                PerformersSection(performersItem.context?.performers.orEmpty(), modifier, title = title, bioLines = 3, itemId = performersItem.id)
            }
        }
        "good_to_know" -> when (screen) {
            LayoutScreen.ITEM_DETAIL -> item?.let { FactsSection(ContextFacts.item(it.context), padded, title = title) }
            LayoutScreen.PLACE_DETAIL -> place?.let { FactsSection(ContextFacts.place(it.context), padded, title = title) }
            else -> Unit
        }
        "place_link" -> item?.let { PlaceLink(bundle, it, onLocation) }
        "walk_map" -> place?.let { PlaceWalkCard(it, padded) }
        "directions" -> place?.coordinate?.let { DirectionsButton(it, padded) }
        "at_this_location" -> place?.let { AtThisLocation(component, bundle, it, now, detail.onScheduleItem) }
        "amenities" -> when (screen) {
            LayoutScreen.EVENT_INFO -> AmenitiesSection(context?.amenities.orEmpty(), bundle, onLocation, title = title, limit = component.limit)
            else -> AmenitiesSection(
                context?.amenities.orEmpty(), bundle, onLocation = { open(EntityRef(RefKind.LOCATION, it)) },
                title = title, limit = component.limit ?: 12, modifier = modifier,
            )
        }
        "accessibility" -> TextSection(title ?: "Accessibility", context?.accessibility.orEmpty(), modifier)
        "policies" -> TextSection(title ?: "Policies", context?.policies.orEmpty(), modifier)
        "weather_plan" -> TextSection(title ?: "Weather Plan", context?.weatherPlan.orEmpty(), modifier)
        "now_playing" -> NowNextStrip(null, modifier)
        "now_next" -> when (screen) {
            LayoutScreen.PLACE_DETAIL -> place?.let { NowNextLine(bundle, it, now, padded) }
            else -> NowNextStrip(subject(RefKind.LOCATION), modifier)
        }
        "map" -> {
            val pins = remember(bundle) { bundle.locations.filter { it.coordinate != null }.take(12).map { it.id } }
            if (pins.isNotEmpty()) {
                Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle(title ?: "Map")
                    MapBlock(AssistantBlock.MapBlock(pins))
                }
            }
        }
        // Catalogue 2: the newest unread update of the last day, where the organizer put it (the fixed banner
        // above the tab stays away then).
        "update_banner" -> host.updateBanner?.let { update ->
            val dismiss = { host.onDismissUpdate?.invoke(update.id); Unit }
            SwipeUpToDismiss(onDismiss = dismiss) {
                UpdateBanner(update, bundle, onOpen = { open(EntityRef(RefKind.UPDATE, update.id)) }, onDismiss = dismiss, modifier = modifier)
            }
        }
        // `status`: the Demo / Event ended pills stay the fixed ones. `ask_about` draws nothing since
        // Nov 21, 2026; unknown types are skipped.
        else -> Unit
    }
}

/** No card (iOS): the event's name as a title, one line with its day and place, and the gear when Home is the Options tab. */
@Composable
private fun HomeHeader(bundle: EventBundle, onOptions: (() -> Unit)?, modifier: Modifier) {
    val event = bundle.event
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                event.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            HomeHeaderText.line(event)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onOptions != null) IconButton(onClick = onOptions) { Icon(Icons.Filled.Settings, contentDescription = "Options") }
    }
}

/**
 * Home's urgent card (API-011): compact (title + time, one line of body), swiped away sideways (or the
 * Dismiss action for TalkBack); the update stays in Updates, and the caller offers Undo.
 */
@Composable
private fun UrgentCard(notification: EventNotification, bundle: EventBundle, onOpen: () -> Unit, onDismiss: ((Int) -> Unit)?, modifier: Modifier) {
    val offset = remember(notification.id) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val dismiss = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onDismiss?.invoke(notification.id)
        Unit
    }
    val draggable = if (onDismiss == null) Modifier else Modifier.draggable(
        orientation = Orientation.Horizontal,
        state = rememberDraggableState { delta -> scope.launch { offset.snapTo(offset.value + delta) } },
        onDragStopped = {
            if (abs(offset.value) > 280f) {
                offset.animateTo(if (offset.value > 0) 1500f else -1500f, tween(200))
                dismiss()
            } else {
                offset.animateTo(0f)
            }
        },
    )
    Column(
        modifier
            .fillMaxWidth()
            .offset { IntOffset(offset.value.roundToInt(), 0) }
            .alpha(1f - (abs(offset.value) / 900f).coerceAtMost(0.6f))
            .then(draggable)
            .background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(14.dp))
            .clickable(onClickLabel = "Open the update", onClick = onOpen)
            .semantics {
                contentDescription = "Urgent: ${notification.title}"
                if (onDismiss != null) customActions = listOf(CustomAccessibilityAction("Dismiss") { dismiss(); true })
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Text(
                notification.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            notification.sendTime?.let {
                Text(EventTime.formatTime(it, bundle.event.zone), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        if (notification.body.isNotBlank()) {
            Text(notification.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Until the gates open: "Starts in 2:14:05" ([CountdownClock]: "3d 4h 12m", "45 days" further out) and the start in
 * the event's zone.
 */
@Composable
private fun EventCountdown(bundle: EventBundle, title: String?, modifier: Modifier) {
    val start = bundle.event.startTime ?: return
    if (rememberCountdownSeconds(start.toInstant()) <= 0) return
    SectionCard(modifier.semantics(mergeDescendants = true) {}) {
        Text(title ?: "Starts in", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CountdownClock(start.toInstant(), MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold))
        Text(EventTime.formatDateTime(start, bundle.event.zone), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Whether Home's About card is expanded, per event and per launch (API-035; never stored). */
private val aboutExpanded = mutableStateMapOf<Int, Boolean>()

/**
 * Home's About (API-035): collapsed, the server's summary (or, without one, the full text cut to 4 lines) with
 * "Show more"; expanded, the full merged About text exactly, with "Show less"; no button when the summary is the
 * full text. Then API-036's Organizer & sponsors.
 */
@Composable
private fun HomeAboutCard(event: Event, title: String?, modifier: Modifier) {
    val full = AboutText.merged(event.description, event.context?.about)
    val involved = event.context?.involved.orEmpty()
    if (full.isBlank() && involved.isEmpty()) return
    val collapse = remember(full, event.aboutSummary) { AboutSummary.collapse(full, event.aboutSummary) }
    val expanded = aboutExpanded[event.id] == true
    var overflows by remember(full) { mutableStateOf(false) }
    SectionCard(modifier.animateContentSize()) {
        SectionTitle(title ?: "About")
        if (full.isNotBlank()) {
            Text(
                if (expanded) full else collapse.collapsedText,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (expanded) Int.MAX_VALUE else collapse.collapsedLines ?: Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded && collapse.collapsedLines != null) overflows = it.hasVisualOverflow },
            )
            // Without a summary the button shows only when 4 lines cut the text.
            val toggles = collapse.toggles && (collapse.collapsedLines == null || overflows || expanded)
            if (toggles) {
                TextButton(
                    onClick = { aboutExpanded[event.id] = !expanded },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.semantics { if (!expanded) contentDescription = AboutSummary.SHOW_MORE_DESCRIPTION },
                ) { Text(if (expanded) AboutSummary.SHOW_LESS else AboutSummary.SHOW_MORE) }
            }
        }
        InvolvedSection(involved, inCard = false, modifier = Modifier.padding(top = 4.dp))
    }
}

/** What Home's and the chat's My schedule say while it is empty (iOS `MyScheduleText.empty`). */
const val MY_SCHEDULE_EMPTY = MyScheduleText.EMPTY

/**
 * Home's "Up next in my schedule" (and the chat's `my_schedule`): the next 3–5 entries as cards with
 * time, place and walk; the empty state otherwise; a small line for places saved without a time.
 */
@Composable
private fun MyScheduleUpNext(bundle: EventBundle, schedule: MySchedule?, now: Instant, title: String?, limit: Int, modifier: Modifier, onSavedPlaces: (() -> Unit)? = null) {
    val rows = remember(bundle, schedule, now, limit) { schedule?.upNext(bundle, now, limit.coerceIn(3, 5)).orEmpty() }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title ?: "Up Next in My Schedule")
        if (rows.isEmpty()) {
            SectionCard {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(MY_SCHEDULE_EMPTY, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(rows, key = { it.id }) { row -> ScheduleRowCard(bundle, row, Modifier.widthIn(min = 240.dp, max = 300.dp)) }
            }
        }
        val saved = schedule?.savedPlaceIds?.size ?: 0
        if (saved > 0) {
            Row(
                Modifier
                    .then(if (onSavedPlaces != null) Modifier.clickable(onClickLabel = "Show saved places", onClick = onSavedPlaces) else Modifier)
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(MyScheduleText.savedPlaces(saved), style = MaterialTheme.typography.bodyMedium)
                if (onSavedPlaces != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ScheduleRowCard(bundle: EventBundle, row: MyScheduleRow, modifier: Modifier) {
    when (row.entry.kind) {
        ScheduleEntryKind.ITEM -> bundle.scheduleItem(row.entry.id)?.let { ItemCard(it, listOf("time", "place", "image", "distance", "like"), modifier) }
        ScheduleEntryKind.PLACE -> Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                EventTime.formatTimeRange(row.start.atZone(bundle.event.zone).toOffsetDateTime(), row.end.atZone(bundle.event.zone).toOffsetDateTime(), bundle.event.zone),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
            PlaceCard(row.entry.id, listOf("image", "distance", "like"))
        }
    }
}

/** "Your Day" (chat): My schedule's next day with entries, time and place; the empty state otherwise. */
@Composable
private fun MyScheduleDay(bundle: EventBundle, schedule: MySchedule?, now: Instant, title: String?, modifier: Modifier) {
    val actions = LocalBlockActions.current ?: return
    val zone = bundle.event.zone
    val rows = remember(bundle, schedule, now) {
        val upcoming = schedule?.rows(bundle, now).orEmpty().filter { !it.ended }
        val day = upcoming.firstOrNull()?.start?.atZone(zone)?.toLocalDate()
        upcoming.filter { it.start.atZone(zone).toLocalDate() == day }
    }
    SectionCard(modifier) {
        SectionTitle(title ?: "Your Day")
        if (rows.isEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(MY_SCHEDULE_EMPTY, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        rows.forEach { row ->
            val ref = EntityRef(if (row.entry.kind == ScheduleEntryKind.ITEM) RefKind.SCHEDULE else RefKind.LOCATION, row.entry.id)
            Row(
                Modifier.fillMaxWidth().clickable { actions.onOpen(ref) }.padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    EventTime.formatTime(row.start.atZone(zone).toOffsetDateTime(), zone),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.widthIn(min = 64.dp),
                )
                Column {
                    Text(row.name, style = MaterialTheme.typography.titleSmall)
                    row.placeName?.takeIf { it != row.name }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
