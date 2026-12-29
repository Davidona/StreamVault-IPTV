@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.streamvault.feature.catalog.presentation.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.streamcheck.StreamCheckBadge
import com.streamvault.core.ui.components.streamcheck.StreamCheckBar
import com.streamvault.core.ui.components.streamcheck.StreamCheckPill
import com.streamvault.core.ui.components.streamcheck.streamCheckLabel
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.domain.model.CatalogCompleteness
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.Series
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.watchedActionIcon
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.feature.catalog.presentation.components.SeriesCard
import com.streamvault.feature.catalog.presentation.components.cardProgram
import com.streamvault.feature.catalog.presentation.components.channelProgressFraction
import com.streamvault.feature.catalog.presentation.components.label
import com.streamvault.feature.catalog.presentation.components.spokenLabel
import com.streamvault.feature.catalog.presentation.components.phone.PhonePosterGridSpec
import com.streamvault.feature.catalog.presentation.components.phone.phoneInnerGutter
import com.streamvault.feature.catalog.presentation.components.phone.CatalogPhoneMetrics
import com.streamvault.feature.catalog.presentation.components.phone.phonePosterGridSpec

/** Widest the search field grows, so a tablet does not stretch it across the screen. */
private val SearchFieldMaxWidth = 640.dp

/** Smallest touch target (chips, row actions, section actions). */
private val SearchTouchTarget = 48.dp

private val ChannelRowMinHeight = 56.dp
private val ChannelLogoSize = 48.dp
private val RecentRowMinHeight = 56.dp
private val ChipIconSize = 18.dp
private val RowIconSize = 20.dp
private val PosterMenuBadgeSize = 28.dp
private val PosterMenuIconSize = 18.dp
private val LoadingIndicatorSize = 32.dp
private val ProgressBarHeight = 2.dp

/** The poster menu button sits on artwork, so it carries a black scrim of at least 55% (rule 9). */
private const val PosterMenuScrimAlpha = 0.6f

/** In the All scope a section shows only a taste of its results; See all switches to the scope. */
private const val AllScopeChannelLimit = 5
private const val AllScopePosterRows = 2

/** Per group, when a guide search splits the channels in several. */
private const val AllScopeGroupLimit = 3

private enum class PhoneRefinementSheet { SORT, FILTERS }

/**
 * The Search screen on phones (phone plan, section 7.6): the field and the scope chips on top, then recent searches,
 * a message or the sectioned results. Every query, scope, refinement and PIN decision is the view model's or the
 * caller's; this only draws them for a finger. The television keeps its own layout in `SearchScreen`.
 */
@Composable
internal fun SearchScreenPhone(
    viewModel: SearchViewModel,
    initialQuery: String,
    query: String,
    selectedTab: SearchTab,
    recentQueries: List<String>,
    uiState: SearchUiState,
    channelChecks: ChannelChecksUi,
    nowMs: Long,
    isLocked: (providerId: Long, categoryId: Long?, isAdult: Boolean, isUserProtected: Boolean) -> Boolean,
    /** The programme, when there is one, opens the guide at it; otherwise the channel plays. */
    onChannelActivate: (Channel, Program?, Boolean) -> Unit,
    onMovieActivate: (Movie, Boolean) -> Unit,
    onSeriesActivate: (Series, Boolean) -> Unit,
    onChannelActions: (Channel) -> Unit,
    onMovieActions: (Movie) -> Unit,
    onSeriesActions: (Series) -> Unit,
    modifier: Modifier = Modifier,
) {
    val landscape = currentAppLayout() == AppLayout.PhoneLandscape
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val refinements by viewModel.refinements.collectAsStateWithLifecycle()
    val guideOptions by viewModel.guideOptions.collectAsStateWithLifecycle()
    var refinementSheet by remember { mutableStateOf<PhoneRefinementSheet?>(null) }
    // Saved with the destination: coming back from a result must not open the keyboard a second time.
    var keyboardOpenedOnce by rememberSaveable { mutableStateOf(false) }
    val selectedStateLabel = stringResource(R.string.a11y_selected)
    val recordingChannelIds by viewModel.recordingChannelIds.collectAsStateWithLifecycle()
    val scheduledChannelIds by viewModel.scheduledChannelIds.collectAsStateWithLifecycle()

    val hasResults = uiState.hasActiveProvider && uiState.isQuerySearchable && !uiState.isLoading && !uiState.isEmpty
    // Filters stay reachable while they hide everything, otherwise the user could not undo them.
    val showRefinementBar = uiState.hasActiveProvider && uiState.isQuerySearchable && !uiState.isLoading &&
        (hasResults || uiState.filteredEmpty)

    // First entry with nothing typed yet: the field starts editing, which opens the keyboard. Decided once, so a
    // later recomposition cannot open it again.
    val openKeyboardOnEntry = remember { !keyboardOpenedOnce && query.isBlank() && initialQuery.isBlank() }
    LaunchedEffect(Unit) { keyboardOpenedOnce = true }

    // Scrolling the results means the user is done typing: the keyboard gives the screen back.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                keyboardController?.hide()
                focusManager.clearFocus()
            }
        }
    }

    // A scope is a different page of the same search, so it opens at its top.
    // Coming back from a result is not a change of scope, so it keeps the place in the list.
    var placedTab by rememberSaveable { mutableStateOf(selectedTab) }
    LaunchedEffect(selectedTab) {
        if (placedTab == selectedTab) return@LaunchedEffect
        placedTab = selectedTab
        listState.scrollToItem(0)
    }

    when (refinementSheet) {
        PhoneRefinementSheet.SORT -> PhoneSortSheet(
            tab = selectedTab,
            current = refinements.sort,
            onSelect = { sort ->
                viewModel.setSort(sort)
                refinementSheet = null
            },
            onDismiss = { refinementSheet = null },
        )

        PhoneRefinementSheet.FILTERS -> {
            val unrefined by viewModel.unrefinedState.collectAsStateWithLifecycle()
            val unrefinedResults = remember(unrefined.channels, unrefined.movies, unrefined.series) {
                SearchResultSet(unrefined.channels, unrefined.movies, unrefined.series)
            }
            val options = remember(unrefinedResults, refinements.filters) {
                unrefinedResults.filterOptions(refinements.filters)
            }
            PhoneFiltersSheet(
                initial = refinements.filters,
                options = options,
                unrefined = unrefinedResults,
                onApply = { filters ->
                    if (filters != refinements.filters) viewModel.applyFilters(filters)
                    refinementSheet = null
                },
            )
        }

        null -> Unit
    }

    val field: @Composable (Modifier) -> Unit = { fieldModifier ->
        SearchInput(
            value = query,
            onValueChange = viewModel::onQueryChange,
            placeholder = stringResource(R.string.search_field_hint),
            focusRequester = searchFocusRequester,
            onSearch = {
                viewModel.onSearchSubmitted()
                keyboardController?.hide()
            },
            modifier = fieldModifier,
            activateOnEntry = openKeyboardOnEntry,
        )
    }
    val chips: @Composable (Modifier, Boolean) -> Unit = { chipsModifier, reachesEdges ->
        PhoneScopeChips(
            modifier = chipsModifier,
            reachesEdges = reachesEdges,
            selectedTab = selectedTab,
            tabCounts = uiState.tabCounts.takeIf { it.isNotEmpty() },
            onTabSelected = viewModel::onTabSelected,
            selectedStateLabel = selectedStateLabel,
            showRefinementBar = showRefinementBar,
            refinements = refinements,
            onSortClick = { refinementSheet = PhoneRefinementSheet.SORT },
            onFiltersClick = { refinementSheet = PhoneRefinementSheet.FILTERS },
            // Upright, the guide controls have rows of their own under the chips.
            guideOptions = guideOptions.takeIf { landscape && uiState.canSearchGuide },
            onIncludeGuideChange = viewModel::setIncludeGuide,
            onGuideUpcomingChange = viewModel::setGuideUpcoming,
        )
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        if (landscape) {
            // Height is scarce on a phone on its side: the field and the chips share one row.
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = inner),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                field(Modifier.weight(1f))
                chips(Modifier.weight(1.4f), false)
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = inner)) {
                field(Modifier.widthIn(max = SearchFieldMaxWidth).fillMaxWidth())
            }
            chips(Modifier.fillMaxWidth(), true)
            if (uiState.canSearchGuide) {
                SearchGuideControls(
                    options = guideOptions,
                    onEnabledChange = viewModel::setIncludeGuide,
                    onUpcomingChange = viewModel::setGuideUpcoming,
                    minHeight = SearchTouchTarget,
                    modifier = Modifier
                        .padding(horizontal = inner)
                        .widthIn(max = SearchFieldMaxWidth),
                )
            }
        }

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val availableWidth = maxWidth - inner * 2
            when {
                !uiState.hasActiveProvider -> PhoneSearchMessage(
                    title = stringResource(R.string.search_no_provider_title),
                    subtitle = stringResource(R.string.search_no_provider_subtitle),
                )

                !uiState.isQuerySearchable -> {
                    if (query.isBlank() && recentQueries.isNotEmpty()) {
                        PhoneRecents(
                            recentQueries = recentQueries,
                            onSelect = viewModel::onRecentQuerySelected,
                            onClear = viewModel::clearRecentQueries,
                        )
                    } else {
                        // The TV subtitle talks about remote navigation, so the phone shows the title alone.
                        PhoneSearchMessage(title = stringResource(R.string.search_type_to_search), subtitle = null)
                    }
                }

                uiState.isLoading -> PhoneSearchLoading()

                uiState.filteredEmpty -> PhoneSearchMessage(
                    title = stringResource(R.string.search_no_results_title),
                    subtitle = stringResource(R.string.search_no_results_filtered),
                ) {
                    TvButton(
                        onClick = { viewModel.applyFilters(SearchFilters()) },
                        modifier = Modifier.heightIn(min = SearchTouchTarget),
                        colors = browsePrimaryButtonColors(),
                    ) {
                        Text(
                            text = stringResource(R.string.search_filters_remove, refinements.filters.activeCount),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                uiState.isEmpty && uiState.hasSearchError -> PhoneSearchMessage(
                    title = stringResource(R.string.search_error_title),
                    subtitle = stringResource(R.string.search_error_subtitle),
                )

                uiState.isEmpty -> PhoneSearchMessage(
                    title = stringResource(R.string.search_no_results_title),
                    subtitle = stringResource(R.string.search_no_results, query),
                    action = if (uiState.offersLaterProgrammes) {
                        {
                            SearchLookLaterButton(
                                onClick = { viewModel.setGuideUpcoming(true) },
                                minHeight = SearchTouchTarget,
                            )
                        }
                    } else {
                        null
                    },
                )

                else -> PhoneSearchResults(
                    uiState = uiState,
                    channelChecks = channelChecks,
                    selectedTab = selectedTab,
                    nowMs = nowMs,
                    availableWidth = availableWidth,
                    listState = listState,
                    isLocked = isLocked,
                    recordingChannelIds = recordingChannelIds,
                    scheduledChannelIds = scheduledChannelIds,
                    onSeeAll = viewModel::onTabSelected,
                    onBuildCompleteIndex = viewModel::buildCompleteStalkerSearchIndex,
                    onLookLater = { viewModel.setGuideUpcoming(true) },
                    onChannelActivate = onChannelActivate,
                    onMovieActivate = onMovieActivate,
                    onSeriesActivate = onSeriesActivate,
                    onChannelActions = onChannelActions,
                    onMovieActions = onMovieActions,
                    onSeriesActions = onSeriesActions,
                )
            }
        }
    }
}

// ── Chips ──────────────────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun PhoneScopeChips(
    selectedTab: SearchTab,
    tabCounts: Map<SearchTab, Int>?,
    onTabSelected: (SearchTab) -> Unit,
    selectedStateLabel: String,
    showRefinementBar: Boolean,
    refinements: SearchRefinements,
    onSortClick: () -> Unit,
    onFiltersClick: () -> Unit,
    /** Null leaves the guide controls out of the row. */
    guideOptions: SearchGuideOptions?,
    onIncludeGuideChange: (Boolean) -> Unit,
    onGuideUpcomingChange: (Boolean) -> Unit,
    reachesEdges: Boolean,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val shellGutter = LocalPhoneContentGutter.current
    val activeFilters = refinements.filters.activeCount
    FocusSafeLazyRow(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        // Upright, the chips slide off both screen edges; on its side the row sits beside the field.
        contentPadding = if (reachesEdges) PaddingValues(horizontal = phoneInnerGutter()) else PaddingValues(0.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        edgeGutterStart = if (reachesEdges) shellGutter else 0.dp,
        edgeGutterEnd = if (reachesEdges) shellGutter else 0.dp,
        fadeWidth = if (reachesEdges) 0.dp else spacing.md,
    ) {
        items(SearchTab.values().toList(), key = { it.name }) { tab ->
            val name = stringResource(tab.titleRes)
            val count = tabCounts?.get(tab)
            val label = when {
                count == null -> name
                count >= MAX_SEARCH_RESULTS_PER_SECTION ->
                    stringResource(R.string.search_results_count_capped, name, MAX_SEARCH_RESULTS_PER_SECTION)

                else -> stringResource(R.string.search_results_count, name, count)
            }
            PhoneChip(
                text = label,
                selected = tab == selectedTab,
                onClick = { onTabSelected(tab) },
                selectedStateLabel = selectedStateLabel,
            )
        }
        if (guideOptions != null) {
            item(key = "guide") {
                PhoneChip(
                    text = stringResource(R.string.search_include_guide),
                    selected = guideOptions.enabled,
                    onClick = { onIncludeGuideChange(!guideOptions.enabled) },
                    selectedStateLabel = selectedStateLabel,
                )
            }
            if (guideOptions.enabled) {
                item(key = "guide-window") {
                    SearchGuideWindowSwitch(
                        includeUpcoming = guideOptions.includeUpcoming,
                        onUpcomingChange = onGuideUpcomingChange,
                        minHeight = SearchTouchTarget,
                        modifier = Modifier.width(IntrinsicSize.Max),
                    )
                }
            }
        }
        if (showRefinementBar) {
            item(key = "sort") {
                PhoneChip(
                    text = stringResource(R.string.search_sort_button, stringResource(refinements.sort.labelRes)),
                    selected = false,
                    onClick = onSortClick,
                    trailingIcon = Icons.Default.ArrowDropDown,
                    selectedStateLabel = selectedStateLabel,
                )
            }
            item(key = "filters") {
                PhoneChip(
                    text = if (activeFilters > 0) {
                        stringResource(R.string.search_filters_button_active, activeFilters)
                    } else {
                        stringResource(R.string.search_filters_button)
                    },
                    selected = false,
                    onClick = onFiltersClick,
                    selectedStateLabel = selectedStateLabel,
                )
            }
        }
    }
}

/**
 * A 48dp chip. The selected one is marked by a check, bold text and the selected fill, never by the fill alone
 * (rule 10); the others rest on the control fill with no stroke (rule 14).
 */
@Composable
private fun PhoneChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    selectedStateLabel: String,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
    maxLines: Int = 1,
) {
    val spacing = LocalAppSpacing.current
    val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.ControlContainer
    val content = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.semantics {
            this.selected = selected
            if (selected) stateDescription = selectedStateLabel
        },
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = container,
            focusedContentColor = content,
            pressedContainerColor = if (selected) container else BrowseColors.SurfaceEmphasis,
            pressedContentColor = if (selected) content else BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(CircleShape),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = SearchTouchTarget)
                .padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(ChipIconSize),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(ChipIconSize),
                )
            }
        }
    }
}

// ── Recents, messages ──────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun PhoneRecents(
    recentQueries: List<String>,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    // A tablet keeps the rows as wide as the search field, at the start, instead of 750dp across.
    val rowWidth = if (isRoomyPhoneLayout()) Modifier.widthIn(max = SearchFieldMaxWidth) else Modifier
    FocusSafeLazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = phoneInnerGutter(), end = phoneInnerGutter(), bottom = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        item(key = "recent-header") {
            Row(
                modifier = rowWidth.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.search_recent_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                )
                PhoneTextAction(label = stringResource(R.string.search_clear_history), onClick = onClear)
            }
        }
        items(recentQueries, key = { "recent-$it" }) { recentQuery ->
            val description = stringResource(R.string.a11y_recent_search, recentQuery)
            TvClickableSurface(
                onClick = { onSelect(recentQuery) },
                modifier = rowWidth
                    .fillMaxWidth()
                    .heightIn(min = RecentRowMinHeight)
                    .semantics { contentDescription = description },
                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                colors = phoneRowColors(),
                border = selectableFocusBorder(BrowseShapes.Control),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = RecentRowMinHeight)
                        .padding(horizontal = spacing.md, vertical = spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = BrowseColors.TextSecondary,
                        modifier = Modifier.size(RowIconSize),
                    )
                    Text(
                        text = recentQuery,
                        style = MaterialTheme.typography.bodyLarge,
                        color = BrowseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** A tertiary text action: no container and no stroke at rest, 48dp tall. */
@Composable
private fun PhoneTextAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.heightIn(min = SearchTouchTarget),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = BrowseColors.SurfaceEmphasis,
            focusedContentColor = BrowseColors.TextPrimary,
            pressedContainerColor = BrowseColors.SurfaceEmphasis,
            pressedContentColor = BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Box(
            modifier = Modifier.heightIn(min = SearchTouchTarget).padding(horizontal = spacing.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun phoneRowColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.SurfaceElevated,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.SurfaceEmphasis,
    focusedContentColor = BrowseColors.TextPrimary,
    pressedContainerColor = BrowseColors.SurfaceEmphasis,
    pressedContentColor = BrowseColors.TextPrimary,
)

@Composable
private fun PhoneSearchMessage(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = spacing.lg)
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = if (isRoomyPhoneLayout()) Modifier.widthIn(max = SearchFieldMaxWidth) else Modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (action != null) {
                Box(modifier = Modifier.padding(top = spacing.xs)) { action() }
            }
        }
    }
}

@Composable
private fun PhoneSearchLoading(modifier: Modifier = Modifier) {
    val loadingLabel = stringResource(R.string.search_loading_title)
    Box(
        modifier = modifier
            .fillMaxSize()
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = loadingLabel
            },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = BrowseColors.Brand, modifier = Modifier.size(LoadingIndicatorSize))
    }
}

// ── Results ────────────────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun PhoneSearchResults(
    uiState: SearchUiState,
    channelChecks: ChannelChecksUi,
    selectedTab: SearchTab,
    nowMs: Long,
    availableWidth: Dp,
    listState: androidx.compose.foundation.lazy.LazyListState,
    isLocked: (Long, Long?, Boolean, Boolean) -> Boolean,
    recordingChannelIds: Set<Long>,
    scheduledChannelIds: Set<Long>,
    onSeeAll: (SearchTab) -> Unit,
    onBuildCompleteIndex: () -> Unit,
    onLookLater: () -> Unit,
    onChannelActivate: (Channel, Program?, Boolean) -> Unit,
    onMovieActivate: (Movie, Boolean) -> Unit,
    onSeriesActivate: (Series, Boolean) -> Unit,
    onChannelActions: (Channel) -> Unit,
    onMovieActions: (Movie) -> Unit,
    onSeriesActions: (Series) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val roomy = isRoomyPhoneLayout()
    val minCell = CatalogPhoneMetrics.PosterGridMinCell
    val spec = remember(availableWidth, spacing.cardGap, minCell) { phonePosterGridSpec(availableWidth, spacing.cardGap, minCell) }
    val allScope = selectedTab == SearchTab.ALL
    val showChannels = allScope || selectedTab == SearchTab.LIVE
    val showMovies = allScope || selectedTab == SearchTab.MOVIES
    val showSeries = allScope || selectedTab == SearchTab.SERIES
    val seeAllLabel = stringResource(R.string.category_see_all)
    val channelGroups = uiState.channelGroups
    val channelLimit = when {
        !allScope -> Int.MAX_VALUE
        channelGroups.size > 1 -> AllScopeGroupLimit
        else -> AllScopeChannelLimit
    }
    val posterRowLimit = if (allScope) AllScopePosterRows else Int.MAX_VALUE
    val posterLimit = if (allScope) spec.columns * AllScopePosterRows else Int.MAX_VALUE
    // A finished check sorts the channels by quality. The list would follow the channel that was at the top of the
    // screen to its new place; showing the best ones is more useful.
    val ranking = channelChecks.ranking
    var shownRanking by remember { mutableStateOf(ranking) }
    LaunchedEffect(ranking) {
        if (ranking == shownRanking) return@LaunchedEffect
        shownRanking = ranking
        val top = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String
        if (top?.startsWith(ChannelKeyPrefix) == true) listState.requestScrollToItem(0)
    }
    fun seeAllFor(show: Boolean, tab: SearchTab): (() -> Unit)? = if (show) { { onSeeAll(tab) } } else null

    FocusSafeLazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = phoneInnerGutter(), end = phoneInnerGutter(), bottom = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        if (uiState.catalogCompleteness != CatalogCompleteness.COMPLETE) {
            item(key = "catalog-notice") {
                PhoneCatalogNotice(
                    completeness = uiState.catalogCompleteness,
                    onBuildCompleteIndex = onBuildCompleteIndex,
                )
            }
        }

        if (showChannels && uiState.offersLaterProgrammes) {
            item(key = "nothing-on-now") {
                SearchNothingOnNow(onLookLater = onLookLater, minHeight = SearchTouchTarget)
            }
        }

        if (showChannels) channelGroups.forEachIndexed { groupIndex, group ->
            // By position, not by group: a group that arrives above the others must not push itself out of sight.
            item(key = "header-live-$groupIndex") {
                PhoneSectionHeader(
                    title = stringResource(uiState.titleOf(group)),
                    count = group.channels.size.toString(),
                    actionLabel = seeAllLabel,
                    onAction = seeAllFor(group.channels.size > channelLimit, SearchTab.LIVE),
                )
            }
            // A locked channel is not opened behind the user's back, not even to test it.
            val checkable = uiState.channels.filterNot { isLocked(it.providerId, it.categoryId, it.isAdult, it.isUserProtected) }
            if (groupIndex == 0 && checkable.isNotEmpty()) {
                item(key = "check-live") {
                    StreamCheckBar(
                        state = channelChecks.barStateFor(checkable),
                        onStart = { channelChecks.onStart(checkable) },
                        onStop = channelChecks.onStop,
                        modifier = Modifier.fillMaxWidth(),
                        buttonMinHeight = SearchTouchTarget,
                    )
                }
            }
            channelRows(
                channels = group.channels.take(channelLimit),
                columns = if (roomy) 2 else 1,
                gap = spacing.cardGap,
                keyOf = group::keyOf,
            ) { channel ->
                val locked = isLocked(channel.providerId, channel.categoryId, channel.isAdult, channel.isUserProtected)
                PhoneChannelRow(
                    channel = channel,
                    nowMs = nowMs,
                    locked = locked,
                    isRecording = channel.id in recordingChannelIds,
                    isScheduledRecording = channel.id in scheduledChannelIds,
                    guideMatch = group.programs[channel.id],
                    checkBadge = channelChecks.badgeFor(channel).takeUnless { locked },
                    onClick = { onChannelActivate(channel, group.guideTarget(channel), locked) },
                    onActions = { onChannelActions(channel) },
                )
            }
        }

        if (showMovies && uiState.movies.isNotEmpty()) {
            item(key = "header-movies") {
                PhoneSectionHeader(
                    title = stringResource(R.string.search_movies),
                    count = uiState.movies.size.toString(),
                    actionLabel = seeAllLabel,
                    onAction = seeAllFor(uiState.movies.size > posterLimit, SearchTab.MOVIES),
                )
            }
            posterRows(
                keyPrefix = "movie-row-",
                source = uiState.movies,
                idOf = { it.id },
                spec = spec,
                gap = spacing.cardGap,
                maxRows = posterRowLimit,
            ) { movie ->
                val locked = isLocked(movie.providerId, movie.categoryId, movie.isAdult, movie.isUserProtected)
                PhonePosterCell(width = spec.cardWidth, height = spec.cardHeight, onActions = { onMovieActions(movie) }) {
                    MovieCard(
                        movie = movie,
                        isLocked = locked,
                        onClick = { onMovieActivate(movie, locked) },
                        onLongClick = { onMovieActions(movie) },
                        width = spec.cardWidth,
                        height = spec.cardHeight,
                    )
                }
            }
        }

        if (showSeries && uiState.series.isNotEmpty()) {
            item(key = "header-series") {
                PhoneSectionHeader(
                    title = stringResource(R.string.search_series),
                    count = uiState.series.size.toString(),
                    actionLabel = seeAllLabel,
                    onAction = seeAllFor(uiState.series.size > posterLimit, SearchTab.SERIES),
                )
            }
            posterRows(
                keyPrefix = "series-row-",
                source = uiState.series,
                idOf = { it.id },
                spec = spec,
                gap = spacing.cardGap,
                maxRows = posterRowLimit,
            ) { seriesItem ->
                val locked = isLocked(seriesItem.providerId, seriesItem.categoryId, seriesItem.isAdult, seriesItem.isUserProtected)
                PhonePosterCell(width = spec.cardWidth, height = spec.cardHeight, onActions = { onSeriesActions(seriesItem) }) {
                    SeriesCard(
                        series = seriesItem,
                        isLocked = locked,
                        onClick = { onSeriesActivate(seriesItem, locked) },
                        onLongClick = { onSeriesActions(seriesItem) },
                        width = spec.cardWidth,
                        height = spec.cardHeight,
                    )
                }
            }
        }
    }
}

private const val ChannelKeyPrefix = "channel-"

/**
 * Channel rows: one per line, or [columns] equal columns per line on a tablet. Each lazy item is one line, so the
 * list stays the only scrolling container.
 */
private fun LazyListScope.channelRows(
    channels: List<Channel>,
    columns: Int,
    gap: Dp,
    keyOf: (Channel) -> String,
    row: @Composable (Channel) -> Unit,
) {
    if (columns <= 1) {
        items(channels, key = { ChannelKeyPrefix + keyOf(it) }) { channel -> row(channel) }
        return
    }
    val lines = channels.chunked(columns)
    items(lines, key = { line -> "${ChannelKeyPrefix}line-" + line.joinToString("-", transform = keyOf) }) { line ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            line.forEach { channel -> Box(modifier = Modifier.weight(1f)) { row(channel) } }
            // A short last line keeps its columns the same width as the lines above it.
            repeat(columns - line.size) { Box(modifier = Modifier.weight(1f)) }
        }
    }
}

/** Poster rows: [items] chunked by the grid's column count, at most [maxRows] of them. */
private fun <T : Any> LazyListScope.posterRows(
    keyPrefix: String,
    source: List<T>,
    idOf: (T) -> Long,
    spec: PhonePosterGridSpec,
    gap: Dp,
    maxRows: Int,
    cell: @Composable (T) -> Unit,
) {
    val rows = source.chunked(spec.columns).take(maxRows)
    items(rows, key = { row -> keyPrefix + row.joinToString("-") { idOf(it).toString() } }) { row ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            row.forEach { item -> cell(item) }
        }
    }
}

/** A poster and, over its top corner, the visible way into the item menu that a long press also opens. */
@Composable
private fun PhonePosterCell(
    width: Dp,
    height: Dp,
    onActions: () -> Unit,
    card: @Composable () -> Unit,
) {
    Box(modifier = Modifier.size(width = width, height = height)) {
        card()
        TvClickableSurface(
            onClick = onActions,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = CatalogPhoneMetrics.PosterMenuTopOffset)
                .size(SearchTouchTarget),
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = Color.White,
                focusedContainerColor = Color.Transparent,
                focusedContentColor = Color.White,
                pressedContainerColor = Color.Transparent,
                pressedContentColor = Color.White,
            ),
            border = selectableFocusBorder(CircleShape),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                // Over artwork the glyph is white on a black scrim (rules 2 and 9).
                Box(
                    modifier = Modifier
                        .size(PosterMenuBadgeSize)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = PosterMenuScrimAlpha)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(com.streamvault.core.ui.R.string.navigation_more),
                        tint = Color.White,
                        modifier = Modifier.size(PosterMenuIconSize),
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneChannelRow(
    channel: Channel,
    nowMs: Long,
    locked: Boolean,
    isRecording: Boolean,
    isScheduledRecording: Boolean,
    guideMatch: Program?,
    checkBadge: StreamCheckBadge?,
    onClick: () -> Unit,
    onActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val lockedLabel = stringResource(R.string.a11y_locked)
    val hasUsableArchive = channel.archivePlaybackCapability().offersCatchUp
    val catchUpDescription = if (hasUsableArchive && !locked) stringResource(R.string.a11y_catch_up_available) else null
    val cardProgram = channel.cardProgram(guideMatch, nowMs)
    val programDescription = if (locked) null else cardProgram?.spokenLabel()
    val checkLabel = checkBadge?.let { streamCheckLabel(it) }
    val channelDescription = buildString {
        append(
            channel.displayNumber?.let { stringResource(R.string.a11y_channel_with_number, it, channel.name) }
                ?: channel.name
        )
        if (programDescription != null) {
            append(". ")
            append(programDescription)
        }
        if (catchUpDescription != null) {
            append(". ")
            append(catchUpDescription)
        }
        if (checkLabel != null) {
            append(". ")
            append(checkLabel)
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ChannelRowMinHeight)
            .clip(BrowseShapes.Control)
            .background(BrowseColors.SurfaceElevated),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row and its menu button are siblings, so a tap on either is unambiguous.
        TvClickableSurface(
            onClick = onClick,
            onLongClick = onActions,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = ChannelRowMinHeight)
                .semantics(mergeDescendants = true) {
                    contentDescription = channelDescription
                    if (locked) stateDescription = lockedLabel
                },
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = BrowseColors.TextPrimary,
                focusedContainerColor = BrowseColors.SurfaceEmphasis,
                focusedContentColor = BrowseColors.TextPrimary,
                pressedContainerColor = BrowseColors.SurfaceEmphasis,
                pressedContentColor = BrowseColors.TextPrimary,
            ),
            border = selectableFocusBorder(BrowseShapes.Control),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ChannelRowMinHeight)
                    .padding(start = spacing.sm, top = spacing.xs, bottom = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                ChannelLogoBadge(
                    channelName = channel.name,
                    logoUrl = channel.logoUrl,
                    modifier = Modifier.size(ChannelLogoSize),
                    shape = BrowseShapes.Artwork,
                    backgroundColor = BrowseColors.SurfaceEmphasis,
                    contentPadding = PaddingValues(spacing.xxs),
                    textStyle = MaterialTheme.typography.titleMedium,
                    textColor = BrowseColors.TextSecondary,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Text(
                        text = buildString {
                            channel.displayNumber?.let {
                                append(it)
                                append("  ")
                            }
                            append(channel.name)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = BrowseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!locked) {
                        // The same state labels as the TV card: text in a small container, never colour alone.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                        ) {
                            if (cardProgram?.isUpcoming != true) PhoneChannelBadge(stringResource(R.string.card_live_badge))
                            checkBadge?.let { StreamCheckPill(it) }
                            if (hasUsableArchive) PhoneChannelBadge(stringResource(R.string.badge_catch_up))
                            if (isRecording) {
                                PhoneChannelBadge(stringResource(R.string.badge_recording))
                            } else if (isScheduledRecording) {
                                PhoneChannelBadge(stringResource(R.string.badge_scheduled))
                            }
                        }
                    }
                    if (locked) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = BrowseColors.TextSecondary,
                                modifier = Modifier.size(ChipIconSize),
                            )
                            Text(
                                text = stringResource(R.string.home_locked_short),
                                style = MaterialTheme.typography.bodySmall,
                                color = BrowseColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else if (cardProgram != null) {
                        val program = cardProgram.program
                        Text(
                            text = cardProgram.label(),
                            style = MaterialTheme.typography.bodySmall,
                            color = BrowseColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!cardProgram.isUpcoming) LinearProgressIndicator(
                            progress = {
                                channelProgressFraction(
                                    nowMs = nowMs,
                                    startTimeMs = program.startTime,
                                    endTimeMs = program.endTime,
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(ProgressBarHeight)
                                .clip(BrowseShapes.Control),
                            color = BrowseColors.Info,
                            trackColor = BrowseColors.SurfaceEmphasis,
                        )
                    }
                }
            }
        }
        TvIconButton(
            onClick = onActions,
            modifier = Modifier.size(SearchTouchTarget),
        ) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(com.streamvault.core.ui.R.string.navigation_more),
                modifier = Modifier.size(RowIconSize),
            )
        }
    }
}

/** A small state label of a channel row (Live, Catch up, Rec, Sched): text on the emphasis fill, 12sp. */
@Composable
private fun PhoneChannelBadge(label: String) {
    val spacing = LocalAppSpacing.current
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = BrowseColors.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(BrowseShapes.Control)
            .background(BrowseColors.SurfaceEmphasis)
            .padding(horizontal = spacing.xs, vertical = spacing.xxs),
    )
}

@Composable
private fun PhoneCatalogNotice(
    completeness: CatalogCompleteness,
    onBuildCompleteIndex: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Text(
            text = stringResource(
                when (completeness) {
                    CatalogCompleteness.INDEXING -> R.string.search_catalog_indexing
                    CatalogCompleteness.TRUNCATED -> R.string.search_catalog_truncated
                    CatalogCompleteness.PARTIAL -> R.string.search_catalog_downloaded_only
                    CatalogCompleteness.COMPLETE -> R.string.search_catalog_complete
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = BrowseColors.Warning,
        )
        if (completeness == CatalogCompleteness.PARTIAL || completeness == CatalogCompleteness.TRUNCATED) {
            TvSecondaryButton(onClick = onBuildCompleteIndex, minHeight = SearchTouchTarget) {
                Text(
                    text = stringResource(R.string.search_build_complete_index),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ── Item actions ───────────────────────────────────────────────────────────────────────────────────────────────

/** The long-press menu of a result, as the phone action sheet. Same three actions and states as the TV dialog. */
@Composable
internal fun SearchItemActionsSheetPhone(
    title: String,
    isFavorite: Boolean,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onHide: (() -> Unit)?,
    onToggleLock: (() -> Unit)?,
    isProtected: Boolean,
    isWatched: Boolean,
    onToggleWatched: (() -> Unit)?,
) {
    val watchedAction = onToggleWatched?.let {
        AppSheetAction(
            label = stringResource(if (isWatched) R.string.watched_unmark else R.string.watched_mark),
            icon = watchedActionIcon(isWatched),
            onClick = it,
        )
    }
    AppActionSheet(
        title = title,
        onDismissRequest = onDismiss,
        actions = listOfNotNull(
            AppSheetAction(
                label = if (isFavorite) {
                    stringResource(R.string.search_actions_remove_favorite)
                } else {
                    stringResource(R.string.search_actions_add_favorite)
                },
                icon = Icons.Default.Star,
                onClick = onToggleFavorite,
            ),
            watchedAction,
            AppSheetAction(
                label = if (onHide != null) {
                    stringResource(R.string.search_actions_hide_category)
                } else {
                    stringResource(R.string.search_actions_hide_no_category)
                },
                icon = Icons.Default.Close,
                destructive = true,
                enabled = onHide != null,
                onClick = onHide ?: {},
            ),
            AppSheetAction(
                label = when {
                    onToggleLock == null -> stringResource(R.string.search_actions_lock_no_category)
                    isProtected -> stringResource(R.string.search_actions_unlock)
                    else -> stringResource(R.string.search_actions_lock)
                },
                icon = Icons.Default.Lock,
                enabled = onToggleLock != null,
                onClick = onToggleLock ?: {},
            ),
        ),
    )
}

// ── Refinement sheets ──────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun PhoneSortSheet(
    tab: SearchTab,
    current: SearchSort,
    onSelect: (SearchSort) -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val selectedStateLabel = stringResource(R.string.a11y_selected)
    PremiumDialog(
        title = stringResource(R.string.search_sort_title),
        onDismissRequest = onDismiss,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                sortOptionsFor(tab).forEach { sort ->
                    PhoneOptionRow(
                        label = stringResource(sort.labelRes),
                        selected = sort == current,
                        selectedStateLabel = selectedStateLabel,
                        onClick = { onSelect(sort) },
                    )
                }
                if (tab == SearchTab.ALL) {
                    Text(
                        text = stringResource(R.string.search_sort_live_note),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                        modifier = Modifier.padding(top = spacing.xs),
                    )
                }
            }
        },
    )
}

/** A full-width option of a sheet, at least 48dp tall; the chosen one has a check and bold text as well as its fill. */
@Composable
private fun PhoneOptionRow(
    label: String,
    selected: Boolean,
    selectedStateLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.ControlContainer
    val content = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                this.selected = selected
                if (selected) stateDescription = selectedStateLabel
            },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = container,
            focusedContentColor = content,
            pressedContainerColor = if (selected) container else BrowseColors.SurfaceEmphasis,
            pressedContentColor = if (selected) content else BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SearchTouchTarget)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(RowIconSize),
                )
            }
        }
    }
}

@Composable
private fun PhoneFiltersSheet(
    initial: SearchFilters,
    options: SearchFilterOptions,
    unrefined: SearchResultSet,
    onApply: (SearchFilters) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val selectedStateLabel = stringResource(R.string.a11y_selected)
    var draft by remember { mutableStateOf(initial) }
    val matchCount = remember(draft, unrefined) {
        unrefined.refined(SearchRefinements(filters = draft)).total
    }
    // Leaving the sheet by any route applies the draft, as on TV, so a picked chip is never silently thrown away.
    val applyAndClose = { onApply(draft) }

    PremiumDialog(
        title = stringResource(R.string.search_filters_button),
        onDismissRequest = applyAndClose,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                if (options.decades.isNotEmpty()) {
                    PhoneFilterGroup(
                        title = stringResource(R.string.search_filter_year),
                        anySelected = draft.decades.isEmpty(),
                        onAny = { draft = draft.copy(decades = emptySet()) },
                        selectedStateLabel = selectedStateLabel,
                    ) {
                        options.decades.forEach { decade ->
                            PhoneChip(
                                text = decadeLabel(decade),
                                selected = decade in draft.decades,
                                onClick = { draft = draft.copy(decades = draft.decades.toggled(decade)) },
                                selectedStateLabel = selectedStateLabel,
                            )
                        }
                    }
                }
                if (options.genres.isNotEmpty()) {
                    PhoneFilterGroup(
                        title = stringResource(R.string.search_filter_genre),
                        anySelected = draft.genres.isEmpty(),
                        onAny = { draft = draft.copy(genres = emptySet()) },
                        selectedStateLabel = selectedStateLabel,
                    ) {
                        options.genres.forEach { genre ->
                            PhoneChip(
                                text = genre,
                                selected = draft.genres.any { it.equals(genre, ignoreCase = true) },
                                onClick = { draft = draft.copy(genres = draft.genres.toggledIgnoringCase(genre)) },
                                selectedStateLabel = selectedStateLabel,
                            )
                        }
                    }
                }
                if (options.hasRatings) {
                    PhoneFilterGroup(
                        title = stringResource(R.string.search_filter_rating),
                        anySelected = draft.minRating == 0,
                        onAny = { draft = draft.copy(minRating = 0) },
                        selectedStateLabel = selectedStateLabel,
                    ) {
                        SearchRatingThresholds.forEach { threshold ->
                            PhoneChip(
                                text = stringResource(R.string.search_filter_rating_min, threshold),
                                selected = draft.minRating == threshold,
                                onClick = { draft = draft.copy(minRating = threshold) },
                                selectedStateLabel = selectedStateLabel,
                            )
                        }
                    }
                }
                if (options.categories.isNotEmpty()) {
                    PhoneFilterGroup(
                        title = stringResource(R.string.vod_filter_category_label),
                        anySelected = draft.categories.isEmpty(),
                        onAny = { draft = draft.copy(categories = emptySet()) },
                        selectedStateLabel = selectedStateLabel,
                    ) {
                        options.categories.forEach { category ->
                            PhoneChip(
                                text = category,
                                selected = draft.categories.any { it.equals(category, ignoreCase = true) },
                                onClick = {
                                    draft = draft.copy(categories = draft.categories.toggledIgnoringCase(category))
                                },
                                selectedStateLabel = selectedStateLabel,
                            )
                        }
                    }
                }
                if (options.hasGuide) {
                    PhoneChip(
                        text = stringResource(R.string.search_filter_guide_only),
                        selected = draft.guideOnly,
                        onClick = { draft = draft.copy(guideOnly = !draft.guideOnly) },
                        selectedStateLabel = selectedStateLabel,
                        maxLines = 2,
                    )
                }
            }
        },
        footer = {
            // Reset is secondary; Show results is the sheet's one primary action (rule 12).
            PremiumDialogFooterButton(
                label = stringResource(R.string.search_filters_reset),
                onClick = { draft = SearchFilters() },
                modifier = Modifier.heightIn(min = SearchTouchTarget),
            )
            PremiumDialogFooterButton(
                label = stringResource(R.string.search_filters_show_results, matchCount),
                onClick = applyAndClose,
                modifier = Modifier.heightIn(min = SearchTouchTarget),
                emphasized = true,
            )
        },
    )
}

@Composable
private fun PhoneFilterGroup(
    title: String,
    anySelected: Boolean,
    onAny: () -> Unit,
    selectedStateLabel: String,
    chips: @Composable () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            PhoneChip(
                text = stringResource(R.string.search_filter_any),
                selected = anySelected,
                onClick = onAny,
                selectedStateLabel = selectedStateLabel,
            )
            chips()
        }
    }
}
