package com.arcu.attnd.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.arcu.attnd.domain.ComponentCatalogue
import com.arcu.attnd.domain.EventBundle
import com.arcu.attnd.domain.LayoutScreen
import com.arcu.attnd.domain.ScreenFacts
import com.arcu.attnd.ui.components.DetailHost
import com.arcu.attnd.ui.components.ScreenComponentView
import com.arcu.attnd.ui.components.rememberNow
import com.arcu.attnd.ui.components.rememberSections
import com.arcu.attnd.ui.sections.InvolvedSection

/**
 * The event's info (iOS `EventInfoView`, from Options' "About this event" and search's event result),
 * drawn from the `event_info` layout (API-024; built-in = header, about, FAQ, amenities, getting there,
 * accessibility, policies, weather plan, links; API-018 context) by the one renderer (`ScreenComponentView`'s
 * event-info branches).
 */
@Composable
fun EventInfoScreen(bundle: EventBundle, onLocation: (Int) -> Unit, modifier: Modifier = Modifier) {
    val now = rememberNow()
    val sections = rememberSections(LayoutScreen.EVENT_INFO, bundle, now) { b, state -> ScreenFacts.event(b, state) }
    val detail = DetailHost(bundle, onLocation = onLocation)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        sections.forEach { section ->
            ScreenComponentView(ComponentCatalogue.component(section, screen = LayoutScreen.EVENT_INFO), detail = detail)
        }
        // API-036: the page ends with Organizer & sponsors (after the event's links), hidden when empty.
        InvolvedSection(bundle.event.context?.involved.orEmpty())
    }
}

/**
 * Options' event rows (iOS `OptionsEventRows`), from the `options_event` layout: the event header, its
 * website (API-016) and "About this event" ([onEventInfo], shown when the event has API-018 context), drawn by the
 * one renderer (`ScreenComponentView`'s Options branches).
 */
@Composable
fun OptionsEventRows(bundle: EventBundle, onEventInfo: () -> Unit) {
    val now = rememberNow()
    val sections = rememberSections(LayoutScreen.OPTIONS_EVENT, bundle, now) { b, state -> ScreenFacts.event(b, state) }
    val detail = DetailHost(bundle, onEventInfo = onEventInfo)
    sections.forEach { section ->
        ScreenComponentView(ComponentCatalogue.component(section, screen = LayoutScreen.OPTIONS_EVENT), detail = detail)
    }
}
