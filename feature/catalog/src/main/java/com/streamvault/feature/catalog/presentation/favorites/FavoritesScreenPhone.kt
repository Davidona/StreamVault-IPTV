package com.streamvault.feature.catalog.presentation.favorites

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.reorder.ReorderableColumn
import com.streamvault.core.ui.components.reorder.moved
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.FocusSafeLazyVerticalGrid
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.layout.PHONE_MAX_WIDTH_DP
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.Movie
import com.streamvault.domain.model.Series
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.presentation.components.MovieCard
import com.streamvault.feature.catalog.presentation.components.SeriesCard
import com.streamvault.feature.catalog.presentation.components.phone.CatalogPhoneMetrics
import com.streamvault.feature.catalog.presentation.components.phone.phoneInnerGutter

/** Chip height and the touch target of every icon button on this screen. */
private val ChipHeight = 48.dp
private val TouchTarget = 48.dp
private val ChipIconSize = 18.dp
private val ChipMaxWidth = 240.dp

/** Channel row: at least 64dp tall with a 48dp logo. */
private val ChannelRowMinHeight = 64.dp
private val ChannelLogoSize = 48.dp

/** Continue-watching and recent-live cards. */
private val HistoryCardWidth = 200.dp

/** Widest the reorder list and the empty-state text grow, so a tablet does not stretch them. */
private val ReorderListMaxWidth = 640.dp
private val EmptyStateMaxWidth = 360.dp

/** Black scrim behind the overflow button drawn over poster artwork (55% or more, rule 9). */
private const val OverflowScrimAlpha = 0.6f

private const val GlobalSectionKey = "global"

private enum class PhoneFavoritesSheet { Menu, Sort, Views, Scope, Groups }

/**
 * The phone layout of the Saved library: a chip row (type chips and custom groups), channel rows or a poster grid,
 * and a touch reorder mode. All data and ordering logic stays in [FavoritesViewModel]; the inputs below are the same
 * derived lists the television branch of `FavoritesScreen` uses.
 */
@Composable
internal fun FavoritesPhoneContent(
    uiState: FavoritesUiState,
    filteredSections: List<FavoriteSectionUiModel>,
    visibleContinueWatching: List<SavedHistoryUiModel>,
    visibleRecentLive: List<SavedHistoryUiModel>,
    visibleManagedGroups: List<SavedGroupManagementUiModel>,
    hasVisibleContent: Boolean,
    viewModel: FavoritesViewModel,
    onOpenFavorite: (FavoriteUiModel) -> Unit,
    onHistoryClick: (SavedHistoryUiModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current

    if (uiState.isLoading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.favorites_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = palette.textPrimary,
            )
        }
        return
    }

    val reorderSection = if (uiState.isReorderMode) {
        (filteredSections.firstOrNull { it.key == uiState.reorderSectionKey }
            ?: uiState.sections.firstOrNull { it.key == uiState.reorderSectionKey })
    } else null

    if (reorderSection != null) {
        PhoneReorderContent(
            section = reorderSection,
            viewModel = viewModel,
            modifier = modifier,
        )
        return
    }

    if (!hasVisibleContent) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .widthIn(max = EmptyStateMaxWidth)
                    .padding(horizontal = spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Text(
                    text = stringResource(R.string.favorites_no_favorites),
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.favorites_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    var selectedKey by rememberSaveable { mutableStateOf(GlobalSectionKey) }
    var sheet by remember { mutableStateOf<PhoneFavoritesSheet?>(null) }
    val effectiveKey = if (
        selectedKey == GlobalSectionKey ||
        visibleManagedGroups.any { "group:${it.group.id}" == selectedKey }
    ) {
        selectedKey
    } else {
        GlobalSectionKey
    }
    val section = filteredSections.firstOrNull { it.key == effectiveKey }
    val selectedGroup = visibleManagedGroups.firstOrNull { "group:${it.group.id}" == effectiveKey }
    val canReorder = selectedGroup != null && section != null && section.items.size > 1
    val startReorder = {
        if (section != null && section.items.isNotEmpty()) {
            viewModel.enterReorderMode(section.key, section.items.first())
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        PhoneFavoritesChipRow(
            uiState = uiState,
            groups = visibleManagedGroups,
            selectedKey = effectiveKey,
            onTypeSelected = { filter ->
                selectedKey = GlobalSectionKey
                if (uiState.selectedPreset != SavedLibraryPreset.ALL_SAVED) {
                    viewModel.selectPreset(SavedLibraryPreset.ALL_SAVED)
                }
                viewModel.selectFilter(filter)
            },
            onGroupSelected = { group ->
                selectedKey = "group:${group.group.id}"
                if (uiState.selectedPreset != SavedLibraryPreset.ALL_SAVED &&
                    uiState.selectedPreset != SavedLibraryPreset.CUSTOM_GROUPS
                ) {
                    viewModel.selectPreset(SavedLibraryPreset.ALL_SAVED)
                }
                if (uiState.selectedFilter != SavedLibraryFilter.ALL) {
                    viewModel.selectFilter(SavedLibraryFilter.ALL)
                }
            },
            onGroupLongClick = viewModel::showGroupOptions,
            onOptionsClick = { sheet = PhoneFavoritesSheet.Menu },
        )

        PhoneFavoritesBody(
            section = section,
            continueWatching = if (effectiveKey == GlobalSectionKey) visibleContinueWatching else emptyList(),
            recentLive = if (effectiveKey == GlobalSectionKey) visibleRecentLive else emptyList(),
            selectedGroup = selectedGroup,
            canReorder = canReorder,
            onReorder = startReorder,
            onManageGroup = viewModel::showGroupOptions,
            onOpenFavorite = onOpenFavorite,
            onItemOptions = viewModel::showItemOptions,
            onHistoryClick = onHistoryClick,
            modifier = Modifier.weight(1f),
        )
    }

    PhoneFavoritesSheets(
        sheet = sheet,
        onSheetChange = { sheet = it },
        uiState = uiState,
        groups = visibleManagedGroups,
        canReorder = canReorder,
        onReorder = startReorder,
        viewModel = viewModel,
    )

    uiState.itemDialogItem?.let { item ->
        PhoneItemActionSheet(
            item = item,
            moveTargets = uiState.itemMoveTargets,
            viewModel = viewModel,
        )
    }
}

@Composable
private fun PhoneFavoritesChipRow(
    uiState: FavoritesUiState,
    groups: List<SavedGroupManagementUiModel>,
    selectedKey: String,
    onTypeSelected: (SavedLibraryFilter) -> Unit,
    onGroupSelected: (SavedGroupManagementUiModel) -> Unit,
    onGroupLongClick: (SavedGroupManagementUiModel) -> Unit,
    onOptionsClick: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val typeChips = listOf(
        SavedLibraryFilter.ALL to stringResource(R.string.search_all),
        SavedLibraryFilter.LIVE to stringResource(R.string.search_live_tv),
        SavedLibraryFilter.MOVIE to stringResource(R.string.search_movies),
        SavedLibraryFilter.SERIES to stringResource(R.string.search_series),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FocusSafeLazyRow(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = phoneInnerGutter()),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            edgeGutterStart = LocalPhoneContentGutter.current,
            fadeWidth = 0.dp,
        ) {
            items(typeChips, key = { "type:${it.first.name}" }) { (filter, label) ->
                PhoneFavoritesChip(
                    label = label,
                    selected = selectedKey == GlobalSectionKey && uiState.selectedFilter == filter,
                    onClick = { onTypeSelected(filter) },
                )
            }
            items(groups, key = { "group:${it.group.id}" }) { group ->
                PhoneFavoritesChip(
                    label = group.group.name,
                    selected = selectedKey == "group:${group.group.id}",
                    onClick = { onGroupSelected(group) },
                    onLongClick = { onGroupLongClick(group) },
                )
            }
        }
        TvIconButton(
            onClick = onOptionsClick,
            modifier = Modifier.size(TouchTarget),
        ) {
            Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.library_action_filters_sort),
            )
        }
    }
}

@Composable
private fun PhoneFavoritesChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated
    val ink = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.heightIn(min = ChipHeight).widthIn(max = ChipMaxWidth),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = ink,
            focusedContainerColor = container,
            focusedContentColor = ink,
        ),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = ChipHeight)
                .padding(horizontal = spacing.md),
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Selected is shown by the check as well as the fill (rule 10).
            if (selected) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(ChipIconSize),
                    tint = ink,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneFavoritesBody(
    section: FavoriteSectionUiModel?,
    continueWatching: List<SavedHistoryUiModel>,
    recentLive: List<SavedHistoryUiModel>,
    selectedGroup: SavedGroupManagementUiModel?,
    canReorder: Boolean,
    onReorder: () -> Unit,
    onManageGroup: (SavedGroupManagementUiModel) -> Unit,
    onOpenFavorite: (FavoriteUiModel) -> Unit,
    onItemOptions: (FavoriteUiModel) -> Unit,
    onHistoryClick: (SavedHistoryUiModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val available = (maxWidth - inner * 2).coerceAtLeast(0.dp)
        val gap = spacing.cardGap
        val wide = maxWidth >= PHONE_MAX_WIDTH_DP.dp
        val spec = com.streamvault.feature.catalog.presentation.components.phone.phonePosterGridSpec(
            availableWidth = available,
            gap = gap,
            minCell = CatalogPhoneMetrics.PosterGridMinCell,
        )
        // Upright tablet: an even column count so channel rows can sit two to a line.
        val columns = if (wide) (spec.columns / 2 * 2).coerceAtLeast(2) else spec.columns
        val rowSpan = if (wide) columns / 2 else columns
        val cardWidth = ((available - gap * (columns - 1)) / columns).coerceAtLeast(0.dp)
        val cardHeight = cardWidth * CatalogPhoneMetrics.PosterAspect

        val items = section?.items.orEmpty()
        val channels = items.filter { it.favorite.contentType == ContentType.LIVE }
        val movies = items.filter { it.favorite.contentType == ContentType.MOVIE }
        val series = items.filter { it.favorite.contentType == ContentType.SERIES }
        val showHeaders = listOf(channels, movies, series).count { it.isNotEmpty() } > 1

        FocusSafeLazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = inner,
                end = inner,
                top = spacing.xs,
                bottom = spacing.lg,
            ),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            if (canReorder || selectedGroup != null) {
                item(key = "group_actions", span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        if (canReorder) {
                            TvSecondaryButton(
                                onClick = onReorder,
                                modifier = Modifier.weight(1f, fill = false),
                                minHeight = TouchTarget,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SwapVert,
                                    contentDescription = null,
                                    modifier = Modifier.size(ChipIconSize),
                                )
                                Text(
                                    text = stringResource(R.string.category_options_reorder),
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(start = spacing.xs),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (selectedGroup != null) {
                            TvSecondaryButton(
                                onClick = { onManageGroup(selectedGroup) },
                                modifier = Modifier.weight(1f, fill = false),
                                minHeight = TouchTarget,
                            ) {
                                Text(
                                    text = stringResource(R.string.library_saved_manage_action),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            if (continueWatching.isNotEmpty()) {
                item(key = "continue_watching", span = { GridItemSpan(maxLineSpan) }) {
                    PhoneHistoryRow(
                        title = stringResource(R.string.favorites_continue_title),
                        items = continueWatching,
                        onItemClick = onHistoryClick,
                        inner = inner,
                    )
                }
            }
            if (recentLive.isNotEmpty()) {
                item(key = "recent_live", span = { GridItemSpan(maxLineSpan) }) {
                    PhoneHistoryRow(
                        title = stringResource(R.string.favorites_recent_live_title),
                        items = recentLive,
                        onItemClick = onHistoryClick,
                        inner = inner,
                    )
                }
            }

            if (items.isEmpty()) {
                item(key = "section_empty", span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = spacing.xl),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.library_filter_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = BrowseColors.TextSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(max = EmptyStateMaxWidth),
                        )
                    }
                }
            } else {
                if (channels.isNotEmpty()) {
                    if (showHeaders) {
                        item(key = "header:live", span = { GridItemSpan(maxLineSpan) }) {
                            PhoneSectionHeader(title = stringResource(R.string.search_live_tv))
                        }
                    }
                    items(
                        items = channels,
                        key = { "live:${it.favorite.id}" },
                        span = { GridItemSpan(rowSpan) },
                    ) { item ->
                        PhoneChannelRow(
                            item = item,
                            onClick = { onOpenFavorite(item) },
                            onOptions = { onItemOptions(item) },
                        )
                    }
                }
                if (movies.isNotEmpty()) {
                    if (showHeaders) {
                        item(key = "header:movie", span = { GridItemSpan(maxLineSpan) }) {
                            PhoneSectionHeader(title = stringResource(R.string.search_movies))
                        }
                    }
                    items(items = movies, key = { "movie:${it.favorite.id}" }) { item ->
                        PhonePosterCell(
                            item = item,
                            width = cardWidth,
                            height = cardHeight,
                            onClick = { onOpenFavorite(item) },
                            onOptions = { onItemOptions(item) },
                        )
                    }
                }
                if (series.isNotEmpty()) {
                    if (showHeaders) {
                        item(key = "header:series", span = { GridItemSpan(maxLineSpan) }) {
                            PhoneSectionHeader(title = stringResource(R.string.search_series))
                        }
                    }
                    items(items = series, key = { "series:${it.favorite.id}" }) { item ->
                        PhonePosterCell(
                            item = item,
                            width = cardWidth,
                            height = cardHeight,
                            onClick = { onOpenFavorite(item) },
                            onOptions = { onItemOptions(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneHistoryRow(
    title: String,
    items: List<SavedHistoryUiModel>,
    onItemClick: (SavedHistoryUiModel) -> Unit,
    inner: androidx.compose.ui.unit.Dp,
) {
    val spacing = LocalAppSpacing.current
    Column(modifier = Modifier.fillMaxWidth()) {
        PhoneSectionHeader(title = title)
        FocusSafeLazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            edgeGutterStart = LocalPhoneContentGutter.current + inner,
            edgeGutterEnd = LocalPhoneContentGutter.current + inner,
            fadeWidth = 0.dp,
        ) {
            items(items, key = { "${it.history.contentType}:${it.history.contentId}" }) { item ->
                TvClickableSurface(
                    onClick = { onItemClick(item) },
                    modifier = Modifier.width(HistoryCardWidth).heightIn(min = ChannelRowMinHeight),
                    shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = BrowseColors.SurfaceElevated,
                        contentColor = BrowseColors.TextPrimary,
                        focusedContainerColor = BrowseColors.SurfaceElevated,
                        focusedContentColor = BrowseColors.TextPrimary,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = ChannelRowMinHeight)
                            .padding(horizontal = spacing.md, vertical = spacing.xs),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = BrowseColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = item.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = BrowseColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneChannelRow(
    item: FavoriteUiModel,
    onClick: () -> Unit,
    onOptions: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = ChannelRowMinHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TvClickableSurface(
            onClick = onClick,
            onLongClick = onOptions,
            modifier = Modifier.weight(1f).heightIn(min = ChannelRowMinHeight),
            shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = BrowseColors.SurfaceElevated,
                contentColor = BrowseColors.TextPrimary,
                focusedContainerColor = BrowseColors.SurfaceElevated,
                focusedContentColor = BrowseColors.TextPrimary,
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ChannelRowMinHeight)
                    .padding(horizontal = LocalAppSpacing.current.xs),
                horizontalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhoneItemSummary(item = item)
            }
        }
        TvIconButton(
            onClick = onOptions,
            modifier = Modifier.size(TouchTarget),
        ) {
            Icon(
                imageVector = Icons.Filled.MoreVert,
                contentDescription = stringResource(com.streamvault.core.ui.R.string.navigation_more),
            )
        }
    }
}

/** Logo (or initial) and the title and subtitle lines of one saved item. */
@Composable
private fun RowScope.PhoneItemSummary(item: FavoriteUiModel) {
    ChannelLogoBadge(
        channelName = item.title,
        logoUrl = null,
        modifier = Modifier.size(ChannelLogoSize),
        shape = BrowseShapes.Artwork,
    )
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(LocalAppSpacing.current.xxs),
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodyLarge,
            color = BrowseColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!item.subtitle.isNullOrBlank()) {
            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhonePosterCell(
    item: FavoriteUiModel,
    width: androidx.compose.ui.unit.Dp,
    height: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    onOptions: () -> Unit,
) {
    Box(modifier = Modifier.size(width = width, height = height)) {
        if (item.favorite.contentType == ContentType.SERIES) {
            SeriesCard(
                series = Series(
                    id = item.favorite.contentId,
                    name = item.title,
                    providerId = item.providerId,
                ),
                onClick = onClick,
                onLongClick = onOptions,
                width = width,
                height = height,
            )
        } else {
            MovieCard(
                movie = Movie(
                    id = item.favorite.contentId,
                    name = item.title,
                    categoryId = item.categoryId,
                    streamUrl = item.streamUrl,
                    providerId = item.providerId,
                ),
                onClick = onClick,
                onLongClick = onOptions,
                width = width,
                height = height,
            )
        }
        // The overflow button covers only its own 48dp disc, on a black scrim over the artwork (rule 9).
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(LocalAppSpacing.current.xxs)
                .background(Color.Black.copy(alpha = OverflowScrimAlpha), CircleShape),
        ) {
            TvIconButton(
                onClick = onOptions,
                modifier = Modifier.size(TouchTarget),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(com.streamvault.core.ui.R.string.navigation_more),
                    tint = Color.White,
                )
            }
        }
    }
}

/**
 * Touch reorder. The order is edited in a local list (drag handles); the view model is only called on Done, with the
 * same `enterReorderMode`, `moveItem` and `saveReorder` the television reorder panel uses, so Cancel can still restore
 * the original order through `cancelReorderMode`.
 */
@Composable
private fun PhoneReorderContent(
    section: FavoriteSectionUiModel,
    viewModel: FavoritesViewModel,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = phoneInnerGutter()
    var working by remember(section.key) { mutableStateOf(section.items) }
    val dragLabel = stringResource(R.string.favorites_reorder_mode)

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = inner, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.favorites_reorder_mode),
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TvSecondaryButton(
                onClick = viewModel::cancelReorderMode,
                minHeight = TouchTarget,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TvButton(
                onClick = { commitPhoneReorder(viewModel, section.key, working) },
                modifier = Modifier.heightIn(min = TouchTarget),
                colors = browsePrimaryButtonColors(),
            ) {
                Text(
                    text = stringResource(R.string.action_save_order),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            ReorderableColumn(
                items = working,
                key = { it.favorite.id },
                onMove = { from, to -> working = working.moved(from, to) },
                dragHandleLabel = dragLabel,
                modifier = Modifier.widthIn(max = ReorderListMaxWidth).fillMaxHeight(),
                contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.lg),
            ) { item, _ ->
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = ChannelRowMinHeight)
                        .padding(horizontal = spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhoneItemSummary(item = item)
                }
            }
        }
    }
}

/**
 * Applies [target] to the view model with its own reorder functions: each item that is not yet in its slot is
 * selected (`enterReorderMode`) and swapped upward (`moveItem(-1)`), then the order is saved.
 */
private fun commitPhoneReorder(
    viewModel: FavoritesViewModel,
    sectionKey: String,
    target: List<FavoriteUiModel>,
) {
    val targetIds = target.map { it.favorite.id }
    var current = viewModel.uiState.value.sections
        .firstOrNull { it.key == sectionKey }
        ?.items
        ?.map { it.favorite.id }
        ?: return
    targetIds.forEachIndexed { index, id ->
        val slots = current.indices.filter { current[it] in targetIds }
        val slot = slots.getOrNull(index) ?: return@forEachIndexed
        val position = current.indexOf(id)
        if (position > slot) {
            val item = target[index]
            viewModel.enterReorderMode(sectionKey, item)
            repeat(position - slot) { viewModel.moveItem(-1) }
            current = current.toMutableList().also { it.add(slot, it.removeAt(position)) }
        }
    }
    viewModel.saveReorder()
}

@Composable
private fun PhoneItemActionSheet(
    item: FavoriteUiModel,
    moveTargets: List<SavedGroupManagementUiModel>,
    viewModel: FavoritesViewModel,
) {
    val removeLabel = if (item.favorite.groupId == null) {
        stringResource(R.string.saved_item_remove_saved)
    } else {
        stringResource(R.string.saved_item_remove_group)
    }
    val actions = buildList {
        moveTargets.forEach { target ->
            add(
                AppSheetAction(
                    label = stringResource(R.string.saved_item_move_to, target.group.name),
                    icon = Icons.Filled.Folder,
                    onClick = { viewModel.moveItemToGroup(item, target.group.id) },
                )
            )
        }
        add(
            AppSheetAction(
                label = removeLabel,
                destructive = true,
                onClick = { viewModel.removeFromSavedContext(item) },
            )
        )
    }
    AppActionSheet(
        title = item.title,
        actions = actions,
        onDismissRequest = viewModel::dismissSavedDialog,
    )
}

@Composable
private fun PhoneFavoritesSheets(
    sheet: PhoneFavoritesSheet?,
    onSheetChange: (PhoneFavoritesSheet?) -> Unit,
    uiState: FavoritesUiState,
    groups: List<SavedGroupManagementUiModel>,
    canReorder: Boolean,
    onReorder: () -> Unit,
    viewModel: FavoritesViewModel,
) {
    if (sheet == null) return
    val close = { onSheetChange(null) }
    fun selectionIcon(selected: Boolean) =
        if (selected) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked

    when (sheet) {
        PhoneFavoritesSheet.Menu -> {
            val sortLabel = sortLabel(uiState.selectedSort)
            val presetLabel = presetLabel(uiState.selectedPreset)
            val scopeLabel = scopeLabel(uiState.selectedProviderScope, uiState.activeProviderName)
            val actions = buildList {
                add(
                    AppSheetAction(
                        label = stringResource(R.string.favorites_sort_title),
                        icon = Icons.Filled.Sort,
                        supportingText = sortLabel,
                        onClick = { onSheetChange(PhoneFavoritesSheet.Sort) },
                    )
                )
                add(
                    AppSheetAction(
                        label = stringResource(R.string.saved_preset_title),
                        icon = Icons.Filled.Tune,
                        supportingText = presetLabel,
                        onClick = { onSheetChange(PhoneFavoritesSheet.Views) },
                    )
                )
                add(
                    AppSheetAction(
                        label = stringResource(R.string.saved_scope_title),
                        icon = Icons.Filled.Tune,
                        supportingText = scopeLabel,
                        onClick = { onSheetChange(PhoneFavoritesSheet.Scope) },
                    )
                )
                if (canReorder) {
                    add(
                        AppSheetAction(
                            label = stringResource(R.string.category_options_reorder),
                            icon = Icons.Filled.SwapVert,
                            onClick = onReorder,
                        )
                    )
                }
                if (groups.isNotEmpty()) {
                    add(
                        AppSheetAction(
                            label = stringResource(R.string.saved_group_manage_title),
                            icon = Icons.Filled.Folder,
                            onClick = { onSheetChange(PhoneFavoritesSheet.Groups) },
                        )
                    )
                }
            }
            AppActionSheet(
                title = stringResource(R.string.library_action_filters_sort),
                actions = actions,
                onDismissRequest = close,
            )
        }

        PhoneFavoritesSheet.Sort -> {
            val actions = SavedLibrarySort.entries.map { sort ->
                AppSheetAction(
                    label = sortLabel(sort),
                    icon = selectionIcon(uiState.selectedSort == sort),
                    supportingText = stringResource(
                        when (sort) {
                            SavedLibrarySort.DEFAULT -> R.string.favorites_sort_default_hint
                            SavedLibrarySort.RECENT -> R.string.favorites_sort_recent_hint
                            SavedLibrarySort.TITLE -> R.string.favorites_sort_title_hint
                        }
                    ),
                    onClick = { viewModel.selectSort(sort) },
                )
            }
            AppActionSheet(
                title = stringResource(R.string.favorites_sort_title),
                actions = actions,
                onDismissRequest = close,
            )
        }

        PhoneFavoritesSheet.Views -> {
            val actions = SavedLibraryPreset.entries.map { preset ->
                AppSheetAction(
                    label = presetLabel(preset),
                    icon = selectionIcon(uiState.selectedPreset == preset),
                    onClick = { viewModel.selectPreset(preset) },
                )
            }
            AppActionSheet(
                title = stringResource(R.string.saved_preset_title),
                actions = actions,
                onDismissRequest = close,
            )
        }

        PhoneFavoritesSheet.Scope -> {
            val actions = SavedLibraryProviderScope.entries.map { scope ->
                AppSheetAction(
                    label = scopeLabel(scope, uiState.activeProviderName),
                    icon = selectionIcon(uiState.selectedProviderScope == scope),
                    supportingText = stringResource(
                        when (scope) {
                            SavedLibraryProviderScope.CURRENT_PROVIDER -> R.string.saved_scope_current_provider_hint
                            SavedLibraryProviderScope.ALL_PROVIDERS -> R.string.saved_scope_all_providers_hint
                        }
                    ),
                    onClick = { viewModel.selectProviderScope(scope) },
                )
            }
            AppActionSheet(
                title = stringResource(R.string.saved_scope_title),
                actions = actions,
                onDismissRequest = close,
            )
        }

        PhoneFavoritesSheet.Groups -> {
            val actions = groups.map { group ->
                AppSheetAction(
                    label = group.group.name,
                    icon = Icons.Filled.Folder,
                    supportingText = if (group.isPromotedOnHome) {
                        pluralStringResource(R.plurals.saved_group_manage_promoted, group.itemCount, group.itemCount)
                    } else {
                        pluralStringResource(R.plurals.vod_chip_items_count, group.itemCount, group.itemCount)
                    },
                    onClick = { viewModel.showGroupOptions(group) },
                )
            }
            AppActionSheet(
                title = stringResource(R.string.saved_group_manage_title),
                actions = actions,
                onDismissRequest = close,
            )
        }
    }
}

@Composable
private fun sortLabel(sort: SavedLibrarySort): String = stringResource(
    when (sort) {
        SavedLibrarySort.DEFAULT -> R.string.favorites_sort_default
        SavedLibrarySort.RECENT -> R.string.favorites_sort_recent
        SavedLibrarySort.TITLE -> R.string.favorites_sort_title_alpha
    }
)

@Composable
private fun presetLabel(preset: SavedLibraryPreset): String = stringResource(
    when (preset) {
        SavedLibraryPreset.ALL_SAVED -> R.string.saved_preset_all_saved
        SavedLibraryPreset.HOME_SHELF -> R.string.saved_preset_home_shelf
        SavedLibraryPreset.WATCH_NEXT -> R.string.saved_preset_watch_next
        SavedLibraryPreset.LIVE_RECALL -> R.string.saved_preset_live_recall
        SavedLibraryPreset.MOVIES -> R.string.search_movies
        SavedLibraryPreset.SERIES -> R.string.search_series
        SavedLibraryPreset.CUSTOM_GROUPS -> R.string.saved_preset_custom_groups
    }
)

@Composable
private fun scopeLabel(scope: SavedLibraryProviderScope, activeProviderName: String?): String = when (scope) {
    SavedLibraryProviderScope.CURRENT_PROVIDER -> activeProviderName ?: stringResource(R.string.saved_scope_current_provider)
    SavedLibraryProviderScope.ALL_PROVIDERS -> stringResource(R.string.saved_scope_all_providers)
}
