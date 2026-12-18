package com.streamvault.feature.stremio.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.FocusSafeLazyVerticalGrid
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.stremio.StremioMetaPreview
import com.streamvault.feature.stremio.R

// Smallest poster cell per artwork shape and the fewest columns: three posters across on a 360dp to 411dp phone.
private val PosterMinCell = 104.dp
private val SquareMinCell = 140.dp
private val LandscapeMinCell = 160.dp
private const val PosterMinColumns = 3
private const val WideShapeMinColumns = 2

/** Height of the centred loading, locked and empty states inside the scrolling grid. */
private val StateMinHeight = 240.dp
private val LockIconSize = 28.dp

/** Message for the empty catalog list, shared by the empty-state gate of the browse screen. */
internal fun stremioBrowseEmptyMessage(reason: StremioBrowseEmptyReason?): Int = when (reason) {
    StremioBrowseEmptyReason.NO_INSTALLED_ADDONS -> R.string.stremio_browse_no_installed_addons
    StremioBrowseEmptyReason.NO_ENABLED_ADDONS -> R.string.stremio_browse_no_enabled_addons
    StremioBrowseEmptyReason.NO_ENABLED_CATALOGS -> R.string.stremio_browse_no_enabled_catalogs
    null -> R.string.stremio_browse_empty
}

@Composable
private fun SelectionNoticePhone(notice: StremioCatalogSelectionNotice?) {
    val message = when (notice) {
        StremioCatalogSelectionNotice.ADDON_UNAVAILABLE -> R.string.stremio_selected_addon_unavailable
        StremioCatalogSelectionNotice.CATALOG_UNAVAILABLE -> R.string.stremio_selected_catalog_unavailable
        null -> null
    }
    message?.let { StremioPhoneMessage(stringResource(it)) }
}

/** Empty catalog list on a phone (no installed add-ons, none enabled, none with catalogs). Centred. */
@Composable
internal fun StremioCatalogEmptyPhone(
    notice: StremioCatalogSelectionNotice?,
    messageRes: Int,
    onOpenLibrary: (() -> Unit)?,
    onManageAddons: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StremioPhoneCenteredState(modifier.padding(horizontal = stremioPhoneInnerGutter())) {
        SelectionNoticePhone(notice)
        StremioPhoneStateText(stringResource(messageRes))
        if (onOpenLibrary != null) {
            StremioPhoneSecondaryButton(
                label = stringResource(R.string.stremio_library),
                onClick = onOpenLibrary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        StremioPhoneSecondaryButton(
            label = stringResource(R.string.stremio_manage_addons),
            onClick = onManageAddons,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * The catalog browser on a phone. One scrolling grid carries everything: the header, the search field, the catalog
 * and filter chips, the messages and then the posters, so a phone on its side keeps most of its height for artwork.
 * Every action of the television layout is here: Library, Guide, Continue watching, Refresh, search, genre and
 * extra filters, catalog selection, Retry, Load more and opening a title.
 */
@Composable
internal fun StremioCatalogBrowsePhone(
    state: StremioCatalogBrowseState,
    selected: StremioCatalogRowState,
    gridState: LazyGridState,
    onManageAddons: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenGuide: () -> Unit,
    onContinueWatching: (() -> Unit)?,
    onRefresh: () -> Unit,
    onSearch: (String) -> Unit,
    onOpenGenrePicker: () -> Unit,
    onEditExtra: (String) -> Unit,
    onSelectRow: (StremioCatalogRowState) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenItem: (StremioMetaPreview) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val inner = stremioPhoneInnerGutter()
    val shellGutter = LocalPhoneContentGutter.current
    val locked = selected.isLocked || selected.selectedGenreLocked
    var moreOpen by remember { mutableStateOf(false) }
    var searchDraft by remember(selected.key, selected.search) { mutableStateOf(selected.search) }
    val multiAddon = state.rows.map { it.key.addonId }.distinct().size > 1

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gap = spacing.cardGap
        val available = (maxWidth - inner * 2).coerceAtLeast(0.dp)
        val hasLandscape = selected.metas.any { it.posterShape == "landscape" }
        val hasSquare = selected.metas.any { it.posterShape == "square" }
        val minCell = when {
            hasLandscape -> LandscapeMinCell
            hasSquare -> SquareMinCell
            else -> PosterMinCell
        }
        val minColumns = if (hasLandscape || hasSquare) WideShapeMinColumns else PosterMinColumns
        val columns = maxOf(minColumns, ((available + gap) / (minCell + gap)).toInt())
        val fullSpan: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan =
            { GridItemSpan(maxLineSpan) }

        FocusSafeLazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            item(key = "header", span = fullSpan) {
                StremioPhoneBackBar(
                    backDescription = stringResource(R.string.stremio_manage_addons),
                    onBack = onManageAddons,
                    title = stringResource(R.string.stremio_browse),
                    subtitle = selected.addonName,
                ) {
                    StremioPhoneIconButton(
                        icon = Icons.Filled.VideoLibrary,
                        contentDescription = stringResource(R.string.stremio_library),
                        onClick = onOpenLibrary,
                    )
                    StremioPhoneIconButton(
                        icon = Icons.Filled.Schedule,
                        contentDescription = stringResource(R.string.stremio_guide),
                        onClick = onOpenGuide,
                    )
                    StremioPhoneIconButton(
                        icon = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.stremio_more_actions),
                        onClick = { moreOpen = true },
                    )
                }
            }

            if (selected.supportsSearch) {
                item(key = "search", span = fullSpan) {
                    SearchInput(
                        value = searchDraft,
                        onValueChange = {
                            searchDraft = it
                            // Clearing the field with its own button also clears the catalog search.
                            if (it.isEmpty() && selected.search.isNotEmpty()) onSearch("")
                        },
                        placeholder = stringResource(R.string.stremio_search_catalog),
                        onSearch = { onSearch(searchDraft) },
                        enabled = !locked,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            item(key = "catalogs", span = fullSpan) {
                FocusSafeLazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    edgeGutterStart = shellGutter + inner,
                    edgeGutterEnd = shellGutter + inner,
                    fadeWidth = 0.dp,
                ) {
                    items(state.rows, key = { "${it.key.addonId}:${it.key.catalogKey}" }) { row ->
                        StremioPhoneChip(
                            label = catalogLabel(row, multiAddon),
                            selected = row.key == selected.key,
                            onClick = { onSelectRow(row) },
                            enabled = row.blockedReason == null,
                            locked = row.isLocked,
                        )
                    }
                }
            }

            if (selected.supportsGenre || selected.customExtras.isNotEmpty()) {
                item(key = "filters", span = fullSpan) {
                    FocusSafeLazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        edgeGutterStart = shellGutter + inner,
                        edgeGutterEnd = shellGutter + inner,
                        fadeWidth = 0.dp,
                    ) {
                        if (selected.supportsGenre) {
                            item(key = "genre") {
                                StremioPhoneChip(
                                    label = selected.genre.ifBlank { stringResource(R.string.stremio_all_genres) },
                                    selected = selected.genre.isNotBlank(),
                                    onClick = onOpenGenrePicker,
                                    enabled = !selected.isLocked,
                                    locked = selected.selectedGenreLocked,
                                    leadingIcon = Icons.Filled.ArrowDropDown,
                                )
                            }
                        }
                        items(selected.customExtras, key = { "extra:${it.name}" }) { extra ->
                            val value = selected.extraValues[extra.name].orEmpty().joinToString(", ")
                            StremioPhoneChip(
                                label = listOf(extra.name, value).filter(String::isNotBlank).joinToString(": "),
                                selected = value.isNotBlank(),
                                onClick = { onEditExtra(extra.name) },
                                enabled = !locked,
                                leadingIcon = Icons.Filled.ArrowDropDown,
                            )
                        }
                    }
                }
            }

            state.selectionNotice?.let { notice ->
                item(key = "notice", span = fullSpan) { SelectionNoticePhone(notice) }
            }
            selected.blockedReason?.let { reason ->
                item(key = "blocked", span = fullSpan) { StremioPhoneMessage(reason, error = true) }
            }
            selected.waitingForInput?.let { waitingText ->
                item(key = "waiting", span = fullSpan) {
                    val waiting = when {
                        selected.searchRequired && selected.search.isBlank() -> stringResource(R.string.stremio_catalog_waiting_search)
                        selected.genreRequired && selected.genre.isBlank() -> stringResource(R.string.stremio_catalog_waiting_genre)
                        else -> waitingText
                    }
                    StremioPhoneMessage(waiting)
                }
            }
            selected.error?.let { error ->
                item(key = "error", span = fullSpan) {
                    StremioPhoneErrorRow(
                        message = error,
                        actionLabel = stringResource(R.string.stremio_retry),
                        onAction = onRetry,
                    )
                }
            }
            val showingPreviousResults = selected.metas.isNotEmpty() &&
                (selected.loadedSearch != selected.search.trim() || selected.loadedGenre != selected.genre.trim() ||
                    selected.loadedExtraValues != selected.extraValues)
            if (showingPreviousResults) {
                item(key = "previous", span = fullSpan) {
                    StremioPhoneMessage(
                        stringResource(
                            if (selected.loading) R.string.stremio_catalog_updating_previous_results
                            else R.string.stremio_catalog_previous_results_label
                        )
                    )
                }
            } else if (selected.loading && selected.metas.isNotEmpty()) {
                item(key = "refreshing", span = fullSpan) {
                    StremioPhoneMessage(stringResource(R.string.stremio_catalog_refreshing_previous_results))
                }
            }

            when {
                locked -> item(key = "locked", span = fullSpan) {
                    Box(Modifier.fillMaxWidth().heightIn(min = StateMinHeight), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(spacing.xs),
                        ) {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = stringResource(R.string.a11y_locked),
                                tint = BrowseColors.TextSecondary,
                                modifier = Modifier.size(LockIconSize),
                            )
                            Text(
                                stringResource(R.string.a11y_locked),
                                style = MaterialTheme.typography.bodyLarge,
                                color = BrowseColors.TextSecondary,
                            )
                        }
                    }
                }
                selected.loading && selected.metas.isEmpty() -> item(key = "loading", span = fullSpan) {
                    Box(Modifier.fillMaxWidth().heightIn(min = StateMinHeight), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BrowseColors.Brand)
                    }
                }
                selected.metas.isEmpty() -> item(key = "empty", span = fullSpan) {
                    Box(Modifier.fillMaxWidth().heightIn(min = StateMinHeight), contentAlignment = Alignment.Center) {
                        if (selected.blockedReason == null && selected.waitingForInput == null && selected.error == null) {
                            StremioPhoneStateText(stringResource(R.string.stremio_empty_catalog))
                        }
                    }
                }
                else -> {
                    items(selected.metas, key = { "${it.type.typeName}:${it.id}" }) { meta ->
                        StremioPhonePosterCard(meta = meta, onClick = { onOpenItem(meta) })
                    }
                    if ((selected.canLoadMore || selected.loadingMore) && selected.failedPageSkip == null) {
                        item(key = "load-more", span = fullSpan) {
                            StremioPhonePrimaryButton(
                                label = stringResource(R.string.stremio_load_more),
                                onClick = onLoadMore,
                                enabled = !selected.loadingMore && !selected.loading,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }

    if (moreOpen) {
        val actions = buildList {
            onContinueWatching?.let { open ->
                add(
                    AppSheetAction(
                        label = stringResource(R.string.stremio_continue_watching),
                        icon = Icons.Filled.History,
                        onClick = open,
                    )
                )
            }
            add(
                AppSheetAction(
                    label = stringResource(R.string.stremio_refresh),
                    icon = Icons.Filled.Refresh,
                    enabled = !selected.loading && !locked,
                    onClick = onRefresh,
                )
            )
        }
        AppActionSheet(
            title = stringResource(R.string.stremio_browse_title),
            actions = actions,
            onDismissRequest = { moreOpen = false },
        )
    }
}

/** A poster with its title (two lines at most) and year under it, on the theme surface. */
@Composable
private fun StremioPhonePosterCard(meta: StremioMetaPreview, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    val label = remember(meta.name) { stremioTitleLabel(meta.name) }
    val description = stringResource(R.string.stremio_catalog_item_a11y, meta.name, meta.releaseInfo.orEmpty())
    val year = meta.releaseInfo?.takeIf(String::isNotBlank) ?: label.year
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Artwork),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = BrowseColors.TextPrimary,
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(
                        when (meta.posterShape) {
                            "square" -> 1f
                            "landscape" -> 16f / 9f
                            else -> 2f / 3f
                        }
                    )
                    .clip(BrowseShapes.Artwork)
                    .background(BrowseColors.SurfaceEmphasis),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    meta.name.take(1).uppercase(),
                    color = BrowseColors.BrandStrong,
                    style = MaterialTheme.typography.displaySmall,
                )
                AsyncImage(
                    model = meta.poster,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Text(
                label.title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
                color = BrowseColors.TextPrimary,
            )
            if (year != null) {
                Text(
                    year,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                )
            }
        }
    }
}
