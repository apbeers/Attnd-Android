@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.arcu.attnd.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.arcu.attnd.domain.AppLog
import com.arcu.attnd.domain.CountdownText
import com.arcu.attnd.domain.LogEvent
import com.arcu.attnd.domain.LogLevel
import com.arcu.attnd.domain.MyScheduleText
import com.arcu.attnd.domain.Redact
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/** The current time, re-emitted every [intervalMs] so countdowns and "now/next" stay live. */
@Composable
fun rememberNow(intervalMs: Long = 30_000L): Instant {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(intervalMs)
            value = Instant.now()
        }
    }
    return now
}

/**
 * The seconds left until [target], rounded up ([CountdownText.seconds]), re-emitted only when the countdown's text
 * changes ([CountdownText.nextTick]: each second under a day, each minute up to 7 days, each day after).
 */
@Composable
fun rememberCountdownSeconds(target: Instant): Long {
    val seconds by produceState(CountdownText.seconds(Instant.now(), target), target) {
        while (true) {
            val now = Instant.now()
            value = CountdownText.seconds(now, target)
            val next = CountdownText.nextTick(now, target) ?: break
            delay(Duration.between(now, next).toMillis().coerceAtLeast(1))
        }
    }
    return seconds
}

/** A countdown to [target] ([CountdownText]: "2:14:05", "3d 4h 12m", "45 days"), units spelled out for TalkBack; nothing once reached. */
@Composable
fun CountdownClock(target: Instant, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    val seconds = rememberCountdownSeconds(target)
    val text = CountdownText.format(seconds) ?: return
    val spoken = CountdownText.accessibilityLabel(seconds) ?: text
    Text(text, style = style.copy(fontFeatureSettings = "tnum"), color = color, modifier = modifier.semantics { contentDescription = spoken })
}

/**
 * API-005 `search` usage for a search input: counts once per submitted or settled (~1.5 s) non-empty
 * query, never the text. Returns the "submitted" callback for the IME search action. Shared by the
 * per-tab [SearchField]s and the app-wide search screen, so both count exactly the same way.
 */
@Composable
fun rememberSearchReporter(
    query: String,
    onSearch: () -> Unit,
    source: String = "tab",
    /** Runs the search again and returns its result count, for `search.query` (where cheap to know). */
    countResults: ((String) -> Int)? = null,
): () -> Unit {
    val currentOnSearch by rememberUpdatedState(onSearch)
    val currentQuery by rememberUpdatedState(query)
    val currentCount by rememberUpdatedState(countResults)
    val reported = rememberSaveable { mutableStateOf("") }
    val report: (String) -> Unit = remember(reported) {
        { text ->
            val trimmed = text.trim()
            if (trimmed.isNotEmpty() && trimmed != reported.value) {
                reported.value = trimmed
                // search.query: the length only (dev builds may log the text, spec §1).
                if (AppLog.isLoggable(LogLevel.DEBUG)) {
                    val started = System.nanoTime()
                    val results = currentCount?.invoke(trimmed)
                    AppLog.debug(
                        LogEvent.SEARCH_QUERY, "Search ($source)",
                        mapOf("source" to source, "results" to results, "ms" to results?.let { (System.nanoTime() - started) / 1_000_000 }) +
                            Redact.textFields("query", trimmed, AppLog.allowText),
                    )
                }
                currentOnSearch()
            }
        }
    }
    LaunchedEffect(query) {
        if (query.isBlank()) {
            reported.value = ""
        } else {
            delay(SEARCH_SETTLE_MS)
            report(query)
        }
    }
    return remember(report) { { report(currentQuery) } }
}

@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
) {
    val submit = rememberSearchReporter(query, onSearch)
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

private const val SEARCH_SETTLE_MS = 1_500L

/** Pull to refresh with the Material 3 Expressive loading indicator. */
@Composable
fun RefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
        content = content,
    )
}

/**
 * Horizontally scrolling filter chips: "My Schedule" first when [onHeartedChange] is set, then "All" +
 * one per category (none when [categories] is empty). Emits nothing when there is neither. [overMap]: the chips
 * float over the map, so unselected ones get a solid surface so their text stays readable on the tiles.
 */
@Composable
fun CategoryChips(
    categories: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
    hearted: Boolean = false,
    onHeartedChange: ((Boolean) -> Unit)? = null,
    overMap: Boolean = false,
) {
    if (categories.isEmpty() && onHeartedChange == null) return
    val colors = if (overMap) {
        FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    } else {
        FilterChipDefaults.filterChipColors()
    }
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onHeartedChange != null) HeartedChip(hearted, onHeartedChange, colors = colors)
        if (categories.isEmpty()) return@Row
        CategoryChip(label = "All", isSelected = selected == null, colors = colors) { onSelect(null) }
        categories.forEach { category ->
            CategoryChip(label = category, isSelected = selected == category, colors = colors) {
                onSelect(if (selected == category) null else category)
            }
        }
    }
}

/** "My Schedule": only the places in My schedule (the places of its items too). */
@Composable
fun HeartedChip(
    selected: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    colors: SelectableChipColors = FilterChipDefaults.filterChipColors(),
) {
    FilterChip(
        selected = selected,
        colors = colors,
        onClick = { onChange(!selected) },
        label = { Text(MyScheduleText.TITLE) },
        leadingIcon = {
            Icon(
                if (selected) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = null,
                modifier = Modifier.size(FilterChipDefaults.IconSize),
            )
        },
        modifier = modifier,
    )
}

@Composable
private fun CategoryChip(label: String, isSelected: Boolean, colors: SelectableChipColors, onClick: () -> Unit) {
    FilterChip(
        selected = isSelected,
        colors = colors,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (isSelected) {
            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else {
            null
        },
    )
}

@Composable
fun EmptyState(message: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}
