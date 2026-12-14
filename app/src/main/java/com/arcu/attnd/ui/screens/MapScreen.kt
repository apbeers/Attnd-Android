package com.arcu.attnd.ui.screens

import com.arcu.attnd.domain.RefKind

import com.arcu.attnd.domain.EntityRef

import com.arcu.attnd.ui.components.TrackOpenDetail

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalFloatingToolbar
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.arcu.attnd.AttndApplication
import com.arcu.attnd.R
import com.arcu.attnd.data.log.PermissionLog
import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.DisplayConfig
import com.arcu.attnd.domain.DistanceUnits
import com.arcu.attnd.domain.EventBundle
import com.arcu.attnd.domain.EventLocation
import com.arcu.attnd.domain.Geo
import com.arcu.attnd.domain.GeoPoint
import com.arcu.attnd.domain.Glance
import com.arcu.attnd.domain.LayoutScreen
import com.arcu.attnd.domain.LocationGrouping
import com.arcu.attnd.domain.LogCategory
import com.arcu.attnd.domain.LogEvent
import com.arcu.attnd.domain.LogLevel
import com.arcu.attnd.domain.MapCamera
import com.arcu.attnd.domain.MapFit
import com.arcu.attnd.domain.MapFollowMode
import com.arcu.attnd.domain.MySchedule
import com.arcu.attnd.domain.MyScheduleText
import com.arcu.attnd.domain.NowPlaying
import com.arcu.attnd.domain.PerfMetric
import com.arcu.attnd.domain.ScreenFacts
import com.arcu.attnd.domain.SearchKind
import com.arcu.attnd.domain.WalkRoute
import com.arcu.attnd.domain.Walking
import com.arcu.attnd.ui.MapUiState
import com.arcu.attnd.ui.components.CategoryChips
import com.arcu.attnd.ui.components.DistanceArrow
import com.arcu.attnd.ui.components.HeartButton
import com.arcu.attnd.ui.components.LiveDot
import com.arcu.attnd.ui.components.LocalEventActions
import com.arcu.attnd.ui.components.LocalScreenshotMode
import com.arcu.attnd.ui.components.rememberDistanceUnits
import com.arcu.attnd.ui.components.rememberHeading
import com.arcu.attnd.ui.components.rememberNow
import com.arcu.attnd.ui.components.rememberSections
import com.arcu.attnd.ui.components.rememberUserLocation
import com.arcu.attnd.ui.rememberMapUiState
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.RoundCap
import com.google.maps.android.clustering.ClusterItem
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MapsComposeExperimentalApi
import com.google.maps.android.compose.MarkerComposable
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.clustering.Clustering
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.Instant
import androidx.compose.ui.platform.testTag

private const val STREET_ZOOM = 16f

/**
 * A pin for one location with known coordinates. Also a ClusterItem for map clustering. The glance
 * fields (live dot, "Next 7:30", selected) are part of the pin, so a change re-renders it.
 */
private data class LocationPin(
    val location: EventLocation,
    val point: GeoPoint,
    val live: Boolean,
    val subtitle: String?,
    val selected: Boolean,
) : ClusterItem {
    override val position: LatLng get() = point.toLatLng()
    override val title: String? get() = location.name
    override val snippet: String? get() = subtitle
    override val zIndex: Float? get() = if (selected) 1f else null
}

private fun GeoPoint.toLatLng() = LatLng(latitude, longitude)

/**
 * The event map. Pins only for locations with real coordinates (null and 0,0 are skipped).
 * Honours `display.map_clustering`, `map_fit_all` and `group_by_category` (filter chips), plus a
 * "My Schedule" chip once My schedule has a place (its items' places count). Pins show a live dot when something is on there now and
 * "Next 7:30" when something starts within 3 h; a "Now playing" strip lists what is on. Tapping a pin
 * selects it: a card with its now/next, distance + arrow, heart, Details and Directions, and (within
 * 8 km, with location permission) a walking route drawn on the map ([WalkRouter]: the Routes API,
 * or a dashed straight line with "about 8 min walk").
 */
@OptIn(MapsComposeExperimentalApi::class)
@SuppressLint("MissingPermission") // isMyLocationEnabled is only set after the permission check
@Composable
fun EventMap(
    bundle: EventBundle,
    showUserLocation: Boolean,
    onShowUserLocationChange: (Boolean) -> Unit,
    recenterRequest: Int,
    onLocationClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** Set: the app-wide search FAB is the floating toolbar's FAB (the toolbar + FAB pattern). */
    onSearch: (() -> Unit)? = null,
    /** The floating button opens My plan (Gemini Nano on the phone) instead of the search sheet. */
    searchIsPlan: Boolean = false,
    /** One-shot: select this location ("Show on map"). */
    focusLocationId: Int? = null,
    onFocusConsumed: () -> Unit = {},
    /** The selection and chips (owned by the Map tab so they outlive a fold / unfold). */
    ui: MapUiState = rememberMapUiState(),
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val display: DisplayConfig = bundle.display
    val eventCenter = bundle.event.coordinate
    val hearts = LocalEventActions.current.hearts
    // My Schedule chip: saved and timed places plus the places of My schedule's items (iOS build 169).
    val myPlaces = remember(hearts, bundle.schedule) { MySchedule.placeIds(hearts.locations, hearts.scheduleItems, bundle.schedule) }
    val now = rememberNow()
    // Store screenshots: plain pins, no Now playing strip (and no location tracking, see LocalScreenshotMode).
    val glance = !LocalScreenshotMode.current

    // Hoisted (MapUiState): the selection and chips outlive a fold / unfold and the pane can pick the pin.
    var selectedCategory by ui::selectedCategory
    var heartedOnly by ui::heartedOnly
    var selectedId by ui::selectedLocationId
    var follow by rememberSaveable { mutableStateOf(MapFollowMode.OFF) }
    val categories = remember(bundle.locations, bundle.categories) {
        LocationGrouping.availableCategories(bundle.locations, bundle.categories)
    }
    val pins = remember(bundle, selectedCategory, heartedOnly, myPlaces, selectedId, now, glance) {
        LocationGrouping.mappable(LocationGrouping.filter(bundle.locations, "", selectedCategory))
            .filter { (location, _) -> !heartedOnly || location.id in myPlaces }
            .map { (location, point) ->
                LocationPin(
                    location = location,
                    point = point,
                    live = glance && Glance.isLive(bundle, location.id, now),
                    subtitle = if (glance) Glance.pinSubtitle(bundle, location.id, now) else null,
                    selected = location.id == selectedId,
                )
            }
    }
    // API-024 `map_overlay`: whether the Now playing strip and the selected place's card show.
    val overlay = rememberSections(LayoutScreen.MAP_OVERLAY, bundle, now) { b, state -> ScreenFacts.event(b, state) }.map { it.type }
    val showsNowPlaying = "now_playing" in overlay
    val showsPlaceCard = "selected_place" in overlay
    val nowPlaying = remember(bundle, now, glance, showsNowPlaying) {
        if (glance && showsNowPlaying) Glance.nowPlaying(bundle, now) else emptyList()
    }
    val selected = selectedId?.let { bundle.location(it) }?.takeIf { it.coordinate != null }

    val initialTarget = eventCenter ?: pins.firstOrNull()?.point
    val cameraPositionState = rememberCameraPositionState {
        position = if (initialTarget != null) {
            CameraPosition.fromLatLngZoom(initialTarget.toLatLng(), STREET_ZOOM)
        } else {
            // No coordinates at all: show the continental US rather than inventing a point.
            CameraPosition.fromLatLngZoom(LatLng(39.5, -98.35), 3f)
        }
    }
    var mapLoaded by remember { mutableStateOf(false) }
    // map.first_render (logging spec §1/§6): from the map's first composition to onMapLoaded.
    val renderStart = remember { MapRenderTiming.start() }
    var initialFitDone by rememberSaveable { mutableStateOf(false) }
    val paddingPx = with(density) { 48.dp.roundToPx() }

    /** The camera move that frames the pins shown now (one pin at street level, several fitted with padding). */
    fun fitUpdate(): CameraUpdate? = when (val fit = MapCamera.fit(pins.map { it.point })) {
        MapFit.Nothing -> null
        is MapFit.Single -> CameraUpdateFactory.newLatLngZoom(fit.point.toLatLng(), STREET_ZOOM)
        is MapFit.Bounds -> CameraUpdateFactory.newLatLngBounds(LatLngBounds(fit.southwest.toLatLng(), fit.northeast.toLatLng()), paddingPx)
    }

    fun homeUpdate(): CameraUpdate? = when {
        display.mapFitAll && pins.isNotEmpty() -> fitUpdate()
        eventCenter != null -> CameraUpdateFactory.newLatLngZoom(eventCenter.toLatLng(), STREET_ZOOM)
        else -> null
    }

    /** `map.fit` reason: `open` (first framing), `reselect` (the whole-event button, the tab reselected), `filter`. */
    fun goHome(animate: Boolean, reason: String = "reselect", update: CameraUpdate? = homeUpdate()) {
        update ?: return
        follow = MapFollowMode.OFF
        AppLog.trace(LogEvent.MAP_FIT, "Map fit ${pins.size} pins", mapOf("pins" to pins.size, "reason" to reason))
        scope.launch {
            try {
                if (animate) cameraPositionState.animate(update) else cameraPositionState.move(update)
            } catch (e: Exception) {
                // newLatLngBounds throws if the map has no size yet; the next request will work.
                AppLog.caught(e, LogCategory.MAP, "map.camera", LogLevel.DEBUG)
            }
        }
    }

    /** Selects a location (pin, "Now playing" chip, "Show on map") and, if asked, moves the camera to it. */
    fun select(location: EventLocation, center: Boolean) {
        if (selectedId != location.id) {
            AppLog.debug(LogEvent.MAP_PIN_SELECTED, "Pin selected", mapOf("location_id" to location.id))
        }
        selectedId = location.id
        val point = location.coordinate ?: return
        if (!center) return
        scope.launch {
            try {
                cameraPositionState.animate(CameraUpdateFactory.newLatLng(point.toLatLng()))
            } catch (_: Exception) {
                // Not logged: a camera animation interrupted by a gesture or the next one ends with an exception.
            }
        }
    }

    LaunchedEffect(mapLoaded) {
        if (mapLoaded && !initialFitDone) {
            initialFitDone = true
            if (display.mapFitAll) goHome(animate = false, reason = "open")
        }
    }
    // A category / My Schedule chip refits the camera to the pins left; clearing it fits every pin (iOS batch 7).
    var lastFilter by remember { mutableStateOf<Pair<String?, Boolean>?>(null) }
    LaunchedEffect(selectedCategory, heartedOnly, mapLoaded) {
        if (!mapLoaded) return@LaunchedEffect
        val current = selectedCategory to heartedOnly
        if (MapCamera.refitsOnFilter(lastFilter, current)) goHome(animate = true, reason = "filter", update = fitUpdate())
        lastFilter = current
    }
    LaunchedEffect(recenterRequest) {
        if (recenterRequest > 0 && mapLoaded) goHome(animate = true)
    }
    LaunchedEffect(focusLocationId, mapLoaded) {
        val id = focusLocationId ?: return@LaunchedEffect
        if (!mapLoaded) return@LaunchedEffect
        bundle.location(id)?.takeIf { it.coordinate != null }?.let { location ->
            // A hidden pin (filtered out) would leave the card without its pin: clear the filters.
            if (heartedOnly && id !in myPlaces) heartedOnly = false
            if (selectedCategory != null && location.category?.trim() != selectedCategory) selectedCategory = null
            select(location, center = true)
        }
        onFocusConsumed()
    }

    // Walking route to the selected location, from where the user is (re-routed after 50 m).
    val user = if (selected != null || follow != MapFollowMode.OFF) rememberUserLocation() else null
    val heading = if (follow == MapFollowMode.FOLLOW_HEADING) rememberHeading() else null
    // Following: the camera stays on the user (and turns with the phone in heading mode).
    LaunchedEffect(follow, user, heading?.degrees?.let { (it / FOLLOW_BEARING_STEP).toInt() }) {
        val point = user ?: return@LaunchedEffect
        if (follow == MapFollowMode.OFF || !mapLoaded) return@LaunchedEffect
        val current = cameraPositionState.position
        val target = CameraPosition.Builder(current)
            .target(point.toLatLng())
            .zoom(maxOf(current.zoom, STREET_ZOOM))
            .bearing(if (follow == MapFollowMode.FOLLOW_HEADING) heading?.degrees ?: current.bearing else current.bearing)
            .build()
        try {
            cameraPositionState.animate(CameraUpdateFactory.newCameraPosition(target), FOLLOW_ANIMATION_MS)
        } catch (_: Exception) {
            // Not logged: a camera animation interrupted by a gesture or the next one ends with an exception.
        }
    }
    // A pan, pinch or rotate by the user ends following.
    LaunchedEffect(cameraPositionState.isMoving) {
        if (cameraPositionState.isMoving && cameraPositionState.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE) {
            follow = follow.afterGesture()
        }
    }
    val units = rememberDistanceUnits()
    val router = remember { (context.applicationContext as? AttndApplication)?.graph?.walkRouter }
    var routeOrigin by remember { mutableStateOf<GeoPoint?>(null) }
    LaunchedEffect(user) {
        if (user != null && Walking.shouldReroute(routeOrigin, user)) routeOrigin = user
    }
    val route by produceState<Pair<Int, WalkRoute>?>(null, selected?.id, routeOrigin, router) {
        val target = selected
        val origin = routeOrigin
        val destination = target?.coordinate
        if (target == null || origin == null || destination == null || router == null || !Walking.isNearby(origin, destination) ||
            Geo.distanceMeters(origin, destination) < Geo.HERE_METERS
        ) {
            value = null
            return@produceState
        }
        if (value?.first != target.id) value = Walking.estimate(origin, destination).let { target.id to it }
        value = target.id to router.route(target.id, origin, destination)
    }
    val shownRoute = route?.takeIf { it.first == selected?.id }?.second
    LaunchedEffect(selected?.id, shownRoute) {
        val walk = shownRoute ?: return@LaunchedEffect
        AppLog.debug(
            LogEvent.MAP_ROUTE_SHOWN, "Walking ${if (walk.isEstimate) "estimate" else "route"} shown",
            mapOf("location_id" to selected?.id, "kind" to if (walk.isEstimate) "estimate" else "route", "min" to Walking.minutes(walk.durationSeconds)),
        )
    }

    val hasLocationPermission = hasLocationPermission(context)
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        PermissionLog.location("map", result)
        if (result.values.any { it }) {
            onShowUserLocationChange(true)
            follow = MapFollowMode.FOLLOW
            scope.launch { zoomToUser(context, cameraPositionState) }
        }
    }

    val isDark = isSystemInDarkTheme()
    val mapStyle = remember(isDark) {
        if (isDark) MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark) else null
    }
    val pinColor = MaterialTheme.colorScheme.primary
    val selectedPinColor = MaterialTheme.colorScheme.tertiary
    val labelColor = MaterialTheme.colorScheme.surface
    val onLabelColor = MaterialTheme.colorScheme.onSurface
    val routeColor = MaterialTheme.colorScheme.primary

    // The map's own box carries the tag: GoogleMap is a platform view, whose modifier's test tag uiautomator doesn't see.
    // graph: reads locations[].latitude, locations[].longitude, locations[].name, schedule[].location_id, schedule[].start_time
    Box(modifier.fillMaxSize().testTag("map.map")) {
        if (LocalInspectionMode.current) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) { Text("Map preview") }
        } else {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                contentPadding = contentPadding,
                properties = MapProperties(
                    isMyLocationEnabled = showUserLocation && hasLocationPermission,
                    mapStyleOptions = mapStyle,
                ),
                uiSettings = MapUiSettings(
                    myLocationButtonEnabled = false,
                    zoomControlsEnabled = false,
                    mapToolbarEnabled = false,
                ),
                onMapLoaded = {
                    if (!mapLoaded) MapRenderTiming.loaded(context, renderStart, pins.size, display.mapClustering)
                    mapLoaded = true
                },
                onMapClick = { selectedId = null },
            ) {
                shownRoute?.let { walk ->
                    Polyline(
                        points = walk.points.map { it.toLatLng() },
                        color = routeColor,
                        width = with(density) { 5.dp.toPx() },
                        pattern = if (walk.isEstimate) listOf(Dash(with(density) { 10.dp.toPx() }), Gap(with(density) { 6.dp.toPx() })) else null,
                        jointType = JointType.ROUND,
                        startCap = RoundCap(),
                        endCap = RoundCap(),
                    )
                }
                if (display.mapClustering) {
                    Clustering(
                        items = pins,
                        onClusterClick = { cluster ->
                            val builder = LatLngBounds.builder()
                            cluster.items.forEach { builder.include(it.position) }
                            scope.launch {
                                try {
                                    cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(builder.build(), paddingPx))
                                } catch (_: Exception) {
                                    // Not logged: a camera animation interrupted by a gesture or the next one ends with an exception.
                                }
                            }
                            true
                        },
                        onClusterItemClick = { pin ->
                            select(pin.location, center = false)
                            true
                        },
                        clusterItemContent = { pin ->
                            PinMarker(pin, if (pin.selected) selectedPinColor else pinColor, labelColor, onLabelColor)
                        },
                        // Merge only pins that would overlap (iOS batch 7), not everything within maps-utils' 100 dp.
                        onClusterManager = { manager -> manager.algorithm.maxDistanceBetweenClusteredItems = MapCamera.CLUSTER_DISTANCE_DP },
                    )
                } else {
                    pins.forEach { pin ->
                        key(pin.location.id) {
                            MarkerComposable(
                                pin.live, pin.subtitle.orEmpty(), pin.selected,
                                state = rememberUpdatedMarkerState(position = pin.position),
                                title = pin.title,
                                contentDescription = listOfNotNull(pin.location.name, if (pin.live) "happening now" else null, pin.subtitle)
                                    .joinToString(", "),
                                zIndex = if (pin.selected) 1f else 0f,
                                onClick = {
                                    select(pin.location, center = false)
                                    true
                                },
                            ) {
                                PinMarker(pin, if (pin.selected) selectedPinColor else pinColor, labelColor, onLabelColor)
                            }
                        }
                    }
                }
            }
        }

        Column(
            Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(top = contentPadding.calculateTopPadding()),
        ) {
            // Always offered, as on iOS (an empty My Schedule explains itself over the map); never in store screenshots.
            val showHeartedChip = heartedOnly || myPlaces.isNotEmpty() || !LocalScreenshotMode.current
            if (display.groupByCategory || showHeartedChip) {
                CategoryChips(
                    categories = if (display.groupByCategory) categories else emptyList(),
                    selected = selectedCategory,
                    onSelect = { selectedCategory = it },
                    hearted = heartedOnly,
                    onHeartedChange = if (showHeartedChip) ({ value: Boolean -> heartedOnly = value }) else null,
                    overMap = true,
                )
            }
            NowPlayingStrip(nowPlaying, onSelect = { select(it.location, center = true) })
        }

        // My Schedule chip on and nothing to pin (iOS: the empty state over the map).
        if (heartedOnly && pins.isEmpty()) {
            Card(
                Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Text(
                    if (myPlaces.isEmpty()) "${MyScheduleText.NOTHING_YET} Tap ♥ on places and events to see them here."
                    else "None of the places in your schedule are on the map here.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        // Material 3 Expressive vertical floating toolbar (replaces the stacked FABs). With the search
        // FAB it becomes a floating toolbar with a FAB below it, so the map controls and search share
        // the bottom-end corner without overlapping.
        val toolbarModifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(bottom = contentPadding.calculateBottomPadding() + 16.dp, end = 16.dp)
        val toolbarContent: @Composable ColumnScope.() -> Unit = {
            IconButton(onClick = { goHome(animate = true) }) {
                Icon(Icons.Filled.Place, contentDescription = "Show the whole event")
            }
            IconButton(
                onClick = {
                    if (hasLocationPermission) {
                        onShowUserLocationChange(true)
                        // off → follow → follow with heading → off (iOS batch 7).
                        val next = follow.next()
                        follow = next
                        when (next) {
                            MapFollowMode.FOLLOW -> scope.launch { zoomToUser(context, cameraPositionState) }
                            MapFollowMode.OFF -> scope.launch { resetBearing(cameraPositionState) }
                            MapFollowMode.FOLLOW_HEADING -> Unit
                        }
                    } else {
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                        )
                    }
                },
            ) {
                Icon(
                    when (follow) {
                        MapFollowMode.OFF -> Icons.Filled.LocationSearching
                        MapFollowMode.FOLLOW -> Icons.Filled.MyLocation
                        MapFollowMode.FOLLOW_HEADING -> Icons.Filled.Navigation
                    },
                    contentDescription = follow.contentDescription,
                    tint = if (follow == MapFollowMode.OFF) LocalContentColor.current else MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (onSearch != null) {
            VerticalFloatingToolbar(
                expanded = true,
                floatingActionButton = {
                    // Same colours as the Scaffold's search FAB on the other tabs.
                    FloatingToolbarDefaults.VibrantFloatingActionButton(
                        onClick = onSearch,
                        containerColor = FloatingActionButtonDefaults.containerColor,
                        contentColor = contentColorFor(FloatingActionButtonDefaults.containerColor),
                    ) {
                        if (searchIsPlan) Icon(Icons.Filled.AutoAwesome, contentDescription = "Ask Attnd")
                        else Icon(Icons.Filled.Search, contentDescription = "Search")
                    }
                },
                modifier = toolbarModifier,
                content = toolbarContent,
            )
        } else {
            VerticalFloatingToolbar(expanded = true, modifier = toolbarModifier, content = toolbarContent)
        }

        if (selected != null && showsPlaceCard) {
            // API-037: an open pin card is what the chat is opened from.
            TrackOpenDetail(EntityRef(RefKind.LOCATION, selected.id))
            // Beside the floating toolbar (it stays usable), above the navigation.
            SelectedLocationCard(
                bundle = bundle,
                location = selected,
                now = now,
                route = shownRoute,
                units = units,
                onDetails = { onLocationClick(selected.id) },
                onClose = { selectedId = null },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 16.dp, end = 96.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp)
                    .widthIn(max = 420.dp),
            )
        }
    }
}

/** A map pin: the place icon (a live dot when something is on), with "Next 7:30" above it. */
@Composable
private fun PinMarker(pin: LocationPin, color: Color, labelColor: Color, onLabelColor: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        pin.subtitle?.let {
            Surface(shape = RoundedCornerShape(50), color = labelColor, contentColor = onLabelColor, shadowElevation = 2.dp) {
                Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        Box {
            Icon(Icons.Filled.Place, contentDescription = null, tint = color, modifier = Modifier.size(if (pin.selected) 44.dp else 36.dp))
            if (pin.live) LiveDot(Modifier.align(Alignment.TopEnd), size = 12.dp)
        }
    }
}

/** "Now playing": what is on right now, by location; tapping a chip selects that location. */
@Composable
private fun NowPlayingStrip(items: List<NowPlaying>, onSelect: (NowPlaying) -> Unit) {
    if (items.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { playing ->
            AssistChip(
                onClick = { onSelect(playing) },
                label = { Text(playing.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { LiveDot() },
                colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = AssistChipDefaults.assistChipElevation(elevation = 2.dp),
            )
        }
    }
}

/** The selected pin's card: now/next, distance + arrow, walk time / route, heart, Details, Directions. */
@Composable
private fun SelectedLocationCard(
    bundle: EventBundle,
    location: EventLocation,
    now: Instant,
    route: WalkRoute?,
    units: DistanceUnits,
    onDetails: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // graph: reads locations[].name, locations[].category, locations[].image_url
    // graph: navigates location
    ElevatedCard(modifier.testTag("map.card")) {
        Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 12.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    location.category?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(location.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                HeartButton(SearchKind.LOCATION, location.id, name = location.name)
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
            }
            Glance.locationLine(bundle, location.id, now)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
            Row(
                Modifier.padding(top = 4.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DistanceArrow(location.coordinate)
                if (route != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null, modifier = Modifier.size(14.dp))
                        Text(Walking.cardText(route, units), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onDetails) { Text("Details") }
                location.coordinate?.let { point ->
                    // Starts navigation in Google Maps; the app itself never navigates.
                    OutlinedButton(onClick = {
                        val uri = "https://www.google.com/maps/dir/?api=1&destination=${point.latitude},${point.longitude}&travelmode=walking".toUri()
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        } catch (e: Exception) {
                            AppLog.caught(e, LogCategory.UI, "map.directions", LogLevel.WARNING)
                        }
                    }) { Text("Directions") }
                }
            }
        }
    }
}

fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** Back to north up (leaving heading mode). */
private suspend fun resetBearing(camera: CameraPositionState) {
    if (camera.position.bearing == 0f) return
    try {
        camera.animate(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(camera.position).bearing(0f).build()))
    } catch (_: Exception) {
        // Not logged: a camera animation interrupted by a gesture or the next one ends with an exception.
    }
}

private const val FOLLOW_ANIMATION_MS = 400
/** Heading changes smaller than this don't move the camera (the compass jitters). */
private const val FOLLOW_BEARING_STEP = 5f

@SuppressLint("MissingPermission")
private suspend fun zoomToUser(context: Context, camera: CameraPositionState) {
    if (!hasLocationPermission(context)) return
    try {
        val location = LocationServices.getFusedLocationProviderClient(context).lastLocation.await() ?: return
        camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), STREET_ZOOM))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.caught(e, LogCategory.LOCATION, "zoom_to_user", LogLevel.WARNING)
    }
}

/** `map.first_render`: an async Trace section and a log line from first composition to the first loaded map. */
private object MapRenderTiming {
    class Start(val atMs: Long, val cookie: Int)

    fun start() = Start(SystemClock.uptimeMillis(), AppLog.beginAsync(SECTION))

    private const val SECTION = "map_first_render"

    fun loaded(context: Context, start: Start, pins: Int, clustering: Boolean) {
        AppLog.endAsync(SECTION, start.cookie)
        val ms = SystemClock.uptimeMillis() - start.atMs
        AppLog.info(LogEvent.MAP_FIRST_RENDER, "Map loaded in $ms ms", mapOf("ms" to ms, "pins" to pins, "clustered" to clustering))
        (context.applicationContext as? AttndApplication)?.graph?.perf?.record(PerfMetric.MAP_FIRST_RENDER, PerfMetric.mapBucket(ms))
    }
}
