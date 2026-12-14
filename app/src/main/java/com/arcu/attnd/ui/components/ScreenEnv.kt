package com.arcu.attnd.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.arcu.attnd.domain.EntityRef
import com.arcu.attnd.domain.EventBundle
import com.arcu.attnd.domain.LayoutScreen
import com.arcu.attnd.domain.LayoutSection
import com.arcu.attnd.domain.ScreenFacts
import com.arcu.attnd.domain.ScreenLayout
import java.time.Instant

/**
 * What the server-driven screens (API-024, iOS `AppState.screenSections`) read beyond the bundle:
 * the layouts to use (null = the built-in ones; always null in the screenshots of the tab screens) and the facts the
 * `when` conditions ask for. Provided once around the event UI.
 */
@Immutable
data class ScreenEnv(
    val layoutsEnabled: Boolean = false,
    val modelAvailable: Boolean = false,
    val hasSchedule: Boolean = false,
) {
    fun state(now: Instant): ScreenFacts.State =
        ScreenFacts.State(now = now, modelAvailable = modelAvailable, hasPlan = hasSchedule, hasLikes = hasSchedule)
}

val LocalScreenEnv = staticCompositionLocalOf { ScreenEnv() }

/**
 * API-037: the item / place / update details on screen (a detail, the detail beside the list on unfolded layouts, an
 * open map pin card), newest last: what the chat is opened from. Main thread only.
 */
class OpenDetails {
    private val shown = mutableListOf<EntityRef>()

    /** The detail opened last that is still on screen. */
    val current: EntityRef? get() = shown.lastOrNull()

    fun add(ref: EntityRef) { shown += ref }

    fun remove(ref: EntityRef) { shown.lastIndexOf(ref).takeIf { it >= 0 }?.let { shown.removeAt(it) } }
}

val LocalOpenDetails = staticCompositionLocalOf<OpenDetails?> { null }

/** Records [ref] as on screen while this composable is (see [OpenDetails]). */
@Composable
fun TrackOpenDetail(ref: EntityRef) {
    val details = LocalOpenDetails.current ?: return
    DisposableEffect(details, ref) {
        details.add(ref)
        onDispose { details.remove(ref) }
    }
}

/**
 * The sections [screen] draws for a subject, in order (rules in [ScreenLayout.resolve]). [withinWalk] is the
 * `within_walk` state for the subject ([ScreenFacts.withinWalk]; only the place detail has one).
 */
@Composable
fun rememberSections(
    screen: LayoutScreen,
    bundle: EventBundle,
    now: Instant,
    subject: ScreenLayout.Subject = ScreenLayout.Subject.EMPTY,
    withinWalk: Boolean = false,
    facts: (EventBundle, ScreenFacts.State) -> Set<String>,
): List<LayoutSection> {
    val env = LocalScreenEnv.current
    return remember(screen, bundle, now, subject, env, withinWalk) {
        val layouts = bundle.layout.takeIf { env.layoutsEnabled }
        ScreenLayout.resolve(screen, layouts, facts(bundle, env.state(now).copy(withinWalk = withinWalk)), subject)
    }
}

/**
 * A screen's sections before the facts decide visibility (iOS `AppState.layoutSections`). Catalogue 2's tab
 * screens (`schedule_tab`, `places_tab`, `updates_tab`, `onboarding`) have no built-in layout: empty = today's
 * screen. Always empty in the screenshots of the tab screens (the built-in screens).
 */
@Composable
fun rememberLayoutSections(screen: LayoutScreen, bundle: EventBundle): List<LayoutSection> {
    val env = LocalScreenEnv.current
    return remember(screen, bundle, env.layoutsEnabled) {
        ScreenLayout.sections(screen, bundle.layout.takeIf { env.layoutsEnabled })
    }
}
