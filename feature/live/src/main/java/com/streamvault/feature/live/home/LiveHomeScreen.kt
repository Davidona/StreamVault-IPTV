package com.streamvault.feature.live.home

import androidx.compose.ui.res.pluralStringResource
import com.streamvault.core.ui.layout.isPortraitLayout
import com.streamvault.core.ui.layout.currentAppLayout

import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.browsePanel
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.*
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TextButton
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.streamvault.feature.live.presentation.components.LiveChannelProgressTicker
import com.streamvault.feature.live.home.HomeViewModel
import com.streamvault.feature.live.home.CategoryItem
import com.streamvault.feature.live.home.HomeLoadingPane
import com.streamvault.feature.live.home.HomePreviewHost
import com.streamvault.feature.live.home.LiveChannelResultsHeader
import com.streamvault.feature.live.home.LiveCategorySidebarHeader
import com.streamvault.feature.live.home.LiveCategoryListHost
import com.streamvault.feature.live.home.LiveChannelContentHost
import com.streamvault.feature.live.home.LiveChannelListHost
import com.streamvault.feature.live.home.LiveHiddenCategoriesDialog
import com.streamvault.feature.live.home.LiveHiddenChannelsDialog
import com.streamvault.feature.live.home.LiveHomeDialogsHost
import com.streamvault.feature.live.presentation.components.LiveChannelRowSurface
import com.streamvault.core.ui.components.TvEmptyState
import com.streamvault.feature.live.presentation.components.LiveReorderTopBar
import com.streamvault.feature.live.presentation.home.liveHomeLayoutMetrics
import com.streamvault.feature.live.presentation.home.isLiveHomeCategoryLocked
import com.streamvault.feature.live.presentation.home.isLiveHomeChannelLocked
import com.streamvault.feature.live.presentation.home.shouldCollapseLiveCategorySidebar
import com.streamvault.core.ui.design.FocusRestoreHost
import com.streamvault.core.ui.design.enterOnItem
import com.streamvault.core.ui.design.requestFocusSafely
import androidx.activity.compose.BackHandler
import com.streamvault.core.ui.design.browse.*
import com.streamvault.domain.model.ActiveLiveSource
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.LegacyProvider as Provider
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.live.R
import com.streamvault.domain.model.LiveTvChannelMode
import com.streamvault.feature.live.navigation.LiveRoutePatterns
import com.streamvault.feature.live.api.LiveMultiViewPlannerContent
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.domain.model.RemoteShortcutProfile
import com.streamvault.feature.live.presentation.remote.LiveBrowseRemoteShortcutHandler
import com.streamvault.feature.live.presentation.remote.dispatchLiveBrowseRemoteShortcut
import com.streamvault.feature.live.presentation.remote.remoteColorButtonForKeyCode
import com.streamvault.feature.live.api.LiveHomeScaffoldContent
import com.streamvault.feature.live.api.LiveAddToGroupContent
import com.streamvault.feature.live.phone.PhoneOrderingDialog

internal enum class FocusRestoreTarget {
    CATEGORY,
    CHANNEL,
    QUICK_FILTERS_PILL
}

/** Where focus goes when the screen is free again. The Quick filters pill wins while it is the opener and still shown. */
internal fun resolveFocusRestoreTarget(
    preferred: FocusRestoreTarget,
    canRestoreChannel: Boolean,
    canRestoreCategory: Boolean,
    canRestoreQuickFiltersPill: Boolean,
    isCategorySidebarHidden: Boolean,
    hasChannels: Boolean,
    hasCategories: Boolean
): FocusRestoreTarget? = when {
    preferred == FocusRestoreTarget.QUICK_FILTERS_PILL && canRestoreQuickFiltersPill -> FocusRestoreTarget.QUICK_FILTERS_PILL
    isCategorySidebarHidden && canRestoreChannel -> FocusRestoreTarget.CHANNEL
    isCategorySidebarHidden -> null
    preferred == FocusRestoreTarget.CATEGORY && canRestoreCategory -> FocusRestoreTarget.CATEGORY
    canRestoreChannel -> FocusRestoreTarget.CHANNEL
    canRestoreCategory -> FocusRestoreTarget.CATEGORY
    hasChannels -> FocusRestoreTarget.CHANNEL
    hasCategories -> FocusRestoreTarget.CATEGORY
    else -> null
}

/**
 * The category row a focus restore goes to. Until something on this screen has held focus it is the selected
 * category, the row Live TV opens on. Without this rule the first restore had nothing to go by and took the channel
 * list or the rail depending on whether the channels had loaded by then.
 */
internal fun categoryRestoreId(
    lastFocusedCategoryId: Long?,
    lastFocusedChannelId: Long?,
    selectedCategoryId: Long?
): Long? = lastFocusedCategoryId ?: selectedCategoryId.takeIf { lastFocusedChannelId == null }

internal enum class EntryChannelFocus {
    WAIT,
    FOCUS_FIRST_CHANNEL,
    NO_CHANNEL
}

/**
 * What the view model's request to open on the first channel (saved default category) does now. The end of loading
 * and the channel list reach the state in separate updates, so "loaded, channels reported, none published" is still
 * waiting: settling the request there would drop it and leave focus on the category.
 */
internal fun resolveEntryChannelFocus(
    isLoading: Boolean,
    hasChannels: Boolean,
    publishedChannelCount: Int
): EntryChannelFocus = when {
    isLoading -> EntryChannelFocus.WAIT
    publishedChannelCount > 0 -> EntryChannelFocus.FOCUS_FIRST_CHANNEL
    hasChannels -> EntryChannelFocus.WAIT
    else -> EntryChannelFocus.NO_CHANNEL
}

private sealed interface FocusedRemoteShortcutTarget {
    // Ids only: the object is looked up when a button is pressed, so a second press sees the change of the first.
    data class CategoryTarget(val categoryId: Long) : FocusedRemoteShortcutTarget
    data class ChannelTarget(val channelId: Long) : FocusedRemoteShortcutTarget
}

// ׳’ג€ג‚¬׳’ג€ג‚¬ Screen ׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬




// ׳’ג€ג‚¬׳’ג€ג‚¬ Screen ׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬׳’ג€ג‚¬

@Composable
fun LiveHomeScreen(
    onChannelClick: (Channel, Category?, Provider?, Long?, Long?) -> Unit,
    onNavigate: (String) -> Unit,
    onOpenMultiView: () -> Unit,
    scaffold: LiveHomeScaffoldContent,
    multiViewPlanner: LiveMultiViewPlannerContent,
    addToGroupContent: LiveAddToGroupContent,
    isChannelQueuedForMultiView: (Long) -> Boolean,
    currentRoute: String,
    initialCategoryId: Long? = null,
    /** The Single stream dialog, supplied by the app; null hides the entry point. */
    singleStreamContent: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val remoteShortcutPreferences by viewModel.remoteShortcutPreferences.collectAsStateWithLifecycle()
    val nowMs by LiveChannelProgressTicker.nowMs.collectAsStateWithLifecycle()
    val providerNameById = remember(uiState.allProviders) {
        uiState.allProviders.associateBy({ it.id }, { it.name })
    }
    val resolveProviderForChannel: (Channel) -> Provider? = remember(uiState.allProviders, uiState.provider) {
        { channel -> uiState.allProviders.firstOrNull { it.id == channel.providerId } ?: uiState.provider }
    }
    val shouldShowLiveSourceSwitcher = uiState.showLiveSourceSwitcher && uiState.liveSourceOptions.isNotEmpty()
    var showSingleStreamDialog by rememberSaveable { mutableStateOf(false) }
    if (showSingleStreamDialog && singleStreamContent != null) {
        singleStreamContent { showSingleStreamDialog = false }
    }
    val isReorderMode = uiState.isChannelReorderMode
    val portrait = isPortraitLayout()
    val isPhone = currentAppLayout().isPhone
    val isProMode = uiState.liveTvChannelMode == LiveTvChannelMode.PRO && !portrait
    val isDenseMode = uiState.liveTvChannelMode != LiveTvChannelMode.COMFORTABLE
    val isTelevisionDevice = rememberIsTelevisionDevice()
    val layoutMetrics = liveHomeLayoutMetrics(
        screenWidthDp = LocalConfiguration.current.screenWidthDp,
        isTelevisionDevice = isTelevisionDevice,
        channelMode = uiState.liveTvChannelMode
    )
    val sidebarWidth = layoutMetrics.sidebarWidth
    val channelRowHeight = layoutMetrics.channelRowHeight
    val channelListSpacing = layoutMetrics.channelListSpacing
    val snackbarHostState = remember { SnackbarHostState() }

    // Split screen state
    val hasSplitChannels = uiState.multiviewChannelCount > 0
    var showSplitManagerDialog by rememberSaveable { mutableStateOf(false) }
    var pendingSplitPlannerChannel by remember { mutableStateOf<Channel?>(null) }
    var showAddQuickFilterDialog by rememberSaveable { mutableStateOf(false) }
    var showQuickFiltersDialog by rememberSaveable { mutableStateOf(false) }
    var showHiddenCategoriesDialog by rememberSaveable { mutableStateOf(false) }
    var showHiddenChannelsDialog by rememberSaveable { mutableStateOf(false) }
    var showChannelMoveDialog by remember { mutableStateOf(false) }
    var showDiscardOrder by remember { mutableStateOf(false) }
    val requestExitReorder = {
        if (!uiState.isSavingChannelOrder) {
            if (viewModel.hasChannelOrderChanges()) showDiscardOrder = true else viewModel.exitChannelReorderMode()
        }
    }
    var providerCategoryToReorder by remember { mutableStateOf<Pair<Long, Category>?>(null) }
    var providerToReorderCategories by remember { mutableStateOf<Long?>(null) }
    var combinedProfileToReorderCategories by remember { mutableStateOf<Long?>(null) }
    var phoneOrderLaunch by remember { mutableStateOf<Pair<Long, Long?>?>(null) }
    LaunchedEffect(isReorderMode) { if (!isReorderMode) { showChannelMoveDialog = false; showDiscardOrder = false } }
    val landscapeSidebarHidden = rememberSaveable { mutableStateOf(false) }
    val portraitSidebarHidden = rememberSaveable { mutableStateOf(true) }
    var isCategorySidebarHidden by if (portrait) portraitSidebarHidden else landscapeSidebarHidden
    var sidebarRevealNonce by remember { mutableStateOf(0) }
    var pendingCategoryContentJumpCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }

    // Parental Control State
    var showPinDialog by rememberSaveable { mutableStateOf(false) }
    var pinError by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingUnlockCategory by remember { mutableStateOf<Category?>(null) }
    var pendingUnlockChannel by remember { mutableStateOf<Channel?>(null) }
    var pendingUnlockSplitChannel by remember { mutableStateOf<Channel?>(null) }
    var pendingLockToggleCategory by remember { mutableStateOf<Category?>(null) }
    val scope = rememberCoroutineScope()

    fun revealCategorySidebar() {
        isCategorySidebarHidden = false
        pendingCategoryContentJumpCategoryId = null
        sidebarRevealNonce++
    }

    LaunchedEffect(initialCategoryId) {
        viewModel.setPreferredInitialCategory(initialCategoryId)
    }

    LaunchedEffect(uiState.userMessage) {
        uiState.userMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.userMessageShown()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.clearPreview()
        viewModel.setEpgScreenActive(false)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.setEpgScreenActive(true)
    }

    DisposableEffect(viewModel) {
        onDispose {
            viewModel.clearPreview()
        }
    }

    LaunchedEffect(isProMode) {
        if (!isProMode) {
            viewModel.clearPreview()
        }
    }

        val hasOverlay = showPinDialog || showSplitManagerDialog || pendingSplitPlannerChannel != null ||
        showAddQuickFilterDialog || showQuickFiltersDialog || showHiddenCategoriesDialog || showHiddenChannelsDialog ||
        phoneOrderLaunch != null || uiState.showDialog || uiState.showDeleteGroupDialog ||
        uiState.showRenameGroupDialog || uiState.selectedCategoryForOptions != null ||
        isReorderMode

    val orderEditorOpen = providerToReorderCategories != null || combinedProfileToReorderCategories != null ||
        providerCategoryToReorder != null
    BackHandler(enabled = hasOverlay && !orderEditorOpen) {
        when {
            phoneOrderLaunch != null -> phoneOrderLaunch = null
            showAddQuickFilterDialog -> showAddQuickFilterDialog = false
            showQuickFiltersDialog -> showQuickFiltersDialog = false
            showHiddenCategoriesDialog -> showHiddenCategoriesDialog = false
            showHiddenChannelsDialog -> showHiddenChannelsDialog = false
            showPinDialog -> {
                showPinDialog = false
                pinError = null
                pendingUnlockCategory = null
                pendingUnlockChannel = null
                pendingUnlockSplitChannel = null
                pendingLockToggleCategory = null
            }
            pendingSplitPlannerChannel != null -> pendingSplitPlannerChannel = null
            uiState.showDeleteGroupDialog -> viewModel.cancelDeleteGroup()
            uiState.showRenameGroupDialog -> viewModel.cancelRenameGroup()
            uiState.selectedCategoryForOptions != null -> viewModel.dismissCategoryOptions()
            uiState.showDialog -> viewModel.onDismissDialog()
            showSplitManagerDialog -> showSplitManagerDialog = false
            isReorderMode -> requestExitReorder()
        }
    }

    BackHandler(enabled = !portrait && isCategorySidebarHidden && !hasOverlay && !orderEditorOpen) {
        revealCategorySidebar()
    }

    BackHandler(enabled = portrait && !isCategorySidebarHidden && !hasOverlay && !orderEditorOpen) {
        isCategorySidebarHidden = true
    }

    LaunchedEffect(uiState.liveTvAutoHideCategories, portrait) {
        if (!portrait && !uiState.liveTvAutoHideCategories && isCategorySidebarHidden) {
            revealCategorySidebar()
        }
    }

    fun requestSplitScreen(channel: Channel) {
        if (viewModel.admitToSplitScreen(channel)) {
            pendingSplitPlannerChannel = channel
        } else {
            viewModel.onDismissDialog()
            pendingUnlockSplitChannel = channel
            showPinDialog = true
        }
    }

    val hiddenChannelsLiveTv by viewModel.hiddenChannelsLiveTv.collectAsStateWithLifecycle()

    LiveHomeDialogsHost(
        uiState = uiState,
        hiddenChannelCount = hiddenChannelsLiveTv.size,
        onShowHiddenChannels = { showHiddenChannelsDialog = true },
        viewModel = viewModel,
        showPinDialog = showPinDialog,
        pinError = pinError,
        pendingUnlockCategory = pendingUnlockCategory,
        pendingUnlockChannel = pendingUnlockChannel,
        pendingUnlockSplitChannel = pendingUnlockSplitChannel,
        pendingLockToggleCategory = pendingLockToggleCategory,
        showAddQuickFilterDialog = showAddQuickFilterDialog,
        showSplitManagerDialog = showSplitManagerDialog,
        pendingSplitPlannerChannel = pendingSplitPlannerChannel,
        onShowPinDialogChange = { showPinDialog = it },
        onPinErrorChange = { pinError = it },
        onPendingUnlockCategoryChange = { pendingUnlockCategory = it },
        onPendingUnlockChannelChange = { pendingUnlockChannel = it },
        onPendingUnlockSplitChannelChange = { pendingUnlockSplitChannel = it },
        onRequestSplitScreen = { requestSplitScreen(it) },
        onPendingLockToggleCategoryChange = { pendingLockToggleCategory = it },
        onShowAddQuickFilterDialogChange = { showAddQuickFilterDialog = it },
        onShowSplitManagerDialogChange = { showSplitManagerDialog = it },
        onPendingSplitPlannerChannelChange = { pendingSplitPlannerChannel = it },
        onChannelClick = onChannelClick,
        onOpenMultiView = onOpenMultiView,
        multiViewPlanner = multiViewPlanner,
        addToGroupContent = addToGroupContent,
        isChannelQueuedForMultiView = isChannelQueuedForMultiView,
        resolveProviderForChannel = resolveProviderForChannel,
        scope = scope,
        onReorderProviderCategory = { category -> uiState.provider?.id?.let { providerCategoryToReorder = it to category } },
        onReorderCategories = {
            if (uiState.isCombinedLiveSource) {
                combinedProfileToReorderCategories = (uiState.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId
            } else {
                providerToReorderCategories = uiState.provider?.id
            }
        },
        onManageOnPhone = { category ->
            uiState.provider?.id?.takeIf { !uiState.isCombinedLiveSource }?.let { providerId ->
                phoneOrderLaunch = providerId to category.id
            }
        }
    )

    LaunchedEffect(uiState.hiddenLiveCategories.isEmpty()) {
        if (showHiddenCategoriesDialog && uiState.hiddenLiveCategories.isEmpty()) {
            showHiddenCategoriesDialog = false
        }
    }

    if (showHiddenCategoriesDialog) {
        LiveHiddenCategoriesDialog(
            hiddenCategories = uiState.hiddenLiveCategories,
            title = stringResource(R.string.hidden_categories_dialog_title),
            subtitle = stringResource(R.string.hidden_categories_dialog_subtitle),
            unhideAllLabel = stringResource(R.string.hidden_categories_dialog_unhide_all),
            closeLabel = stringResource(R.string.hidden_categories_dialog_close),
            onUnhide = { viewModel.unhideCategory(it) },
            onUnhideAll = {
                viewModel.unhideAllLiveCategories()
                showHiddenCategoriesDialog = false
            },
            onDismiss = { showHiddenCategoriesDialog = false }
        )
    }

    if (showQuickFiltersDialog) {
        val activeCategoryFilter = uiState.activeCategoryFilter
        LiveQuickFiltersDialog(
            title = stringResource(R.string.home_quick_filters_button),
            subtitle = when {
                uiState.categorySearchQuery.isBlank() -> stringResource(R.string.home_quick_filters_showing_all)
                activeCategoryFilter != null -> stringResource(R.string.home_quick_filters_active, activeCategoryFilter)
                else -> stringResource(R.string.home_quick_filters_manual_search, uiState.categorySearchQuery)
            },
            closeLabel = stringResource(R.string.hidden_categories_dialog_close),
            savedFilters = uiState.savedCategoryFilters,
            categorySearchQuery = uiState.categorySearchQuery,
            activeFilter = activeCategoryFilter,
            hiddenCategoriesButtonLabel = uiState.hiddenLiveCategories
                .takeIf { it.isNotEmpty() }
                ?.let { stringResource(R.string.live_quick_filter_hidden_categories, it.size) },
            hiddenChannelsButtonLabel = hiddenChannelsLiveTv
                .takeIf { it.isNotEmpty() }
                ?.let { stringResource(R.string.live_quick_filter_hidden_channels, it.size) },
            chipTitle = stringResource(R.string.home_quick_filters_title),
            allLabel = stringResource(R.string.home_quick_filters_all),
            emptyLabel = stringResource(R.string.home_quick_filters_empty),
            addChipLabel = stringResource(R.string.home_quick_filters_add_chip),
            onShowHiddenCategories = {
                showQuickFiltersDialog = false
                showHiddenCategoriesDialog = true
            },
            onShowHiddenChannels = {
                showQuickFiltersDialog = false
                showHiddenChannelsDialog = true
            },
            onAddFilter = {
                showQuickFiltersDialog = false
                showAddQuickFilterDialog = true
            },
            onAllSelected = {
                showQuickFiltersDialog = false
                viewModel.clearCategorySearchQuery()
            },
            onSavedFilterSelected = { filter ->
                showQuickFiltersDialog = false
                viewModel.applySavedCategoryFilter(filter)
            },
            onDismiss = { showQuickFiltersDialog = false }
        )
    }

    LaunchedEffect(hiddenChannelsLiveTv.isEmpty()) {
        if (showHiddenChannelsDialog && hiddenChannelsLiveTv.isEmpty()) {
            showHiddenChannelsDialog = false
        }
    }

    if (showHiddenChannelsDialog) {
        LiveHiddenChannelsDialog(
            hiddenChannels = hiddenChannelsLiveTv,
            title = stringResource(R.string.hidden_channels_dialog_title),
            subtitle = stringResource(R.string.hidden_channels_dialog_subtitle),
            unhideAllLabel = stringResource(R.string.hidden_channels_dialog_unhide_all),
            closeLabel = stringResource(R.string.hidden_channels_dialog_close),
            onUnhide = { viewModel.unhideChannel(it) },
            onUnhideAll = {
                viewModel.unhideAllChannels()
                showHiddenChannelsDialog = false
            },
            onDismiss = { showHiddenChannelsDialog = false }
        )
    }

    if (showDiscardOrder && isReorderMode && !uiState.isSavingChannelOrder) {
        com.streamvault.feature.live.presentation.dialogs.LiveOrderDiscardDialog(
            onDiscard = { showDiscardOrder = false; viewModel.exitChannelReorderMode() },
            onKeepEditing = { showDiscardOrder = false })
    }
    Box(modifier = Modifier.fillMaxSize()) {
        phoneOrderLaunch?.let { (providerId, categoryId) ->
            PhoneOrderingDialog(providerId, categoryId, onDismiss = { phoneOrderLaunch = null })
        }
        providerToReorderCategories?.let { providerId ->
            ProviderCategoryOrderEditor(providerId, onDismiss = { providerToReorderCategories = null })
        }
        combinedProfileToReorderCategories?.let { profileId ->
            CombinedCategoryOrderEditor(profileId, onDismiss = { combinedProfileToReorderCategories = null })
        }
        providerCategoryToReorder?.let { (providerId, category) ->
            ProviderChannelOrderEditor(providerId, category, onDismiss = { providerCategoryToReorder = null })
        }
        if (showChannelMoveDialog && isReorderMode && !uiState.isSavingChannelOrder) {
            com.streamvault.feature.live.presentation.dialogs.LiveChannelMoveDialog(
                channels = uiState.filteredChannels,
                onMove = viewModel::moveChannelToPosition,
                onMoveMany = viewModel::moveChannelsToPosition,
                onDismiss = { showChannelMoveDialog = false }
            )
        }
        scaffold(
            currentRoute,
            stringResource(R.string.nav_live_tv),
            uiState.activeLiveSourceTitle.ifBlank { uiState.provider?.name },
        ) {
            if (isPhone) {
                LiveHomePhoneContent(
                    uiState = uiState,
                    viewModel = viewModel,
                    nowMs = nowMs,
                    snackbarHostState = snackbarHostState,
                    backEnabled = !hasOverlay,
                    providerNameById = providerNameById,
                    onLockedCategory = { category ->
                        pendingUnlockCategory = category
                        showPinDialog = true
                    },
                    onLockedChannel = { channel ->
                        pendingUnlockChannel = channel
                        showPinDialog = true
                    },
                    onPlayChannel = { channel ->
                        onChannelClick(
                            channel,
                            uiState.selectedCategory,
                            resolveProviderForChannel(channel),
                            (uiState.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId,
                            uiState.selectedCombinedSourceProviderId
                        )
                    },
                    onQuickFilters = { showQuickFiltersDialog = true },
                    onOpenSplit = { showSplitManagerDialog = true },
                    onOpenGuide = { onNavigate(LiveRoutePatterns.EPG) },
                    onRequestExitReorder = requestExitReorder,
                    onOpenMoveTools = { showChannelMoveDialog = true },
                    onSingleStream = singleStreamContent?.let { { showSingleStreamDialog = true } }
                )
                return@scaffold
            }
            if (isReorderMode) {
                LiveReorderTopBar(
                    categoryName = uiState.reorderCategory?.name ?: uiState.selectedCategory?.name ?: stringResource(R.string.nav_live_tv),
                    onSave = { viewModel.saveChannelReorder() },
                    onCancel = requestExitReorder,
                    enabled = !uiState.isSavingChannelOrder,
                    onOpenTools = { showChannelMoveDialog = true },
                    onUndo = viewModel::undoChannelReorder,
                    onRedo = viewModel::redoChannelReorder,
                    canUndo = uiState.canUndoChannelReorder,
                    canRedo = uiState.canRedoChannelReorder,
                    subtitle = stringResource(R.string.live_reorder_subtitle),
                    titleFormat = { categoryName -> stringResource(R.string.label_reordering, categoryName) },
                    cancelLabel = stringResource(R.string.action_cancel),
                    saveLabel = stringResource(R.string.action_save_order)
                )
            }

            if (uiState.allProviders.isEmpty() && !uiState.isCategoriesLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    TvEmptyState(
                        title = stringResource(R.string.home_add_first_provider),
                        subtitle = stringResource(R.string.home_add_first_provider_subtitle)
                    )
                }
            } else if (uiState.isCategoriesLoading && uiState.categories.isEmpty()) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .width(if (portrait) (LocalConfiguration.current.screenWidthDp - 24).dp else sidebarWidth)
                            .fillMaxHeight()
                            .background(SurfaceElevated)
                            .padding(horizontal = 16.dp, vertical = 24.dp)
                    ) {
                        HomeLoadingPane(
                            message = stringResource(R.string.home_loading_categories)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(24.dp)
                    ) {
                        HomeLoadingPane(
                            message = stringResource(R.string.home_loading_channels)
                        )
                    }
                }
            } else {
                val channelSearchFocusRequester = remember { FocusRequester() }
                val categoryFocusRequesters = remember { mutableMapOf<Long, FocusRequester>() }
                val quickFiltersPillFocusRequester = remember { FocusRequester() }
                val isQuickFiltersPillShown = !isReorderMode && shouldShowQuickFiltersPill(
                    uiState.liveTvQuickFilterVisibilityMode,
                    uiState.savedCategoryFilters
                )
                val channelFocusRequesters = remember { mutableMapOf<Long, FocusRequester>() }
                val categoryListState = rememberLazyListState()
                val resources = LocalContext.current.resources
                val visibleCategories = remember(uiState.categories, uiState.categorySearchQuery, resources) {
                    uiState.categories.filter {
                        it.matchesSearch(uiState.categorySearchQuery, resources)
                    }
                }
                // Favourites and Recent are rows of the list again, as before the pill row.
                val listCategories = visibleCategories
                val selectedCategoryId = uiState.selectedCategory?.id
                var lastFocusedCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }
                // Entering the rail from the channel list lands on the selected category, else the last focused one
                // (focus landing rule). A selection hidden by the search is not in the list.
                val railEntryTarget = remember(listCategories, selectedCategoryId) {
                    {
                        val ids = listCategories.map { it.id }
                        val id = selectedCategoryId?.takeIf { it in ids } ?: lastFocusedCategoryId?.takeIf { it in ids }
                        id?.let {
                            ActiveRowTarget(categoryFocusRequesters.getOrPut(it) { FocusRequester() }, ids.indexOf(it), categoryListState)
                        }
                    }
                }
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
                val unlockedVisibleCategories = remember(
                    visibleCategories,
                    uiState.parentalControlLevel,
                    uiState.unlockedCategoryIds
                ) {
                    visibleCategories.filterNot(isCategoryLocked)
                }
                var lastFocusedChannelId by rememberSaveable { mutableStateOf<Long?>(null) }
                var preferredRestoreTarget by rememberSaveable { mutableStateOf(FocusRestoreTarget.CHANNEL.name) }
                var pendingRestoreTarget by remember { mutableStateOf<FocusRestoreTarget?>(null) }
                var focusRestoreNonce by rememberSaveable { mutableStateOf(0) }
                var focusedRemoteShortcutTarget by remember { mutableStateOf<FocusedRemoteShortcutTarget?>(null) }

                // Click and the "play channel" remote button share this, so both ask for the PIN.
                fun playChannel(channel: Channel) {
                    if (isChannelLocked(channel)) {
                        pendingUnlockChannel = channel
                        showPinDialog = true
                        return
                    }
                    if (isProMode && viewModel.isPreviewing(channel.id) && !viewModel.beginPreviewHandoff(channel)) {
                        viewModel.clearPreview()
                    }
                    onChannelClick(
                        channel,
                        uiState.selectedCategory,
                        resolveProviderForChannel(channel),
                        (uiState.activeLiveSource as? ActiveLiveSource.CombinedM3uSource)?.profileId,
                        uiState.selectedCombinedSourceProviderId
                    )
                }

                fun requestChannelFocus(channelId: Long?): Boolean {
                    val resolvedChannelId = channelId ?: return false
                    return channelFocusRequesters[resolvedChannelId]
                        ?.requestFocusSafely(tag = "HomeScreen", target = "Channel $resolvedChannelId")
                        ?: false
                }

                fun requestCategoryFocus(categoryId: Long?): Boolean {
                    val resolvedCategoryId = categoryId ?: return false
                    return categoryFocusRequesters[resolvedCategoryId]
                        ?.requestFocusSafely(tag = "HomeScreen", target = "Category $resolvedCategoryId")
                        ?: false
                }

                // Read when a restore runs, not when it was scheduled: the selection can still change in between.
                val latestSelectedCategoryId by rememberUpdatedState(selectedCategoryId)
                fun categoryRestoreId(): Long? =
                    categoryRestoreId(lastFocusedCategoryId, lastFocusedChannelId, latestSelectedCategoryId)

                fun requestChannelFocusFromCategory(): Boolean {
                    if (uiState.filteredChannels.isEmpty()) return false
                    val preferredChannelId = lastFocusedChannelId
                        ?.takeIf { channelId -> uiState.filteredChannels.any { it.id == channelId } }
                        ?: uiState.filteredChannels.first().id
                    lastFocusedChannelId = preferredChannelId
                    preferredRestoreTarget = FocusRestoreTarget.CHANNEL.name
                    pendingRestoreTarget = FocusRestoreTarget.CHANNEL
                    focusRestoreNonce++
                    val focusedImmediately = requestChannelFocus(preferredChannelId)
                    scope.launch {
                        kotlinx.coroutines.delay(60)
                        val focused = requestChannelFocus(preferredChannelId)
                        if (!focused) {
                            pendingRestoreTarget = FocusRestoreTarget.CHANNEL
                            focusRestoreNonce++
                        }
                    }
                    return focusedImmediately
                }

                fun collapseCategorySidebarForSelection(isLocked: Boolean = false): Boolean {
                    val shouldCollapse = shouldCollapseLiveCategorySidebar(
                        autoHideCategories = portrait || uiState.liveTvAutoHideCategories,
                        isLocked = isLocked,
                        isReorderMode = isReorderMode
                    )
                    if (shouldCollapse) {
                        isCategorySidebarHidden = true
                    }
                    return shouldCollapse
                }

                val displayedCategory = uiState.selectedCategory?.takeIf { !isCategoryLocked(it) }
                val hasBlockedCategorySearch =
                    uiState.categorySearchQuery.isNotBlank() &&
                        visibleCategories.isNotEmpty() &&
                        unlockedVisibleCategories.isEmpty()

                LaunchedEffect(uiState.categories) {
                    val validIds = uiState.categories.mapTo(mutableSetOf()) { it.id }
                    categoryFocusRequesters.keys.retainAll(validIds)
                }

                LaunchedEffect(uiState.filteredChannels) {
                    val validIds = uiState.filteredChannels.mapTo(mutableSetOf()) { it.id }
                    channelFocusRequesters.keys.retainAll(validIds)
                }

                LaunchedEffect(
                    uiState.isLoading,
                    uiState.filteredChannels,
                    uiState.selectedCategory?.id,
                    pendingCategoryContentJumpCategoryId
                ) {
                    val pendingCategoryId = pendingCategoryContentJumpCategoryId ?: return@LaunchedEffect
                    if (uiState.selectedCategory?.id != pendingCategoryId) {
                        pendingCategoryContentJumpCategoryId = null
                        return@LaunchedEffect
                    }
                    if (uiState.isLoading) return@LaunchedEffect

                    if (uiState.filteredChannels.isNotEmpty()) {
                        requestChannelFocusFromCategory()
                    }
                    pendingCategoryContentJumpCategoryId = null
                }

                LaunchedEffect(sidebarRevealNonce, visibleCategories) {
                    if (sidebarRevealNonce == 0 || isCategorySidebarHidden) return@LaunchedEffect

                    val targetCategoryId = lastFocusedCategoryId
                        ?.takeIf { categoryId -> visibleCategories.any { it.id == categoryId } }
                        ?: (unlockedVisibleCategories.firstOrNull() ?: visibleCategories.firstOrNull())?.id
                    val targetIndex = targetCategoryId?.let { categoryId ->
                        listCategories.indexOfFirst { it.id == categoryId }
                    } ?: -1
                    if (targetIndex >= 0) {
                        kotlinx.coroutines.delay(80)
                        categoryListState.animateScrollToItem(targetIndex)
                    }

                    var restored = requestCategoryFocus(targetCategoryId)
                    if (!restored) {
                        kotlinx.coroutines.delay(100)
                        restored = requestCategoryFocus(targetCategoryId)
                    }
                    if (!restored) {
                        val fallbackCategoryId = (unlockedVisibleCategories.firstOrNull() ?: visibleCategories.firstOrNull())?.id
                        if (fallbackCategoryId != targetCategoryId) {
                            val fallbackIndex = listCategories.indexOfFirst { it.id == fallbackCategoryId }
                            if (fallbackIndex >= 0) {
                                categoryListState.animateScrollToItem(fallbackIndex)
                            }
                            requestCategoryFocus(fallbackCategoryId)
                        }
                    }
                }

                LaunchedEffect(uiState.categories, uiState.selectedCategory?.id, uiState.parentalControlLevel, isReorderMode) {
                    if (isReorderMode) return@LaunchedEffect
                    val selectedCategory = uiState.selectedCategory ?: return@LaunchedEffect
                    if (!isCategoryLocked(selectedCategory)) {
                        return@LaunchedEffect
                    }
                    val fallbackCategory = uiState.categories.firstOrNull { !isCategoryLocked(it) } ?: return@LaunchedEffect
                    if (fallbackCategory.id != selectedCategory.id) {
                        viewModel.selectCategory(fallbackCategory)
                    }
                }

                LaunchedEffect(
                    uiState.shouldAutoFocusFirstChannelOnEntry,
                    uiState.selectedCategory?.id,
                    uiState.isLoading,
                    uiState.hasChannels,
                    uiState.filteredChannels,
                    hasOverlay,
                    isReorderMode
                ) {
                    if (!uiState.shouldAutoFocusFirstChannelOnEntry || hasOverlay || isReorderMode) {
                        return@LaunchedEffect
                    }
                    val entryChannelFocus = resolveEntryChannelFocus(
                        isLoading = uiState.isLoading,
                        hasChannels = uiState.hasChannels,
                        publishedChannelCount = uiState.filteredChannels.size
                    )
                    if (entryChannelFocus == EntryChannelFocus.WAIT) return@LaunchedEffect

                    if (entryChannelFocus == EntryChannelFocus.FOCUS_FIRST_CHANNEL) {
                        lastFocusedChannelId = uiState.filteredChannels.first().id
                        preferredRestoreTarget = FocusRestoreTarget.CHANNEL.name
                        pendingRestoreTarget = FocusRestoreTarget.CHANNEL
                        focusRestoreNonce++
                    }
                    viewModel.consumeInitialChannelFocusRequest()
                }

                // Options for Favourites and Recent from the channel header: closing them returns focus to the category.
                fun openPillCategoryOptions(category: Category) {
                    lastFocusedCategoryId = category.id
                    preferredRestoreTarget = FocusRestoreTarget.CATEGORY.name
                    viewModel.showCategoryOptions(category)
                }

                LaunchedEffect(
                    uiState.showDialog,
                    showPinDialog,
                    showAddQuickFilterDialog,
                    showHiddenChannelsDialog,
                    uiState.showDeleteGroupDialog,
                    uiState.selectedCategoryForOptions,
                    uiState.showRenameGroupDialog,
                    showSplitManagerDialog,
                    pendingSplitPlannerChannel,
                    isReorderMode
                ) {
                    val modalClosed =
                        !uiState.showDialog &&
                        !showPinDialog &&
                        !showAddQuickFilterDialog &&
                        !showHiddenChannelsDialog &&
                        !uiState.showDeleteGroupDialog &&
                        !uiState.showRenameGroupDialog &&
                        !showSplitManagerDialog &&
                        pendingSplitPlannerChannel == null &&
                        uiState.selectedCategoryForOptions == null &&
                        !isReorderMode

                    if (!modalClosed) return@LaunchedEffect

                    val canRestoreChannel = lastFocusedChannelId != null &&
                        uiState.filteredChannels.any { it.id == lastFocusedChannelId }
                    val categoryId = categoryRestoreId()
                    val canRestoreCategory = categoryId != null && visibleCategories.any { it.id == categoryId }
                    val restoreTarget = runCatching {
                        FocusRestoreTarget.valueOf(preferredRestoreTarget)
                    }.getOrDefault(FocusRestoreTarget.CHANNEL)

                    pendingRestoreTarget = resolveFocusRestoreTarget(
                        preferred = restoreTarget,
                        canRestoreChannel = canRestoreChannel,
                        canRestoreCategory = canRestoreCategory,
                        canRestoreQuickFiltersPill = isQuickFiltersPillShown && !isCategorySidebarHidden,
                        isCategorySidebarHidden = isCategorySidebarHidden,
                        hasChannels = uiState.filteredChannels.isNotEmpty(),
                        hasCategories = visibleCategories.isNotEmpty()
                    )
                    if (pendingRestoreTarget != null) {
                        focusRestoreNonce++
                    }
                }

                LaunchedEffect(focusRestoreNonce, uiState.categories, uiState.filteredChannels) {
                    val restoreTarget = pendingRestoreTarget ?: return@LaunchedEffect
                    kotlinx.coroutines.delay(80)
                    val restored = when (restoreTarget) {
                        FocusRestoreTarget.CHANNEL -> requestChannelFocus(lastFocusedChannelId)
                        FocusRestoreTarget.CATEGORY -> requestCategoryFocus(categoryRestoreId())
                        FocusRestoreTarget.QUICK_FILTERS_PILL ->
                            quickFiltersPillFocusRequester.requestFocusSafely(tag = "HomeScreen", target = "Quick filters pill")
                    }
                    if (!restored) {
                        when (restoreTarget) {
                            FocusRestoreTarget.CHANNEL, FocusRestoreTarget.QUICK_FILTERS_PILL -> {
                                val fallbackChannelId = uiState.filteredChannels.firstOrNull()?.id
                                if (fallbackChannelId != null) {
                                    requestChannelFocus(fallbackChannelId)
                                } else {
                                    val fallbackCategoryId = (unlockedVisibleCategories.firstOrNull() ?: visibleCategories.firstOrNull())?.id
                                    requestCategoryFocus(fallbackCategoryId)
                                }
                            }
                            FocusRestoreTarget.CATEGORY -> {
                                val fallbackCategoryId = (unlockedVisibleCategories.firstOrNull() ?: visibleCategories.firstOrNull())?.id
                                requestCategoryFocus(fallbackCategoryId)
                            }
                        }
                    }
                    pendingRestoreTarget = null
                }

                FocusRestoreHost(
                    enabled = !hasOverlay && !uiState.isLoading && uiState.categories.isNotEmpty(),
                    onRestore = {
                        val restoreTarget = runCatching {
                            FocusRestoreTarget.valueOf(preferredRestoreTarget)
                        }.getOrDefault(FocusRestoreTarget.CHANNEL)

                        val canRestoreChannel = lastFocusedChannelId != null &&
                            uiState.filteredChannels.any { it.id == lastFocusedChannelId }
                        val categoryId = categoryRestoreId()
                        val canRestoreCategory = categoryId != null && visibleCategories.any { it.id == categoryId }

                        pendingRestoreTarget = resolveFocusRestoreTarget(
                            preferred = restoreTarget,
                            canRestoreChannel = canRestoreChannel,
                            canRestoreCategory = canRestoreCategory,
                            canRestoreQuickFiltersPill = isQuickFiltersPillShown && !isCategorySidebarHidden,
                            isCategorySidebarHidden = isCategorySidebarHidden,
                            hasChannels = uiState.filteredChannels.isNotEmpty(),
                            hasCategories = visibleCategories.isNotEmpty()
                        )
                        if (pendingRestoreTarget != null) {
                            focusRestoreNonce++
                        }
                    }
                ) {
                Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            if (hasOverlay || isReorderMode) return@onPreviewKeyEvent false
                            val button = remoteColorButtonForKeyCode(event.nativeKeyEvent.keyCode) ?: return@onPreviewKeyEvent false
                            val action = remoteShortcutPreferences.resolvedAction(RemoteShortcutProfile.BROWSE, button)
                            val handler = when (val target = focusedRemoteShortcutTarget) {
                                is FocusedRemoteShortcutTarget.ChannelTarget -> uiState.filteredChannels
                                    .firstOrNull { it.id == target.channelId }
                                    ?.let { channel ->
                                        LiveBrowseRemoteShortcutHandler.Channel(
                                            onToggleFavorite = {
                                                if (channel.isFavorite) viewModel.removeFavorite(channel)
                                                else viewModel.addFavorite(channel)
                                            },
                                            onPlayChannel = { playChannel(channel) },
                                            onAddToSplitScreen = { requestSplitScreen(channel) },
                                            onOpenGuide = { onNavigate(LiveRoutePatterns.EPG) }
                                        )
                                    }
                                is FocusedRemoteShortcutTarget.CategoryTarget -> {
                                    val category = uiState.categories.firstOrNull { it.id == target.categoryId }
                                        ?: return@onPreviewKeyEvent false
                                    val isLockedCategory = isCategoryLocked(category)
                                    if (isLockedCategory && action in setOf(
                                            com.streamvault.domain.model.RemoteShortcutAction.PIN_CATEGORY,
                                            com.streamvault.domain.model.RemoteShortcutAction.HIDE_CATEGORY
                                        )
                                    ) {
                                        null
                                    } else {
                                        LiveBrowseRemoteShortcutHandler.Category(
                                            onPinCategory = { viewModel.toggleCategoryPinned(category) },
                                            onToggleCategoryLock = {
                                                if (viewModel.canToggleCategoryLock(category)) {
                                                    pendingLockToggleCategory = category
                                                    showPinDialog = true
                                                }
                                            },
                                            onHideCategory = { viewModel.hideCategory(category) },
                                            onOpenGuide = { onNavigate(LiveRoutePatterns.EPG) }
                                        )
                                    }
                                }
                                null -> null
                            } ?: return@onPreviewKeyEvent false
                            dispatchLiveBrowseRemoteShortcut(action, handler)
                        }
                ) {
                    // Sidebar - Categories
                    val categorySearchFocusRequester = remember { FocusRequester() }
                    val focusManager = LocalFocusManager.current
                    
                    AnimatedVisibility(
                        visible = !isCategorySidebarHidden,
                        enter = fadeIn(tween(150)) + expandHorizontally(),
                        exit = fadeOut(tween(100)) + shrinkHorizontally()
                    ) {
                        Column(
                            modifier = Modifier
                                .then(if (portrait) Modifier.fillMaxWidth() else Modifier.width(sidebarWidth))
                                .fillMaxHeight()
                                .browsePanel()
                                .padding(top = 10.dp)
                                .enterOnItem(railEntryTarget)
                                .focusGroup()
                        ) {
                        if (portrait) {
                            com.streamvault.core.ui.interaction.TvButton(
                                onClick = { isCategorySidebarHidden = true },
                                modifier = Modifier.sizeIn(
                                    minWidth = com.streamvault.core.ui.design.LocalAppSpacing.current.channelListMinTouchTarget,
                                    minHeight = com.streamvault.core.ui.design.LocalAppSpacing.current.channelListMinTouchTarget
                                )
                            ) {
                                Text(stringResource(R.string.settings_cancel))
                            }
                        }
                        LiveCategorySidebarHeader(
                            title = stringResource(R.string.home_categories_title),
                            sourceName = uiState.visibleLiveSourceName,
                            currentSource = uiState.activeLiveSource,
                            sourceOptions = uiState.liveSourceOptions,
                            showSourceSwitcher = shouldShowLiveSourceSwitcher,
                            onSourceSelected = viewModel::switchLiveSource,
                            categorySearchQuery = uiState.categorySearchQuery,
                            onCategorySearchQueryChanged = viewModel::updateCategorySearchQuery,
                            categorySearchFocusRequester = categorySearchFocusRequester,
                            categorySearchPlaceholder = stringResource(R.string.home_search_categories),
                            noSourceLabel = stringResource(R.string.playlist_no_provider),
                            selectedLabel = stringResource(R.string.label_selected),
                            unavailableLabel = stringResource(R.string.live_source_unavailable_short),
                            isReorderMode = isReorderMode,
                            showQuickFilters = isQuickFiltersPillShown,
                            quickFilterActive = uiState.activeCategoryFilter != null,
                            quickFiltersFocusRequester = quickFiltersPillFocusRequester,
                            onQuickFilters = {
                                // The dialog chain (add filter, hidden lists) all closes back onto this button.
                                preferredRestoreTarget = FocusRestoreTarget.QUICK_FILTERS_PILL.name
                                showQuickFiltersDialog = true
                            },
                            onSingleStream = singleStreamContent?.let { { showSingleStreamDialog = true } }
                        )

                        LiveCategoryListHost(
                            categories = listCategories,
                            categoryFocusRequesters = categoryFocusRequesters,
                            state = categoryListState,
                            itemContent = { category, categoryFocusRequester ->
                            val isLocked = isCategoryLocked(category)

                            CategoryItem(
                                category = category,
                                isSelected = category.id == uiState.selectedCategory?.id,
                                isLocked = isLocked,
                                isPinned = category.id in uiState.pinnedCategoryIds,
                                focusRequester = categoryFocusRequester,
                                onClick = {
                                    if (isReorderMode) return@CategoryItem
                                    if (isLocked) {
                                        pendingUnlockCategory = category
                                        showPinDialog = true
                                    } else {
                                        val collapsed = collapseCategorySidebarForSelection()
                                        viewModel.selectCategory(category)
                                        pendingCategoryContentJumpCategoryId = category.id.takeIf { collapsed }
                                    }
                                },
                                onLongClick = {
                                    if (isReorderMode || isLocked) return@CategoryItem
                                    preferredRestoreTarget = FocusRestoreTarget.CATEGORY.name
                                    viewModel.showCategoryOptions(category)
                                },
                                onJumpToSearch = {
                                    runCatching { categorySearchFocusRequester.requestFocus() }.isSuccess
                                },
                                onJumpToContent = {
                                    if (isLocked) {
                                        pendingCategoryContentJumpCategoryId = null
                                        false
                                    } else if (uiState.selectedCategory?.id != category.id) {
                                        val collapsed = collapseCategorySidebarForSelection()
                                        pendingCategoryContentJumpCategoryId = category.id.takeIf { collapsed }
                                        viewModel.selectCategory(category)
                                        true
                                    } else if (uiState.isLoading) {
                                        val collapsed = collapseCategorySidebarForSelection()
                                        pendingCategoryContentJumpCategoryId = category.id.takeIf { collapsed }
                                        true
                                    } else if (uiState.filteredChannels.isNotEmpty()) {
                                        pendingCategoryContentJumpCategoryId = null
                                        collapseCategorySidebarForSelection()
                                        requestChannelFocusFromCategory()
                                    } else {
                                        pendingCategoryContentJumpCategoryId = null
                                        false
                                    }
                                },
                                onFocused = { lastFocusedCategoryId = category.id },
                                onFocusChanged = { isFocused ->
                                    focusedRemoteShortcutTarget = if (isFocused) {
                                        FocusedRemoteShortcutTarget.CategoryTarget(category.id)
                                    } else if (focusedRemoteShortcutTarget is FocusedRemoteShortcutTarget.CategoryTarget &&
                                        (focusedRemoteShortcutTarget as FocusedRemoteShortcutTarget.CategoryTarget).categoryId == category.id
                                    ) {
                                        null
                                    } else {
                                        focusedRemoteShortcutTarget
                                    }
                                }
                            )
                            }
                        )
                        }
                    }

                // Content - Channel Grid / Pro Preview
                if (!portrait || isCategorySidebarHidden) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(if (isProMode) 12.dp else 0.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(if (isProMode) 1.08f else 1f)
                            .fillMaxHeight()
                    ) {
                        LiveChannelResultsHeader(
                            heading = displayedCategory?.localizedName() ?: if (hasBlockedCategorySearch) {
                                stringResource(R.string.home_locked_short)
                            } else {
                                stringResource(R.string.home_all_channels)
                            },
                            resultCountLabel = pluralStringResource(
                                R.plurals.epg_picker_channels_count,
                                uiState.channelResultCount,
                                uiState.channelResultCount
                            ),
                            metadataValues = buildList {
                                add(pluralStringResource(R.plurals.epg_picker_channels_count, uiState.channelResultCount, uiState.channelResultCount))
                                uiState.lastVisitedCategory?.name?.let {
                                    add(
                                        stringResource(
                                            R.string.label_colon_value_format,
                                            stringResource(R.string.live_shell_last_group),
                                            it
                                        )
                                    )
                                }
                            },
                            isDenseMode = isDenseMode,
                            hasSplitChannels = hasSplitChannels,
                            slotCount = uiState.multiviewChannelCount,
                            slotLimit = uiState.multiviewSlotCapacity,
                            onOpenSplit = { showSplitManagerDialog = true },
                            channelSearchQuery = uiState.channelSearchQuery,
                            onChannelSearchQueryChanged = viewModel::updateChannelSearchQuery,
                            searchPlaceholder = stringResource(R.string.home_search_channels),
                            channelSearchFocusRequester = channelSearchFocusRequester,
                            isReorderMode = isReorderMode,
                            showCategoriesButton = isCategorySidebarHidden,
                            onShowCategories = ::revealCategorySidebar,
                            showCategoriesContentDescription = stringResource(R.string.home_show_categories),
                            onOptions = uiState.selectedCategory
                                ?.takeIf { isFilterPillCategory(it.id) && !isReorderMode }
                                ?.let { category -> { openPillCategoryOptions(category) } }
                        )

                        // Key the transition on the category id only: Category is a data class that
                        // includes `count`, so keying on the instance re-created the list (scroll and
                        // focus lost) whenever the selected category's count changed.
                        Crossfade(
                            targetState = uiState.selectedCategory?.id,
                            animationSpec = tween(durationMillis = 200),
                            label = "category_content_transition"
                        ) { _ ->
                        val selectedCategory = uiState.selectedCategory
                        var ignoreNextClick by remember { mutableStateOf(false) }
                        var draggingChannel by remember { mutableStateOf<Channel?>(null) }

                        LaunchedEffect(ignoreNextClick) {
                            if (ignoreNextClick) {
                                kotlinx.coroutines.delay(1000)
                                ignoreNextClick = false
                            }
                        }

                        LaunchedEffect(isReorderMode) {
                            if (!isReorderMode) {
                                draggingChannel = null
                            }
                        }

                        // Drops a picked-up channel first; with none, the screen's Back handler above leaves reorder mode.
                        BackHandler(enabled = isReorderMode && draggingChannel != null) {
                            viewModel.cancelChannelReorderMove()
                            draggingChannel = null
                        }

                        LiveChannelContentHost(
                            isLoading = uiState.isLoading,
                            errorMessage = uiState.errorMessage,
                            hasChannels = uiState.hasChannels,
                            isBlockedCategorySearch = hasBlockedCategorySearch,
                            loadingLabel = stringResource(R.string.home_loading_channels),
                            lockedLabel = stringResource(R.string.home_locked_short),
                            noChannelsLabel = stringResource(R.string.home_no_channels_found),
                            noChannelsSubtitle = stringResource(R.string.home_no_channels_found_subtitle),
                            additionalEmptyHint = when {
                                selectedCategory?.isVirtual == true && selectedCategory.id == VirtualCategoryIds.FAVORITES ->
                                    stringResource(R.string.home_add_favorites_hint)
                                selectedCategory?.isVirtual == true && selectedCategory.id == VirtualCategoryIds.RECENT ->
                                    stringResource(R.string.home_recent_channels_hint)
                                else -> null
                            },
                            retryLabel = stringResource(R.string.epg_retry),
                            onRetry = viewModel::retryChannels
                        ) {
                            LiveChannelListHost(
                                channels = uiState.filteredChannels,
                                hasMoreChannels = uiState.hasMoreChannels,
                                isReorderMode = isReorderMode,
                                draggingChannel = draggingChannel,
                                focusedChannelId = lastFocusedChannelId,
                                channelFocusRequesters = channelFocusRequesters,
                                contentPaddingBottom = if (isDenseMode) 8.dp else 12.dp,
                                channelListSpacing = channelListSpacing,
                                onDraggingChannelChange = { draggingChannel = it },
                                onMoveChannelUp = viewModel::moveChannelUp,
                                onMoveChannelDown = viewModel::moveChannelDown,
                                onCancelMove = viewModel::cancelChannelReorderMove,
                                onVisibleChannelWindowChanged = viewModel::updateVisibleChannelWindow,
                                onLoadMore = viewModel::loadMoreChannels,
                                itemContent = { channel, channelFocusRequester, isDraggingThis ->
                                    val isLocked = isChannelLocked(channel)
                                    LiveChannelRowSurface(
                                        channel = channel,
                                        nowMs = nowMs,
                                        sourceBadgeLabel = uiState.currentCombinedProfileMembers
                                            .firstOrNull { it.providerId == channel.providerId }
                                            ?.providerName
                                            ?.ifBlank { providerNameById[channel.providerId] }
                                            ?.takeIf { uiState.isCombinedLiveSource },
                                        isLocked = isLocked,
                                        isReorderMode = uiState.isChannelReorderMode,
                                        isDragging = isDraggingThis,
                                        rowHeight = channelRowHeight,
                                        liveLabel = stringResource(R.string.card_live_badge),
                                        noScheduleLabel = stringResource(R.string.label_no_schedule),
                                        lockedLabel = stringResource(R.string.a11y_locked),
                                        movingLabel = stringResource(R.string.badge_moving),
                                        savedLabel = stringResource(R.string.badge_saved),
                                        catchUpLabel = stringResource(R.string.badge_catch_up),
                                        accessibilityDescription = buildString {
                                            val hasUsableArchive = channel.archivePlaybackCapability().canBuildReplayCandidate
                                            append(
                                                channel.displayNumber?.let {
                                                    stringResource(R.string.a11y_channel_with_number, it, channel.name)
                                                } ?: channel.name
                                            )
                                            channel.currentProgram?.title?.takeIf { it.isNotBlank() }?.let {
                                                append(". ")
                                                append(stringResource(R.string.a11y_now_playing, it))
                                            }
                                            if (channel.isFavorite) {
                                                append(". ")
                                                append(stringResource(R.string.a11y_favorite))
                                            }
                                            if (hasUsableArchive) {
                                                append(". ")
                                                append(stringResource(R.string.a11y_catch_up_available))
                                            }
                                        },
                                        onClick = {
                                            if (isReorderMode) {
                                                if (isDraggingThis) viewModel.finishChannelReorderMove() else viewModel.beginChannelReorderMove()
                                                draggingChannel = if (isDraggingThis) null else channel
                                            } else if (ignoreNextClick) {
                                                ignoreNextClick = false
                                            } else if (!uiState.showDialog) {
                                                // Pro mode previews on the first click; a locked channel goes to the PIN.
                                                if (!isLocked && isProMode && !viewModel.isPreviewing(channel.id)) {
                                                    viewModel.previewChannel(channel)
                                                } else {
                                                    playChannel(channel)
                                                }
                                            }
                                        },
                                        onLongClick = {
                                            if (!isReorderMode) {
                                                ignoreNextClick = true
                                                preferredRestoreTarget = FocusRestoreTarget.CHANNEL.name
                                                viewModel.onShowDialog(channel)
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(channelFocusRequester)
                                            .onFocusChanged { focusState ->
                                                if (focusState.isFocused) {
                                                    lastFocusedChannelId = channel.id
                                                    focusedRemoteShortcutTarget = FocusedRemoteShortcutTarget.ChannelTarget(channel.id)
                                                } else if (focusedRemoteShortcutTarget is FocusedRemoteShortcutTarget.ChannelTarget &&
                                                    (focusedRemoteShortcutTarget as FocusedRemoteShortcutTarget.ChannelTarget).channelId == channel.id
                                                ) {
                                                    focusedRemoteShortcutTarget = null
                                                }
                                            }
                                    )
                                }
                            )
                        }
                        } // Crossfade
                    }

                    if (isProMode) {
                        HomePreviewHost(
                            viewModel = viewModel,
                            channels = uiState.filteredChannels,
                            modifier = Modifier
                                .weight(0.92f)
                                .fillMaxHeight()
                        )
                    }
                }
                }
                }
                }
            }
        }
        }

        if (!isPhone) {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp)
            )
        }
    }

}

// SearchInput moved to its own component file
