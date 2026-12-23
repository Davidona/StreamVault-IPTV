package com.streamvault.feature.live.epg

import com.streamvault.core.ui.design.BrowseShapes
import android.view.inputmethod.InputMethodManager
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.domain.playback.ArchiveReplayMechanism
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.feature.live.home.localizedName
import com.streamvault.feature.live.presentation.epg.resolveLiveGuideFocus
import com.streamvault.feature.live.presentation.epg.isLiveGuideChannelLocked
import com.streamvault.feature.live.presentation.epg.isLiveGuideCategoryLocked
import com.streamvault.feature.live.presentation.epg.LiveGuideNowProvider
import com.streamvault.feature.live.presentation.epg.currentLiveGuideNow
import com.streamvault.feature.live.presentation.epg.LiveGuideSearchOverlay
import com.streamvault.feature.live.presentation.epg.LiveGuideSearchOverlayLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideCategoryPickerDialog
import com.streamvault.feature.live.presentation.epg.LiveGuideCategoryPickerLabels
import com.streamvault.feature.live.presentation.epg.LiveCompactGuideProgramDialog
import com.streamvault.feature.live.presentation.epg.LiveCompactGuideProgramLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideControlLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideDayLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideDensityLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideFavoritesLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideModeLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideTimeControlLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideViewOptionsLabels
import com.streamvault.feature.live.presentation.epg.LiveGuidePreviewLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideToolbarLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideGridLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideContent
import com.streamvault.feature.live.presentation.epg.LiveGuideContentLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideContentMessage
import com.streamvault.feature.live.presentation.epg.LiveGuideEpgOverrideDialog
import com.streamvault.feature.live.presentation.epg.LiveGuideEpgOverrideLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideOptionsLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideOptionsOverlay
import com.streamvault.feature.live.presentation.epg.liveGuideOptionsDayStart
import com.streamvault.feature.live.api.LiveEpgScaffoldContent
import com.streamvault.feature.live.navigation.LiveRoutePatterns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.streamvault.feature.live.R
import com.streamvault.feature.live.parentalPinRejectedMessage
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.platform.ExactAlarmPromptDialog
import com.streamvault.core.ui.platform.rememberExactAlarmGate
import com.streamvault.core.ui.platform.rememberNotificationPermissionGate
import kotlinx.coroutines.launch
import com.streamvault.core.ui.components.dialogs.PinDialog
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseVisualStyle
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.browse.SurfaceHighlight
import com.streamvault.core.ui.design.browse.TextPrimary
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.EpgMatchType
import com.streamvault.domain.model.EpgOverrideCandidate
import com.streamvault.domain.model.EpgSourceType
import com.streamvault.domain.model.Program
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.repository.ChannelRepository
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout

private sealed interface LockedGuideAction {
    data class SelectCategory(val category: Category) : LockedGuideAction
    data class OpenProgram(val channel: Channel, val program: Program) : LockedGuideAction
    data class PlayChannel(val channel: Channel, val returnRoute: String) : LockedGuideAction
    data class PlayArchive(val channel: Channel, val program: Program, val returnRoute: String) : LockedGuideAction
}

@Composable
fun LiveEpgScreen(
    currentRoute: String,
    initialCategoryId: Long? = null,
    initialAnchorTime: Long? = null,
    initialChannelId: Long? = null,
    initialFavoritesOnly: Boolean = false,
    onPlayChannel: (Channel, Long, Boolean, Long?, String) -> Unit,
    onPlayArchive: (Channel, Program, Long, Boolean, Long?, String) -> Boolean,
    onNavigate: (String) -> Unit,
    scaffold: LiveEpgScaffoldContent,
    viewModel: EpgViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val overrideUiState by viewModel.overrideUiState.collectAsStateWithLifecycle()
    val programReminderUiState by viewModel.programReminderUiState.collectAsStateWithLifecycle()
    val unlockedByProvider by viewModel.unlockedCategoriesByProvider.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.reconcileProgramReminders()
    }
    var selectedProgram by remember { mutableStateOf<Pair<Channel, Program>?>(null) }
    var focusedChannel by remember { mutableStateOf<Channel?>(null) }
    var focusedProgram by remember { mutableStateOf<Program?>(null) }
    // Under touch nothing is focused, so the preview pane follows the tapped channel instead of the focused one.
    val selectionFollowsTap = currentAppLayout() != AppLayout.Tv
    var savedFocusedChannelId by rememberSaveable { mutableStateOf<Long?>(null) }
    var savedFocusCategoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var handledFocusRestoreGeneration by remember { mutableStateOf(0) }
    val pendingFocusRestore = uiState.focusRestoreGeneration != handledFocusRestoreGeneration
    LaunchedEffect(uiState.focusRestoreGeneration) {
        if (uiState.focusRestoreGeneration != handledFocusRestoreGeneration) {
            savedFocusedChannelId = uiState.previewChannelId
            savedFocusCategoryId = uiState.selectedCategoryId
            handledFocusRestoreGeneration = uiState.focusRestoreGeneration
        }
    }
    var topNavVisible by rememberSaveable { mutableStateOf(true) }
    var showCategoryPicker by rememberSaveable { mutableStateOf(false) }
    var showGuideOptions by rememberSaveable { mutableStateOf(false) }
    var showSearchOverlay by rememberSaveable { mutableStateOf(false) }
    var showPinDialog by rememberSaveable { mutableStateOf(false) }
    var pinError by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingLockedAction by remember { mutableStateOf<LockedGuideAction?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val incorrectPinMessage = stringResource(R.string.home_incorrect_pin)
    val archiveUnavailableMessage = stringResource(R.string.epg_archive_rejected)
    val notificationPermissionGate = rememberNotificationPermissionGate(
        onNotificationsBlocked = { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        },
        reminderBlockedMessage = stringResource(R.string.notification_permission_reminder_required),
        recordingBlockedMessage = stringResource(R.string.notification_permission_recording_alert_required)
    )
    val exactAlarmGate = rememberExactAlarmGate()
    ExactAlarmPromptDialog(exactAlarmGate)
    val returnRoute = remember(
        uiState.selectedCategoryId,
        uiState.guideAnchorTime,
        uiState.isFollowingNow,
        uiState.showFavoritesOnly
    ) {
        LiveRoutePatterns.epg(
            // All Channels is encoded explicitly (it is not the "no category" sentinel -1), so a
            // recreated guide does not fall back to the startup default category.
            categoryId = uiState.selectedCategoryId,
            // A following guide returns without an anchor so it reopens on "now", not on a stale window.
            anchorTime = uiState.guideAnchorTime.takeUnless { uiState.isFollowingNow },
            favoritesOnly = uiState.showFavoritesOnly
        )
    }
    val categoriesById = remember(uiState.categories) {
        uiState.categories.associateBy { it.id }
    }
    val playerCategoryId = remember(uiState.selectedCategoryId, uiState.showFavoritesOnly) {
        if (uiState.showFavoritesOnly && uiState.selectedCategoryId == ChannelRepository.ALL_CHANNELS_ID) {
            VirtualCategoryIds.FAVORITES
        } else {
            uiState.selectedCategoryId
        }
    }
    val playerIsVirtualCategory = playerCategoryId == VirtualCategoryIds.FAVORITES ||
        playerCategoryId == VirtualCategoryIds.RECENT ||
        playerCategoryId < 0L

    // The app may reject the request (for example when the archive window closed after the guide
    // clock last ticked). Keep the preview running in that case and tell the user why.
    fun playArchive(channel: Channel, program: Program, archiveReturnRoute: String) {
        val started = onPlayArchive(
            channel,
            program,
            playerCategoryId,
            playerIsVirtualCategory,
            uiState.combinedProfileId,
            archiveReturnRoute
        )
        if (started) {
            viewModel.clearPreview()
        } else {
            android.widget.Toast.makeText(context, archiveUnavailableMessage, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun executeLockedGuideAction(action: LockedGuideAction) {
        when (action) {
            is LockedGuideAction.SelectCategory -> viewModel.selectCategory(action.category.id)
            is LockedGuideAction.OpenProgram -> selectedProgram = action.channel to action.program
            is LockedGuideAction.PlayChannel -> {
                viewModel.handoffOrClearForFullscreen(action.channel)
                onPlayChannel(
                    action.channel,
                    playerCategoryId,
                    playerIsVirtualCategory,
                    uiState.combinedProfileId,
                    action.returnRoute
                )
            }
            is LockedGuideAction.PlayArchive ->
                playArchive(action.channel, action.program, action.returnRoute)
        }
    }

    fun requestLockedGuideAction(action: LockedGuideAction) {
        pendingLockedAction = action
        pinError = null
        showPinDialog = true
    }

    // A stopped app keeps the guide composed, so the preview must be stopped here too. After a
    // hand-over to the full-screen player there is no preview left to clear.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.clearPreview()
    }
    DisposableEffect(viewModel) {
        onDispose { viewModel.clearPreview() }
    }

    val hasActivePreview = uiState.previewPlayerEngine != null
    DisposableEffect(hasActivePreview) {
        val window = (context as? android.app.Activity)?.window
        if (hasActivePreview) {
            window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (hasActivePreview) {
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    LaunchedEffect(initialCategoryId, initialAnchorTime, initialFavoritesOnly, initialChannelId) {
        viewModel.applyNavigationContext(
            categoryId = initialCategoryId,
            anchorTime = initialAnchorTime,
            favoritesOnly = initialFavoritesOnly,
            channelId = initialChannelId
        )
    }

    val programTarget by viewModel.programTarget.collectAsStateWithLifecycle()
    // After the first rows are up, so that closing the details lands on the channel's row.
    LaunchedEffect(programTarget, uiState.isInitialLoading) {
        val target = programTarget ?: return@LaunchedEffect
        if (uiState.isInitialLoading) return@LaunchedEffect
        if (target.isLocked) {
            requestLockedGuideAction(LockedGuideAction.OpenProgram(target.channel, target.program))
        } else {
            selectedProgram = target.channel to target.program
        }
        viewModel.onProgramTargetOpened()
    }

    uiState.recordingMessage?.let { message ->
        LaunchedEffect(message) {
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearRecordingMessage()
        }
    }
    uiState.reminderMessage?.let { message ->
        LaunchedEffect(message) {
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
            viewModel.clearReminderMessage()
        }
    }

    uiState.pendingRecordingConflict?.let { conflict ->
        val replaceFocusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { replaceFocusRequester.requestFocusSafely() }
        com.streamvault.core.ui.components.dialogs.AppAlertDialog(
            onDismissRequest = { viewModel.dismissRecordingConflict() },
            title = {
                androidx.compose.material3.Text(
                    text = stringResource(R.string.epg_recording_conflict_title),
                    color = com.streamvault.core.ui.theme.OnSurface
                )
            },
            text = {
                val conflictNames = conflict.conflictingItems.joinToString(", ") {
                    it.programTitle ?: it.channelName
                }
                androidx.compose.material3.Text(
                    text = stringResource(R.string.epg_recording_conflict_body, conflict.programTitle, conflictNames),
                    color = com.streamvault.core.ui.theme.TextSecondary
                )
            },
            confirmButton = {
                // The one primary CTA of this dialog; it holds initial focus.
                TvPrimaryButton(
                    onClick = {
                        notificationPermissionGate.runRecordingAction {
                            viewModel.forceScheduleRecording()
                        }
                    },
                    modifier = Modifier.focusRequester(replaceFocusRequester)
                ) {
                    Text(text = stringResource(R.string.epg_recording_conflict_replace))
                }
            },
            dismissButton = {
                TvTertiaryButton(onClick = { viewModel.dismissRecordingConflict() }) {
                    Text(text = stringResource(R.string.epg_recording_conflict_cancel))
                }
            },
            containerColor = com.streamvault.core.ui.theme.SurfaceElevated,
            titleContentColor = com.streamvault.core.ui.theme.OnSurface,
            textContentColor = com.streamvault.core.ui.theme.TextSecondary
        )
    }

    LaunchedEffect(uiState.channels, uiState.programsByChannel) {
        val resolvedFocus = resolveLiveGuideFocus(
            channels = uiState.channels,
            programsByChannel = uiState.programsByChannel,
            focusedChannel = focusedChannel,
            focusedProgram = focusedProgram,
            now = System.currentTimeMillis()
        )
        focusedChannel = resolvedFocus.channel
        focusedProgram = resolvedFocus.program
    }

    val contentMessage = when {
        uiState.error != null -> LiveGuideContentMessage(
            title = when (uiState.error) {
                EpgViewModel.NO_ACTIVE_PROVIDER -> stringResource(R.string.epg_no_provider)
                else -> stringResource(R.string.epg_error)
            },
            subtitle = when (uiState.error) {
                EpgViewModel.NO_ACTIVE_PROVIDER -> null
                else -> stringResource(R.string.epg_retry_hint)
            },
            actionLabel = if (uiState.error == EpgViewModel.NO_ACTIVE_PROVIDER) {
                null
            } else {
                stringResource(R.string.epg_retry)
            },
            onAction = if (uiState.error == EpgViewModel.NO_ACTIVE_PROVIDER) null else viewModel::refresh
        )

        uiState.channels.isEmpty() -> LiveGuideContentMessage(
            title = when {
                uiState.programSearchQuery.isNotBlank() ->
                    stringResource(R.string.epg_no_search_results)
                uiState.totalChannelCount == 0 && uiState.selectedCategoryId != ChannelRepository.ALL_CHANNELS_ID ->
                    stringResource(R.string.epg_no_channels_in_category)
                uiState.totalChannelCount == 0 ->
                    stringResource(R.string.epg_no_data)
                else ->
                    stringResource(R.string.epg_no_scheduled_channels)
            },
            subtitle = when {
                uiState.programSearchQuery.isNotBlank() ->
                    stringResource(R.string.epg_search_empty_hint)
                uiState.totalChannelCount == 0 ->
                    stringResource(R.string.epg_filter_hint)
                uiState.showScheduledOnly ->
                    stringResource(R.string.epg_scheduled_only_hint)
                else ->
                    stringResource(R.string.epg_stale_warning)
            },
            actionLabel = when {
                uiState.programSearchQuery.isNotBlank() -> stringResource(R.string.epg_clear_search)
                uiState.canLoadMoreFilteredChannels -> stringResource(R.string.epg_load_more)
                else -> stringResource(R.string.epg_retry)
            },
            onAction = when {
                uiState.programSearchQuery.isNotBlank() -> viewModel::clearProgramSearch
                uiState.canLoadMoreFilteredChannels -> viewModel::loadMoreFilteredChannels
                else -> viewModel::refresh
            }
        )

        else -> null
    }

    scaffold(currentRoute, stringResource(R.string.nav_epg), stringResource(R.string.guide_shell_subtitle), topNavVisible) {
        if (currentAppLayout().isPhone) LiveEpgPhoneContent(
            uiState = uiState,
            contentMessage = contentMessage,
            selectedCategoryName = uiState.categories
                .firstOrNull { it.id == uiState.selectedCategoryId }
                ?.localizedName()
                ?: stringResource(R.string.epg_filter_short),
            onOpenCategoryPicker = { showCategoryPicker = true },
            onOpenSearch = { showSearchOverlay = true },
            onOpenOptions = { showGuideOptions = true },
            // Same lock check and hand-off as "Watch Live" in the programme dialog; there is no preview pane to start.
            onPlayChannel = { channel ->
                if (isGuideChannelLocked(channel, categoriesById, uiState.parentalControlLevel, unlockedByProvider)) {
                    requestLockedGuideAction(LockedGuideAction.PlayChannel(channel, returnRoute))
                } else {
                    viewModel.handoffOrClearForFullscreen(channel)
                    onPlayChannel(
                        channel,
                        playerCategoryId,
                        playerIsVirtualCategory,
                        uiState.combinedProfileId,
                        returnRoute
                    )
                }
            },
            onProgramClick = { channel, program ->
                if (isGuideChannelLocked(channel, categoriesById, uiState.parentalControlLevel, unlockedByProvider)) {
                    requestLockedGuideAction(LockedGuideAction.OpenProgram(channel, program))
                } else {
                    selectedProgram = channel to program
                }
            },
            onJumpToNow = viewModel::jumpToNow,
            onJumpToDay = viewModel::jumpToDay,
            onRefresh = viewModel::refresh,
            onRequestMoreChannels = viewModel::requestMoreChannels,
            onRequestChannelWindow = viewModel::requestChannelWindow,
            onVisibleChannelsChanged = viewModel::ensureProgrammesForChannels,
            initialChannelId = initialChannelId
        ) else LiveGuideContent(
            modifier = Modifier.fillMaxSize(),
            isInitialLoading = uiState.isInitialLoading,
            contentMessage = contentMessage,
            channels = uiState.channels,
            favoriteChannelIds = uiState.favoriteChannelIds,
            programsByChannel = uiState.programsByChannel,
            guideWindowStart = uiState.guideWindowStart,
            guideWindowEnd = uiState.guideWindowEnd,
            density = uiState.selectedDensity,
            selectedCategoryName = uiState.categories
                .firstOrNull { it.id == uiState.selectedCategoryId }
                ?.localizedName()
                ?: stringResource(R.string.epg_filter_short),
            isRefreshing = uiState.isRefreshing,
            previewPlayerEngine = uiState.previewPlayerEngine,
            isPreviewLoading = uiState.isPreviewLoading,
            focusedChannel = focusedChannel,
            focusedProgram = focusedProgram,
            focusCategoryId = uiState.selectedCategoryId,
            focusRestoreGeneration = uiState.focusRestoreGeneration,
            initialFocusedChannelId = if (pendingFocusRestore) uiState.previewChannelId else
                savedFocusedChannelId.takeIf { savedFocusCategoryId == uiState.selectedCategoryId }
                    ?: initialChannelId.takeIf { savedFocusedChannelId == null },
            hasMoreChannels = uiState.hasMoreChannels,
            loadedChannelCount = uiState.loadedChannelCount,
            isLoadingMoreChannels = uiState.isLoadingMoreChannels,
            labels = LiveGuideContentLabels(
                loading = stringResource(R.string.epg_loading),
                preview = LiveGuidePreviewLabels(
                    title = stringResource(R.string.epg_title),
                    placeholderTitle = stringResource(R.string.live_preview_placeholder_title),
                    noSchedule = stringResource(R.string.epg_no_schedule)
                ),
                toolbar = LiveGuideToolbarLabels(
                    jumpNow = stringResource(R.string.epg_jump_now),
                    search = stringResource(R.string.epg_search_label),
                    options = stringResource(R.string.epg_options_short)
                ),
                grid = LiveGuideGridLabels(
                    noSchedule = stringResource(R.string.epg_no_schedule_short),
                    archiveBadge = stringResource(R.string.player_archive_badge),
                    favoriteBadge = stringResource(R.string.epg_favorite_badge)
                )
            ),
            onOpenCategoryPicker = { showCategoryPicker = true },
            onJumpToNow = viewModel::jumpToNow,
            onOpenSearch = { showSearchOverlay = true },
            onOpenOptions = { showGuideOptions = true },
            onGuideInteract = { topNavVisible = true },
            onChannelClick = { channel ->
                if (isGuideChannelLocked(channel, categoriesById, uiState.parentalControlLevel, unlockedByProvider)) {
                    requestLockedGuideAction(LockedGuideAction.PlayChannel(channel, returnRoute))
                } else if (uiState.previewChannelId == channel.id) {
                    viewModel.handoffOrClearForFullscreen(channel)
                    onPlayChannel(
                        channel,
                        playerCategoryId,
                        playerIsVirtualCategory,
                        uiState.combinedProfileId,
                        returnRoute
                    )
                } else {
                    if (selectionFollowsTap) {
                        val tapped = resolveLiveGuideFocus(
                            channels = uiState.channels,
                            programsByChannel = uiState.programsByChannel,
                            focusedChannel = channel,
                            focusedProgram = null,
                            now = System.currentTimeMillis()
                        )
                        focusedChannel = tapped.channel
                        focusedProgram = tapped.program
                    }
                    viewModel.previewChannel(channel)
                }
            },
            onChannelLongClick = { channel, currentProgram ->
                topNavVisible = false
                if (isGuideChannelLocked(channel, categoriesById, uiState.parentalControlLevel, unlockedByProvider)) {
                    requestLockedGuideAction(LockedGuideAction.PlayChannel(channel, returnRoute))
                } else {
                    val program = currentProgram ?: run {
                        val now = System.currentTimeMillis()
                        Program(
                            channelId = channel.id.toString(),
                            title = channel.name,
                            startTime = now,
                            endTime = now + 60L * 60L * 1000L
                        )
                    }
                    scope.launch {
                        kotlinx.coroutines.delay(350)
                        selectedProgram = channel to program
                    }
                }
            },
            onProgramClick = { channel, program ->
                topNavVisible = false
                if (isGuideChannelLocked(channel, categoriesById, uiState.parentalControlLevel, unlockedByProvider)) {
                    requestLockedGuideAction(LockedGuideAction.OpenProgram(channel, program))
                } else {
                    selectedProgram = channel to program
                }
            },
            onChannelFocused = { channel, currentProgram, isFirstRow ->
                topNavVisible = isFirstRow
                savedFocusedChannelId = channel.id
                savedFocusCategoryId = uiState.selectedCategoryId
                focusedChannel = channel
                focusedProgram = currentProgram
            },
            onProgramFocused = { channel, program, isFirstRow ->
                topNavVisible = isFirstRow
                savedFocusedChannelId = channel.id
                savedFocusCategoryId = uiState.selectedCategoryId
                focusedChannel = channel
                focusedProgram = program
            },
            onRequestMoreChannels = viewModel::requestMoreChannels,
            onRequestChannelWindow = viewModel::requestChannelWindow,
            onVisibleChannelsChanged = viewModel::ensureProgrammesForChannels
        )
    }

    if (showCategoryPicker) {
        LiveGuideCategoryPickerDialog(
            categories = uiState.categories,
            selectedCategoryId = uiState.selectedCategoryId,
            labels = LiveGuideCategoryPickerLabels(
                title = stringResource(R.string.epg_filter_label),
                cancel = stringResource(R.string.settings_cancel),
                searchLabel = stringResource(R.string.epg_search_label),
                searchPlaceholder = stringResource(R.string.epg_search_placeholder),
                clearSearch = stringResource(R.string.epg_clear_search),
                parentalControl = stringResource(R.string.settings_parental_control),
                matchesCount = { count -> context.resources.getQuantityString(R.plurals.epg_picker_matches_count, count, count) },
                channelCount = { count -> context.resources.getQuantityString(R.plurals.epg_picker_channels_count, count, count) },
                jumpNow = stringResource(R.string.epg_jump_now)
            ),
            isCategoryLocked = { category -> isGuideCategoryLocked(category, uiState.parentalControlLevel) },
            onDismiss = { showCategoryPicker = false },
            onCategorySelected = { category ->
                showCategoryPicker = false
                if (isGuideCategoryLocked(category, uiState.parentalControlLevel)) {
                    requestLockedGuideAction(LockedGuideAction.SelectCategory(category))
                } else {
                    viewModel.selectCategory(category.id)
                }
            }
        )
    }

    if (showSearchOverlay) {
        LiveGuideSearchOverlay(
            query = uiState.programSearchQuery,
            labels = LiveGuideSearchOverlayLabels(
                title = stringResource(R.string.epg_search_label),
                apply = stringResource(R.string.epg_search_apply),
                clearAndClose = stringResource(R.string.epg_clear_search_close),
                searchPlaceholder = stringResource(R.string.epg_search_placeholder),
                clear = stringResource(R.string.epg_clear_search)
            ),
            onQueryChange = viewModel::updateProgramSearchQuery,
            onClear = viewModel::clearProgramSearch,
            onDismiss = {
                showSearchOverlay = false
            }
        )
    }

    if (showGuideOptions) {
        LiveGuideOptionsOverlay(
            selectedDayStart = liveGuideOptionsDayStart(uiState.guideWindowStart, EpgViewModel.LOOKBACK_MS),
            selectedMode = uiState.selectedChannelMode,
            selectedDensity = uiState.selectedDensity,
            showScheduledOnly = uiState.showScheduledOnly,
            showFavoritesOnly = uiState.showFavoritesOnly,
            controlLabels = LiveGuideControlLabels(
                time = LiveGuideTimeControlLabels(
                    section = stringResource(R.string.epg_time_controls),
                    previousDay = stringResource(R.string.epg_previous_day),
                    pageBack = stringResource(R.string.epg_page_back),
                    jumpBackHalfHour = stringResource(R.string.epg_jump_back_half_hour),
                    jumpBack = stringResource(R.string.epg_jump_back),
                    jumpNow = stringResource(R.string.epg_jump_now),
                    jumpForwardHalfHour = stringResource(R.string.epg_jump_forward_half_hour),
                    jumpForward = stringResource(R.string.epg_jump_forward),
                    pageForward = stringResource(R.string.epg_page_forward),
                    jumpPrimeTime = stringResource(R.string.epg_jump_prime_time),
                    jumpTomorrow = stringResource(R.string.epg_jump_tomorrow),
                    nextDay = stringResource(R.string.epg_next_day)
                ),
                day = LiveGuideDayLabels(
                    section = stringResource(R.string.epg_day_selector_label),
                    yesterday = stringResource(R.string.epg_day_yesterday),
                    today = stringResource(R.string.epg_day_today),
                    tomorrow = stringResource(R.string.epg_day_tomorrow)
                ),
                mode = LiveGuideModeLabels(
                    title = stringResource(R.string.epg_mode_label),
                    subtitle = stringResource(R.string.epg_mode_subtitle),
                    all = stringResource(R.string.epg_mode_all),
                    allHint = stringResource(R.string.epg_mode_all_hint),
                    anchored = stringResource(R.string.epg_mode_anchored),
                    anchoredHint = stringResource(R.string.epg_mode_anchored_hint),
                    archiveReady = stringResource(R.string.epg_mode_archive),
                    archiveReadyHint = stringResource(R.string.epg_mode_archive_hint)
                ),
                density = LiveGuideDensityLabels(
                    title = stringResource(R.string.epg_density_label),
                    subtitle = stringResource(R.string.epg_density_subtitle),
                    compact = stringResource(R.string.epg_density_compact),
                    compactHint = stringResource(R.string.epg_density_compact_hint),
                    comfortable = stringResource(R.string.epg_density_comfortable),
                    comfortableHint = stringResource(R.string.epg_density_comfortable_hint),
                    cinematic = stringResource(R.string.epg_density_cinematic),
                    cinematicHint = stringResource(R.string.epg_density_cinematic_hint)
                ),
                viewOptions = LiveGuideViewOptionsLabels(
                    title = stringResource(R.string.epg_view_options_label),
                    scheduledOnlyOn = stringResource(R.string.epg_view_scheduled_only_on),
                    scheduledOnlyOff = stringResource(R.string.epg_view_scheduled_only_off),
                    scheduledOnlyHint = stringResource(R.string.epg_view_scheduled_only_hint)
                ),
                favorites = LiveGuideFavoritesLabels(
                    title = stringResource(R.string.epg_favorites_filter_title),
                    subtitle = stringResource(R.string.epg_favorites_filter_subtitle),
                    all = stringResource(R.string.epg_favorites_filter_all),
                    allHint = stringResource(R.string.epg_favorites_filter_all_hint),
                    favorites = stringResource(R.string.epg_favorites_filter_favorites),
                    favoritesHint = stringResource(R.string.epg_favorites_filter_favorites_hint)
                )
            ),
            labels = LiveGuideOptionsLabels(
                title = stringResource(R.string.epg_options_short),
                showAppNavigation = stringResource(R.string.epg_show_app_navigation),
                cancel = stringResource(R.string.settings_cancel),
                refreshGuide = stringResource(R.string.epg_refresh_guide)
            ),
            onDismiss = { showGuideOptions = false },
            onShowAppNavigation = {
                topNavVisible = true
                showGuideOptions = false
            },
            onJumpToPreviousDay = viewModel::jumpToPreviousDay,
            onPageBackward = viewModel::pageBackward,
            onJumpBackwardHalfHour = viewModel::jumpBackwardHalfHour,
            onJumpBackward = viewModel::jumpBackward,
            onJumpToNow = viewModel::jumpToNow,
            onJumpForwardHalfHour = viewModel::jumpForwardHalfHour,
            onJumpForward = viewModel::jumpForward,
            onPageForward = viewModel::pageForward,
            onJumpToPrimeTime = viewModel::jumpToPrimeTime,
            onJumpToTomorrow = viewModel::jumpToTomorrow,
            onJumpToNextDay = viewModel::jumpToNextDay,
            onDaySelected = viewModel::jumpToDay,
            onModeSelected = viewModel::selectChannelMode,
            onDensitySelected = viewModel::selectDensity,
            onToggleScheduledOnly = viewModel::toggleScheduledOnly,
            onToggleFavoritesOnly = viewModel::toggleFavoritesOnly,
            onRefresh = viewModel::refresh
        )
    }

    if (showPinDialog) {
        PinDialog(
            title = stringResource(R.string.pin_dialog_title),
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = {
                showPinDialog = false
                pinError = null
                pendingLockedAction = null
            },
            onPinEntered = { pin ->
                scope.launch {
                    if (viewModel.verifyPin(pin)) {
                        val action = pendingLockedAction
                        val lockedCategoryId = when (action) {
                            is LockedGuideAction.SelectCategory -> action.category.id
                            is LockedGuideAction.OpenProgram -> action.channel.categoryId
                            is LockedGuideAction.PlayChannel -> action.channel.categoryId
                            is LockedGuideAction.PlayArchive -> action.channel.categoryId
                            null -> null
                        }
                        lockedCategoryId?.let(viewModel::unlockCategory)
                        showPinDialog = false
                        pinError = null
                        pendingLockedAction = null
                        action?.let(::executeLockedGuideAction)
                    } else {
                        pinError = parentalPinRejectedMessage(
                            context,
                            viewModel.explainRejectedPin(),
                            incorrectPinMessage
                        )
                    }
                }
            },
            error = pinError
        )
    }

    val dialogState = selectedProgram
    if (dialogState != null) {
        LiveGuideNowProvider {
            val (channel, program) = dialogState
            val reminderProviderId = program.providerId.takeIf { it > 0L } ?: channel.providerId
            val canAdjustEpgMatch by produceState(false, channel.providerId) {
                value = viewModel.canAdjustEpgMatch(channel.providerId)
            }
            LaunchedEffect(channel.id, reminderProviderId, program.channelId, program.title, program.startTime) {
                viewModel.loadProgramReminderState(channel, program)
            }
            val reminderStateMatches = programReminderUiState.matches(
                providerId = reminderProviderId,
                channelId = program.channelId,
                programTitle = program.title,
                programStartTime = program.startTime
            )
            val reminderButtonLabel = if (
                reminderProviderId > 0L &&
                program.channelId.isNotBlank() &&
                program.startTime > currentLiveGuideNow() + 60_000L
            ) {
                when {
                    reminderStateMatches && programReminderUiState.isLoading ->
                        stringResource(R.string.epg_program_reminder_loading)
                    reminderStateMatches && programReminderUiState.isScheduled ->
                        stringResource(R.string.epg_program_reminder_cancel)
                    else -> stringResource(R.string.epg_program_reminder_set)
                }
            } else {
                null
            }
            val guideNow = currentLiveGuideNow()
            val canWatchArchive = channel.isArchivePlayable(program, guideNow)
            LiveCompactGuideProgramDialog(
                channel = channel,
                program = program,
                providerLabel = uiState.providerSourceLabel,
                now = guideNow,
                labels = LiveCompactGuideProgramLabels(
                    noInfo = stringResource(R.string.epg_no_info),
                    watchLive = stringResource(R.string.epg_watch_live),
                    watchArchive = stringResource(R.string.epg_watch_archive),
                    scheduleRecording = stringResource(R.string.epg_schedule_recording),
                    scheduleDailyRecording = stringResource(R.string.epg_schedule_daily_recording),
                    scheduleWeeklyRecording = stringResource(R.string.epg_schedule_weekly_recording),
                    detailsShow = stringResource(R.string.epg_program_details_show),
                    detailsHide = stringResource(R.string.epg_program_details_hide),
                    cancel = stringResource(R.string.settings_cancel),
                    adjustEpgMatch = stringResource(R.string.epg_override_manage)
                ),
                onDismiss = { selectedProgram = null },
                onWatchLive = {
                    selectedProgram = null
                    if (isGuideChannelLocked(channel, categoriesById, uiState.parentalControlLevel, unlockedByProvider)) {
                        requestLockedGuideAction(LockedGuideAction.PlayChannel(channel, returnRoute))
                    } else {
                        viewModel.handoffOrClearForFullscreen(channel)
                        onPlayChannel(
                            channel,
                            playerCategoryId,
                            playerIsVirtualCategory,
                            uiState.combinedProfileId,
                            returnRoute
                        )
                    }
                },
                onWatchArchive = if (canWatchArchive) {
                    {
                        selectedProgram = null
                        if (isGuideChannelLocked(channel, categoriesById, uiState.parentalControlLevel, unlockedByProvider)) {
                            requestLockedGuideAction(LockedGuideAction.PlayArchive(channel, program, returnRoute))
                        } else {
                            playArchive(channel, program, returnRoute)
                        }
                    }
                } else {
                    null
                },
                reminderButtonLabel = reminderButtonLabel,
                onToggleReminder = reminderButtonLabel?.let {
                    {
                        if (reminderStateMatches && programReminderUiState.isScheduled) {
                            viewModel.toggleProgramReminder(channel, program)
                        } else {
                            notificationPermissionGate.runReminderAction {
                                viewModel.toggleProgramReminder(channel, program)
                            }
                        }
                    }
                },
                onScheduleRecording = if (channel.streamUrl.isNotBlank() && program.endTime > currentLiveGuideNow()) {
                    {
                        exactAlarmGate.runScheduleAction {
                            notificationPermissionGate.runRecordingAction {
                                viewModel.scheduleRecording(channel, program)
                            }
                        }
                    }
                } else {
                    null
                },
                onScheduleDailyRecording = if (channel.streamUrl.isNotBlank() && program.endTime > currentLiveGuideNow()) {
                    {
                        exactAlarmGate.runScheduleAction {
                            notificationPermissionGate.runRecordingAction {
                                viewModel.scheduleRecording(channel, program, com.streamvault.domain.model.RecordingRecurrence.DAILY)
                            }
                        }
                    }
                } else {
                    null
                },
                onScheduleWeeklyRecording = if (channel.streamUrl.isNotBlank() && program.endTime > currentLiveGuideNow()) {
                    {
                        exactAlarmGate.runScheduleAction {
                            notificationPermissionGate.runRecordingAction {
                                viewModel.scheduleRecording(channel, program, com.streamvault.domain.model.RecordingRecurrence.WEEKLY)
                            }
                        }
                    }
                } else {
                    null
                },
                onAdjustEpgMatch = channel.takeIf { it.providerId > 0L && canAdjustEpgMatch }?.let {
                    {
                        selectedProgram = null
                        viewModel.openEpgOverride(channel)
                    }
                }
            )
        }
    }

    val overrideChannel = overrideUiState.channel
    if (overrideChannel != null) {
        LiveGuideEpgOverrideDialog(
            channel = overrideChannel,
            currentMapping = overrideUiState.currentMapping,
            searchQuery = overrideUiState.searchQuery,
            candidates = overrideUiState.candidates,
            isLoading = overrideUiState.isLoading,
            isSaving = overrideUiState.isSaving,
            error = overrideUiState.error,
            labels = LiveGuideEpgOverrideLabels(
                title = stringResource(R.string.epg_override_title),
                currentLabel = stringResource(R.string.epg_override_current_label),
                unknownValue = stringResource(R.string.epg_program_unknown_value),
                currentNone = stringResource(R.string.epg_override_current_none),
                currentManualFormat = stringResource(R.string.epg_override_current_manual),
                currentProviderFormat = stringResource(R.string.epg_override_current_provider),
                currentExternalFormat = stringResource(R.string.epg_override_current_external),
                searchPlaceholder = stringResource(R.string.epg_override_search_placeholder),
                noCandidates = stringResource(R.string.epg_override_no_candidates),
                noSearchResults = stringResource(R.string.epg_override_no_search_results),
                selectedBadge = stringResource(R.string.epg_override_selected_badge),
                clear = stringResource(R.string.epg_override_clear),
                cancel = stringResource(R.string.settings_cancel)
            ),
            onDismiss = viewModel::dismissEpgOverride,
            onQueryChange = viewModel::updateEpgOverrideSearch,
            onCandidateSelected = viewModel::applyEpgOverride,
            onClearOverride = viewModel::clearEpgOverride
        )
    }
}

@Composable
private fun GuideProgramMetadataRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = OnSurfaceDim
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = OnSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GuideStatusCard(
    isArchiveReady: Boolean,
    providerCatchUpSupported: Boolean,
    isGuideStale: Boolean
) {
    Surface(
        shape = BrowseShapes.Control,
        colors = SurfaceDefaults.colors(containerColor = SurfaceHighlight)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.epg_program_status_title),
                style = MaterialTheme.typography.titleSmall,
                color = OnSurface
            )
            Text(
                text = when {
                    isArchiveReady -> stringResource(R.string.epg_archive_ready_hint)
                    providerCatchUpSupported -> stringResource(R.string.epg_archive_provider_hint)
                    else -> stringResource(R.string.epg_archive_unavailable_hint)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (isArchiveReady) BrowseColors.TextPrimary else BrowseColors.TextSecondary
            )
            if (isGuideStale) {
                Text(
                    text = stringResource(R.string.epg_archive_stale_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim
                )
            }
        }
    }
}

@Composable
private fun GuideProviderTroubleshootingCard(
    summary: String,
    channel: Channel,
    program: Program,
    isGuideStale: Boolean
) {
    Surface(
        shape = BrowseShapes.Control,
        colors = SurfaceDefaults.colors(containerColor = SurfaceHighlight.copy(alpha = 0.85f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.epg_provider_troubleshooting_title),
                style = MaterialTheme.typography.titleSmall,
                color = OnSurface
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                color = OnSurface
            )
            val archiveCapability = channel.archivePlaybackCapability()
            val channelReason = when {
                !archiveCapability.advertisedByProvider && !program.hasArchive ->
                    stringResource(R.string.epg_provider_troubleshooting_no_archive)
                !archiveCapability.canBuildReplayCandidate ->
                    stringResource(R.string.epg_provider_troubleshooting_incomplete_metadata)
                archiveCapability.mechanism == ArchiveReplayMechanism.XTREAM_STREAM_ID ->
                    stringResource(R.string.epg_provider_troubleshooting_xtream_ready)
                archiveCapability.mechanism == ArchiveReplayMechanism.STALKER_ARCHIVE_TOKEN ->
                    stringResource(R.string.epg_provider_troubleshooting_stalker_ready)
                archiveCapability.mechanism == ArchiveReplayMechanism.M3U_TEMPLATE ->
                    stringResource(R.string.epg_provider_troubleshooting_m3u_best_effort)
                else ->
                    stringResource(R.string.epg_provider_troubleshooting_ready)
            }
            Text(
                text = channelReason,
                style = MaterialTheme.typography.bodySmall,
                color = if (archiveCapability.canBuildReplayCandidate) BrowseColors.TextPrimary else BrowseColors.TextSecondary
            )
            if (isGuideStale) {
                Text(
                    text = stringResource(R.string.epg_provider_troubleshooting_stale),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim
                )
            }
        }
    }
}

internal fun isGuideCategoryLocked(category: Category, parentalControlLevel: Int): Boolean =
    isLiveGuideCategoryLocked(category, parentalControlLevel)

private fun isGuideChannelLocked(
    channel: Channel,
    categoriesById: Map<Long, Category>,
    parentalControlLevel: Int,
    unlockedByProvider: Map<Long, Set<Long>>
): Boolean = isLiveGuideChannelLocked(
    channel, categoriesById, parentalControlLevel, unlockedByProvider[channel.providerId].orEmpty()
)


