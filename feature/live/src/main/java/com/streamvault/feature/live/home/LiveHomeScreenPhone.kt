@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.streamvault.feature.live.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.TvEmptyState
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.core.ui.layout.isWidePhoneLayout
import com.streamvault.domain.util.shortSourceName
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LiveTvChannelMode
import com.streamvault.domain.model.ProviderType
import com.streamvault.feature.live.R
import com.streamvault.feature.live.presentation.home.HomeUiState
import com.streamvault.feature.live.presentation.home.isLiveHomeCategoryLocked
import com.streamvault.feature.live.presentation.home.isLiveHomeChannelLocked
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.feature.live.presentation.time.createLiveTimeFormat

/** Smallest touch target (phone plan, section 3.3). */
internal val LivePhoneTouchTarget = 48.dp
internal val LivePhoneIconSize = 20.dp
internal val LivePhoneSmallIconSize = 16.dp
internal val LivePhoneChipIconSize = 18.dp

private val SourcePillMaxWidth = 280.dp
private val CategoryPaneWidthLandscape = 200.dp
private val CategoryPaneWidthTablet = 280.dp
private val RowHeightPhone = 72.dp
private val RowHeightPhoneDense = 64.dp
private val RowHeightLandscape = 64.dp
private val RowHeightTablet = 80.dp
private val RowHeightTabletDense = 72.dp
private val LogoSizePhone = 48.dp
private val LogoSizeTablet = 64.dp

/** Row, logo and density of the channel list for the current window shape. */
internal class LivePhoneListMetrics(val rowHeight: Dp, val logoSize: Dp, val compact: Boolean)

/**
 * Everything the phone Live TV layouts read and trigger. The screen-local state (PIN dialog, dialogs, reorder tools)
 * stays in `LiveHomeScreen`; the phone layouts reach it through the lambdas, which run the same logic as the TV branch.
 */
internal class LivePhoneModel(
    val uiState: HomeUiState,
    val viewModel: HomeViewModel,
    val nowMs: Long,
    val providerNameById: Map<Long, String>,
    val visibleCategories: List<Category>,
    val heading: String,
    val countLabel: String,
    val isBlockedCategorySearch: Boolean,
    val isCategoryLocked: (Category) -> Boolean,
    val isChannelLocked: (Channel) -> Boolean,
    val timeFormat: java.text.DateFormat,
    private val onLockedCategory: (Category) -> Unit,
    private val onLockedChannel: (Channel) -> Unit,
    private val onPlayChannel: (Channel) -> Unit,
    val onQuickFilters: () -> Unit,
    val onOpenSplit: () -> Unit,
    val onOpenGuide: () -> Unit,
    val onRequestExitReorder: () -> Unit,
    val onOpenMoveTools: () -> Unit,
) {
    val isReorderMode: Boolean get() = uiState.isChannelReorderMode

    /** Same decision as a tap on a category row of the TV sidebar. */
    fun selectCategory(category: Category) {
        if (isReorderMode) return
        if (isCategoryLocked(category)) onLockedCategory(category) else viewModel.selectCategory(category)
    }

    /** Same decision as a tap on a channel row of the TV list when Pro mode is off. */
    fun activateChannel(channel: Channel) {
        if (isReorderMode || uiState.showDialog) return
        if (isChannelLocked(channel)) onLockedChannel(channel) else onPlayChannel(channel)
    }

    /** Long-press on a TV category row: locked categories have no options. */
    fun showCategoryOptions(category: Category) {
        if (isReorderMode || isCategoryLocked(category)) return
        viewModel.showCategoryOptions(category)
    }

    fun showChannelOptions(channel: Channel) {
        if (!isReorderMode) viewModel.onShowDialog(channel)
    }
}

/** Gutter that lines content up on the screen gutter, inside the shell's own content padding. */
@Composable
internal fun livePhoneInnerGutter(): Dp =
    (LocalAppSpacing.current.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)

/** Search, sheet and toolbar state of the browse layouts. */
private class LivePhoneChrome(
    val showSourcePill: Boolean,
    val hasOverflow: Boolean,
    val searchVisible: Boolean,
    val startSearchEditing: Boolean,
    val onOpenSearch: () -> Unit,
    val onCloseSearch: () -> Unit,
    val onOpenSource: () -> Unit,
    val onOpenOverflow: () -> Unit,
    val onOpenCategories: () -> Unit,
)

/**
 * The Live TV browse screen on phones (phone plan, section 7.8), drawn in place of the TV sidebar and list. Upright
 * phones get a toolbar, a category chip row and the channel list; a phone on its side and an upright tablet get a
 * category list beside the channel list. Tap plays; the Pro preview pane is not used.
 */
@Composable
internal fun ColumnScope.LiveHomePhoneContent(
    uiState: HomeUiState,
    viewModel: HomeViewModel,
    nowMs: Long,
    snackbarHostState: SnackbarHostState,
    backEnabled: Boolean,
    providerNameById: Map<Long, String>,
    onLockedCategory: (Category) -> Unit,
    onLockedChannel: (Channel) -> Unit,
    onPlayChannel: (Channel) -> Unit,
    onQuickFilters: () -> Unit,
    onOpenSplit: () -> Unit,
    onOpenGuide: () -> Unit,
    onRequestExitReorder: () -> Unit,
    onOpenMoveTools: () -> Unit,
    onSingleStream: (() -> Unit)? = null,
) {
    val spacing = LocalAppSpacing.current
    val resources = LocalContext.current.resources
    val wide = isWidePhoneLayout()
    val isReorderMode = uiState.isChannelReorderMode

    val isCategoryLocked: (Category) -> Boolean = remember(uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        { category -> isLiveHomeCategoryLocked(category, uiState.parentalControlLevel, uiState.unlockedCategoryIds) }
    }
    val isChannelLocked: (Channel) -> Boolean = remember(
        uiState.parentalControlLevel,
        uiState.unlockedCategoryIds,
        uiState.categories,
        uiState.selectedCategory?.id,
        uiState.selectedCategory?.isAdult,
        uiState.selectedCategory?.isUserProtected
    ) {
        { channel ->
            isLiveHomeChannelLocked(
                channel = channel,
                categories = uiState.categories,
                selectedCategory = uiState.selectedCategory,
                parentalControlLevel = uiState.parentalControlLevel,
                unlockedCategoryIds = uiState.unlockedCategoryIds
            )
        }
    }
    // Same list, in the same order, as the TV sidebar.
    val visibleCategories = remember(uiState.categories, uiState.categorySearchQuery, resources) {
        uiState.categories.filter {
            categoryMatchesSearch(uiState.categorySearchQuery, it.name, it.localizedName(resources))
        }
    }
    val unlockedVisibleCategories = remember(visibleCategories, uiState.parentalControlLevel, uiState.unlockedCategoryIds) {
        visibleCategories.filterNot(isCategoryLocked)
    }
    val displayedCategory = uiState.selectedCategory?.takeIf { !isCategoryLocked(it) }
    val hasBlockedCategorySearch = uiState.categorySearchQuery.isNotBlank() &&
        visibleCategories.isNotEmpty() &&
        unlockedVisibleCategories.isEmpty()
    val heading = displayedCategory?.localizedName() ?: if (hasBlockedCategorySearch) {
        stringResource(R.string.home_locked_short)
    } else {
        stringResource(R.string.home_all_channels)
    }
    val countLabel = pluralStringResource(R.plurals.epg_picker_channels_count, uiState.channelResultCount, uiState.channelResultCount)
    val appTimeFormat = LocalLiveTimeFormat.current
    val timeFormat = remember(appTimeFormat) { appTimeFormat.createLiveTimeFormat() }

    // The TV branch leaves a locked selected category for the first unlocked one; the phone layouts do the same.
    LaunchedEffect(uiState.categories, uiState.selectedCategory?.id, uiState.parentalControlLevel, isReorderMode) {
        if (isReorderMode) return@LaunchedEffect
        val selectedCategory = uiState.selectedCategory ?: return@LaunchedEffect
        if (!isCategoryLocked(selectedCategory)) return@LaunchedEffect
        val fallbackCategory = uiState.categories.firstOrNull { !isCategoryLocked(it) } ?: return@LaunchedEffect
        if (fallbackCategory.id != selectedCategory.id) {
            viewModel.selectCategory(fallbackCategory)
        }
    }
    // Nothing takes focus under touch, but the view model's one-shot request is still answered.
    LaunchedEffect(uiState.shouldAutoFocusFirstChannelOnEntry, uiState.isLoading, isReorderMode) {
        if (!uiState.shouldAutoFocusFirstChannelOnEntry || isReorderMode || uiState.isLoading) return@LaunchedEffect
        viewModel.consumeInitialChannelFocusRequest()
    }

    val model = LivePhoneModel(
        uiState = uiState,
        viewModel = viewModel,
        nowMs = nowMs,
        providerNameById = providerNameById,
        visibleCategories = visibleCategories,
        heading = heading,
        countLabel = countLabel,
        isBlockedCategorySearch = hasBlockedCategorySearch,
        isCategoryLocked = isCategoryLocked,
        isChannelLocked = isChannelLocked,
        timeFormat = timeFormat,
        onLockedCategory = onLockedCategory,
        onLockedChannel = onLockedChannel,
        onPlayChannel = onPlayChannel,
        onQuickFilters = onQuickFilters,
        onOpenSplit = onOpenSplit,
        onOpenGuide = onOpenGuide,
        onRequestExitReorder = onRequestExitReorder,
        onOpenMoveTools = onOpenMoveTools,
    )

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var showCategorySheet by rememberSaveable { mutableStateOf(false) }
    var showSourceSheet by rememberSaveable { mutableStateOf(false) }
    var showOverflowSheet by rememberSaveable { mutableStateOf(false) }

    val searchVisible = !isReorderMode && (searchOpen || uiState.channelSearchQuery.isNotBlank())
    val closeSearch = {
        searchOpen = false
        viewModel.updateChannelSearchQuery("")
    }
    // Back: the category sheet closes itself; then a channel search is cleared; otherwise Back leaves the screen.
    BackHandler(enabled = backEnabled && !isReorderMode && searchVisible && !showCategorySheet) { closeSearch() }

    val showSourcePill = uiState.showLiveSourceSwitcher && uiState.liveSourceOptions.isNotEmpty()
    val showQuickFilters = !isReorderMode && shouldShowQuickFiltersPill(
        uiState.liveTvQuickFilterVisibilityMode,
        uiState.savedCategoryFilters
    )
    val selectedCategory = uiState.selectedCategory

    // Every action the TV header and sidebar header offer that has no button of its own in the toolbar.
    val overflowActions = buildList {
        if (showQuickFilters) {
            add(
                AppSheetAction(
                    label = stringResource(R.string.home_quick_filters_button),
                    icon = Icons.Default.Tune,
                    supportingText = uiState.activeCategoryFilter?.let {
                        stringResource(R.string.home_quick_filters_active, it)
                    },
                    onClick = onQuickFilters,
                )
            )
        }
        if (uiState.multiviewChannelCount > 0) {
            add(
                AppSheetAction(
                    label = stringResource(R.string.live_phone_multi_view),
                    icon = Icons.Default.GridView,
                    supportingText = stringResource(
                        R.string.label_slots_count_dynamic,
                        uiState.multiviewChannelCount.coerceAtMost(uiState.multiviewSlotCapacity),
                        uiState.multiviewSlotCapacity
                    ),
                    onClick = onOpenSplit,
                )
            )
        }
        if (selectedCategory != null && !isCategoryLocked(selectedCategory)) {
            add(
                AppSheetAction(
                    label = stringResource(R.string.live_phone_item_options, selectedCategory.localizedName()),
                    icon = Icons.Default.Settings,
                    onClick = { model.showCategoryOptions(selectedCategory) },
                )
            )
        }
    }

    val chrome = LivePhoneChrome(
        showSourcePill = showSourcePill,
        hasOverflow = overflowActions.isNotEmpty(),
        searchVisible = searchVisible,
        startSearchEditing = searchOpen && uiState.channelSearchQuery.isBlank(),
        onOpenSearch = { searchOpen = true },
        onCloseSearch = closeSearch,
        onOpenSource = { showSourceSheet = true },
        onOpenOverflow = { showOverflowSheet = true },
        onOpenCategories = { showCategorySheet = true },
    )

    val landscape = currentAppLayout() == AppLayout.PhoneLandscape
    val roomy = isRoomyPhoneLayout()
    val denseSetting = uiState.liveTvChannelMode != LiveTvChannelMode.COMFORTABLE
    val metrics = when {
        landscape -> LivePhoneListMetrics(RowHeightLandscape, LogoSizePhone, compact = true)
        roomy -> LivePhoneListMetrics(
            rowHeight = if (denseSetting) RowHeightTabletDense else RowHeightTablet,
            logoSize = LogoSizeTablet,
            compact = denseSetting
        )
        else -> LivePhoneListMetrics(
            rowHeight = if (denseSetting) RowHeightPhoneDense else RowHeightPhone,
            logoSize = LogoSizePhone,
            compact = denseSetting
        )
    }
    val inner = livePhoneInnerGutter()
    val noProvider = uiState.allProviders.isEmpty() && !uiState.isCategoriesLoading
    val loadingCategories = uiState.isCategoriesLoading && uiState.categories.isEmpty()

    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (isReorderMode) {
                LivePhoneReorderBar(model, wide = wide, modifier = Modifier.padding(horizontal = inner))
            }
            when {
                noProvider -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = spacing.lg),
                    contentAlignment = Alignment.Center
                ) {
                    TvEmptyState(
                        title = stringResource(R.string.home_add_first_provider),
                        subtitle = stringResource(R.string.home_add_first_provider_subtitle)
                    )
                }

                loadingCategories -> HomeLoadingPane(
                    message = stringResource(R.string.home_loading_categories),
                    modifier = Modifier.weight(1f)
                )

                wide -> LivePhoneWideBrowse(
                    m = model,
                    chrome = chrome,
                    metrics = metrics,
                    paneWidth = if (landscape) CategoryPaneWidthLandscape else CategoryPaneWidthTablet,
                    inner = inner,
                    modifier = Modifier.weight(1f)
                )

                else -> LivePhoneUprightBrowse(
                    m = model,
                    chrome = chrome,
                    metrics = metrics,
                    inner = inner,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (!isReorderMode) {
            if (showCategorySheet) {
                LivePhoneCategorySheet(
                    m = model,
                    onDismiss = { showCategorySheet = false }
                )
            }
            if (showSourceSheet && showSourcePill) {
                val selectedLabel = stringResource(R.string.label_selected)
                val unavailableLabel = stringResource(R.string.live_source_unavailable_short)
                // Same last row as the TV source switcher.
                val singleStreamAction = onSingleStream?.let {
                    AppSheetAction(
                        label = stringResource(R.string.live_source_single_stream),
                        icon = Icons.Default.Add,
                        onClick = it,
                    )
                }
                AppActionSheet(
                    title = stringResource(R.string.live_phone_sources_title),
                    actions = uiState.liveSourceOptions.map { option ->
                        val isSelected = option.source == uiState.activeLiveSource
                        // Same type label as the TV source switcher; null is a combined source.
                        val typeLabel = stringResource(
                            when (option.providerType) {
                                ProviderType.XTREAM_CODES -> R.string.epg_source_xtream
                                ProviderType.M3U -> if (option.isManagedPlaylist) R.string.live_source_playlist else R.string.epg_source_m3u_playlist
                                ProviderType.STALKER_PORTAL -> R.string.epg_source_stalker
                                ProviderType.JELLYFIN -> R.string.epg_source_jellyfin
                                null -> R.string.epg_source_combined_m3u
                            }
                        )
                        AppSheetAction(
                            label = option.title,
                            icon = if (isSelected) Icons.Default.Check else null,
                            supportingText = listOfNotNull(
                                typeLabel,
                                when {
                                    isSelected -> selectedLabel
                                    !option.isEnabled -> unavailableLabel
                                    else -> null
                                }
                            ).joinToString(" · ").ifBlank { null },
                            onClick = { viewModel.switchLiveSource(option.source) },
                        )
                    } + listOfNotNull(singleStreamAction),
                    onDismissRequest = { showSourceSheet = false },
                )
            }
            if (showOverflowSheet && overflowActions.isNotEmpty()) {
                AppActionSheet(
                    title = stringResource(R.string.epg_options_short),
                    actions = overflowActions,
                    onDismissRequest = { showOverflowSheet = false },
                )
            }
        }

        // Above the bottom bar: the content area already ends there.
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = spacing.md)
        )
    }
}

// -- Upright phone -------------------------------------------------------------------------------------------------

@Composable
private fun LivePhoneUprightBrowse(
    m: LivePhoneModel,
    chrome: LivePhoneChrome,
    metrics: LivePhoneListMetrics,
    inner: Dp,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Column(modifier = modifier.fillMaxWidth()) {
        // Outermost choice first: the source, then its categories, then the open category with the list's actions.
        if (chrome.showSourcePill && !chrome.searchVisible) {
            LivePhoneSourcePill(
                title = livePhoneSourceTitle(m.uiState),
                onClick = chrome.onOpenSource,
                modifier = Modifier.padding(horizontal = inner).padding(bottom = spacing.xs)
            )
        } else if (!chrome.searchVisible) {
            LivePhoneSourceName(m.uiState, Modifier.padding(horizontal = inner).padding(bottom = spacing.xs))
        }
        LivePhoneCategoryChips(
            m = m,
            onOpenAll = chrome.onOpenCategories,
            modifier = Modifier.fillMaxWidth()
        )
        LivePhoneToolbar(
            m = m,
            chrome = chrome,
            inlineHeading = stringResource(R.string.label_colon_value_format, m.heading, m.countLabel),
            modifier = Modifier.padding(horizontal = inner).padding(top = spacing.xxs)
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(top = spacing.xxs)) {
            LivePhoneChannelContent(m = m, metrics = metrics, gutter = inner)
        }
    }
}

// -- Phone on its side and tablet upright -------------------------------------------------------------------------

@Composable
private fun LivePhoneWideBrowse(
    m: LivePhoneModel,
    chrome: LivePhoneChrome,
    metrics: LivePhoneListMetrics,
    paneWidth: Dp,
    inner: Dp,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = inner),
        horizontalArrangement = Arrangement.spacedBy(spacing.md)
    ) {
        // Reordering works on the open category only, so the list is hidden while it runs.
        if (!m.isReorderMode) {
            Column(
                modifier = Modifier
                    .width(paneWidth)
                    .fillMaxHeight()
                    .clip(BrowseShapes.Panel)
                    .background(BrowseColors.Surface)
            ) {
                if (chrome.showSourcePill) {
                    LivePhoneSourcePill(
                        title = livePhoneSourceTitle(m.uiState),
                        onClick = chrome.onOpenSource,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = spacing.xs, end = spacing.xs, top = spacing.xs)
                    )
                }
                LivePhoneCategoryPicker(
                    m = m,
                    onSelected = { m.selectCategory(it) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            if (!m.isReorderMode) {
                LivePhoneToolbar(
                    m = m,
                    chrome = chrome,
                    inlineHeading = stringResource(R.string.label_colon_value_format, m.heading, m.countLabel),
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LivePhoneChannelContent(m = m, metrics = metrics, gutter = 0.dp)
            }
        }
    }
}

// -- Toolbar -------------------------------------------------------------------------------------------------------

@Composable
private fun livePhoneSourceTitle(uiState: HomeUiState): String =
    uiState.liveSourceOptions.firstOrNull { it.source == uiState.activeLiveSource }?.title
        ?: stringResource(R.string.playlist_no_provider)

/**
 * The controls the plan puts in the top bar, as a compact row of the content: the source dropdown, a channel search,
 * the Guide shortcut and an overflow button. [inlineHeading] puts the category name on the line instead of the
 * source dropdown (the wide layouts keep the dropdown above the category list).
 */
@Composable
private fun LivePhoneToolbar(
    m: LivePhoneModel,
    chrome: LivePhoneChrome,
    inlineHeading: String?,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    if (chrome.searchVisible) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LivePhoneSearchField(
                query = m.uiState.channelSearchQuery,
                onQueryChange = m.viewModel::updateChannelSearchQuery,
                startEditing = chrome.startSearchEditing,
                modifier = Modifier.weight(1f)
            )
            TvIconButton(
                onClick = chrome.onCloseSearch,
                modifier = Modifier.size(LivePhoneTouchTarget)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.epg_clear_search),
                    modifier = Modifier.size(LivePhoneIconSize)
                )
            }
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = LivePhoneTouchTarget),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (inlineHeading != null) {
            Text(
                text = inlineHeading,
                style = MaterialTheme.typography.titleMedium,
                color = BrowseColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() }
            )
        } else {
            if (chrome.showSourcePill) {
                LivePhoneSourcePill(
                    title = livePhoneSourceTitle(m.uiState),
                    onClick = chrome.onOpenSource,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            Spacer(modifier = Modifier.weight(1f))
        }
        TvIconButton(onClick = chrome.onOpenSearch, modifier = Modifier.size(LivePhoneTouchTarget)) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = stringResource(R.string.home_search_channels),
                modifier = Modifier.size(LivePhoneIconSize)
            )
        }
        TvIconButton(onClick = m.onOpenGuide, modifier = Modifier.size(LivePhoneTouchTarget)) {
            Icon(
                imageVector = Icons.Default.CalendarToday,
                contentDescription = stringResource(R.string.nav_epg),
                modifier = Modifier.size(LivePhoneIconSize)
            )
        }
        if (chrome.hasOverflow) {
            TvIconButton(onClick = chrome.onOpenOverflow, modifier = Modifier.size(LivePhoneTouchTarget)) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(com.streamvault.core.ui.R.string.navigation_more),
                    modifier = Modifier.size(LivePhoneIconSize)
                )
            }
        }
    }
}

@Composable
private fun LivePhoneSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    startEditing: Boolean,
    modifier: Modifier = Modifier,
) {
    // Decided once when the field appears, so typing and clearing do not reopen the keyboard.
    val activateOnEntry = remember { startEditing }
    SearchInput(
        value = query,
        onValueChange = onQueryChange,
        placeholder = stringResource(R.string.home_search_channels),
        modifier = modifier,
        activateOnEntry = activateOnEntry
    )
}

/** Names the active source when the pill that would show it is switched off. */
@Composable
private fun LivePhoneSourceName(uiState: HomeUiState, modifier: Modifier = Modifier) {
    val name = uiState.visibleLiveSourceName ?: return
    Text(
        text = shortSourceName(name),
        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
        color = BrowseColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/** Dropdown pill showing the active source; it opens the source sheet. */
@Composable
private fun LivePhoneSourcePill(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = LivePhoneTouchTarget)
            .widthIn(max = SourcePillMaxWidth),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = secondarySurfaceColors(),
        border = selectableFocusBorder(CircleShape),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = LivePhoneTouchTarget)
                .padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(LivePhoneChipIconSize)
            )
        }
    }
}
