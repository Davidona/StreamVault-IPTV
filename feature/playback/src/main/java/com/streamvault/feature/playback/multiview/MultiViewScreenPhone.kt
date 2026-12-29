package com.streamvault.feature.playback.multiview

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.sheets.AppActionSheet
import com.streamvault.core.ui.components.sheets.AppSheetAction
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppShapes
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.layout.AppLayout
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.phone.PlayerPhoneIconButton
import com.streamvault.feature.playback.player.phone.playerPhoneSafeArea
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerRenderSurfaceType
import com.streamvault.player.PlayerSurfaceResizeMode
import com.streamvault.player.ui.PlayerRenderView

private const val SlotAspectRatio = 16f / 9f

/** Selection ring on the tile whose audio the viewer picked (a ring plus the speaker badge, never colour alone). */
private val SelectionRingWidth = 3.dp

/** Height of an empty "add channel" tile in the upright column: a row, not a video-shaped hole. */
private val CompactEmptyHeight = 72.dp

private val TileIconSize = 24.dp
private val BadgeIconSize = 16.dp
private val SpinnerSize = 32.dp
private val SpinnerStroke = 2.dp

/** Room kept clear on each side of a tile's status text for the 48dp "more" button. */
private val TileChromeInset = 56.dp

/**
 * Phone and upright-tablet layout of multi-view. Same view model, same state and same calls as the television
 * screen: tapping a tile plays the part of D-pad focus ([MultiViewViewModel.setFocus] moves the audio), and the
 * actions the television HUD offers for the focused slot are in each tile's "more" sheet and in the controls sheet.
 *
 * [visibleSlots] is the list the television screen would lay out (only the occupied slots when "centre two" applies).
 */
@Composable
internal fun MultiViewScreenPhone(
    uiState: MultiViewUiState,
    visibleSlots: List<MultiViewSlot>,
    viewModel: MultiViewViewModel,
    onBack: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    var showPicker by remember { mutableStateOf(false) }
    var showControlsSheet by remember { mutableStateOf(false) }
    var moreSlotIndex by remember { mutableStateOf<Int?>(null) }

    BackHandler(enabled = showPicker) {
        if (uiState.pickerState.selectedCategory != null) {
            viewModel.backToPickerCategories()
        } else {
            showPicker = false
            viewModel.resetPicker()
        }
    }

    val openPicker: () -> Unit = {
        viewModel.openReplacementPicker()
        showPicker = true
    }
    val onSelect: (Int) -> Unit = { index -> viewModel.setFocus(index) }
    // The replace, remove and pin calls act on the selected slot, so selecting first makes them act on this tile.
    val onAdd: (Int) -> Unit = { index ->
        viewModel.setFocus(index)
        openPicker()
    }
    val onMore: (Int) -> Unit = { index ->
        viewModel.setFocus(index)
        moreSlotIndex = index
    }
    val onOpenControls: () -> Unit = { showControlsSheet = true }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (currentAppLayout() == AppLayout.PhoneLandscape) {
            LandscapeBody(
                uiState = uiState,
                visibleSlots = visibleSlots,
                onBack = onBack,
                onOpenControls = onOpenControls,
                onSelect = onSelect,
                onAdd = onAdd,
                onMore = onMore,
            )
        } else {
            UprightBody(
                uiState = uiState,
                visibleSlots = visibleSlots,
                onBack = onBack,
                onOpenControls = onOpenControls,
                onSelect = onSelect,
                onAdd = onAdd,
                onMore = onMore,
            )
        }
    }

    if (showPicker) {
        ReplaceSlotDialog(
            pickerState = uiState.pickerState,
            parentalControlLevel = uiState.parentalControlLevel,
            onDismiss = {
                showPicker = false
                viewModel.resetPicker()
            },
            onSelectCategory = viewModel::selectPickerCategory,
            onBackToCategories = viewModel::backToPickerCategories,
            onUpdateSearch = viewModel::updatePickerSearch,
            onVerifyPin = viewModel::verifyPin,
            onUnlockCategory = viewModel::unlockPickerCategory,
            isChannelLocked = viewModel::isPickerChannelLocked,
            onUnlockChannel = viewModel::unlockPickerChannel,
            onReplace = { channel ->
                viewModel.replaceFocusedSlot(channel)
                showPicker = false
                viewModel.resetPicker()
            }
        )
    }

    val moreIndex = moreSlotIndex
    val moreSlot = moreIndex?.let { uiState.slots.getOrNull(it) }
    if (moreIndex != null && moreSlot != null) {
        val isPinned = uiState.pinnedAudioSlotIndex == moreIndex
        val actions = listOfNotNull(
            if (moreSlot.hasError) {
                AppSheetAction(
                    label = stringResource(R.string.player_retry),
                    icon = Icons.Filled.Refresh,
                    onClick = viewModel::retryFocusedSlot,
                )
            } else {
                null
            },
            AppSheetAction(
                label = stringResource(R.string.multiview_replace_slot),
                icon = Icons.Filled.SwapHoriz,
                onClick = openPicker,
            ),
            if (isPinned) {
                AppSheetAction(
                    label = stringResource(R.string.multiview_audio_follow_focus),
                    icon = Icons.Filled.PushPin,
                    onClick = viewModel::clearPinnedAudio,
                )
            } else {
                AppSheetAction(
                    label = stringResource(R.string.multiview_pin_audio),
                    icon = Icons.Filled.PushPin,
                    enabled = !moreSlot.isEmpty && moreSlot.performanceBlockedReason == null,
                    onClick = viewModel::pinAudioToFocusedSlot,
                )
            },
            AppSheetAction(
                label = stringResource(R.string.multiview_remove_slot),
                icon = Icons.Filled.Delete,
                destructive = true,
                enabled = !moreSlot.isEmpty,
                onClick = viewModel::removeFocusedSlot,
            ),
        )
        AppActionSheet(
            title = moreSlot.title.ifBlank { stringResource(R.string.multiview_slot_label, moreIndex + 1) },
            actions = actions,
            onDismissRequest = { moreSlotIndex = null },
        )
    }

    if (showControlsSheet) {
        val actions = mutableListOf<AppSheetAction>()
        uiState.presets.forEach { preset ->
            actions += AppSheetAction(
                label = if (preset.isPopulated) {
                    stringResource(R.string.multiview_preset_label_count, preset.index + 1, preset.channelCount)
                } else {
                    stringResource(R.string.multiview_preset_label, preset.index + 1)
                },
                icon = Icons.Filled.Bookmark,
                onClick = { viewModel.loadPreset(preset.index) },
            )
            actions += AppSheetAction(
                label = stringResource(R.string.multiview_preset_save, preset.index + 1),
                icon = Icons.Filled.Save,
                onClick = { viewModel.saveCurrentAsPreset(preset.index) },
            )
        }
        val throttled = uiState.telemetry.throttledReason
        if (!throttled.isNullOrBlank()) {
            actions += AppSheetAction(
                label = stringResource(R.string.multiview_standby_active),
                icon = Icons.Filled.Schedule,
                supportingText = throttled,
                enabled = false,
                onClick = {},
            )
        }
        val policyLine = pluralStringResource(
            R.plurals.multiview_policy_summary,
            uiState.telemetry.activeSlotLimit,
            stringResource(uiState.performancePolicy.tier.labelRes()),
            uiState.telemetry.activeSlotLimit
        )
        AppActionSheet(
            title = stringResource(R.string.multiview_controls_title),
            subtitle = policyLine + "\n" + telemetryLine(uiState),
            actions = actions,
            onDismissRequest = { showControlsSheet = false },
        )
    }
}

@Composable
private fun telemetryLine(uiState: MultiViewUiState): String = stringResource(
    R.string.multiview_telemetry_snapshot,
    uiState.telemetry.activeSlots,
    uiState.telemetry.standbySlots,
    uiState.telemetry.bufferingSlots,
    uiState.telemetry.errorSlots
)

/** The slot whose audio plays: the pinned one, or the selected one when nothing is pinned. */
private fun isAudible(slot: MultiViewSlot, uiState: MultiViewUiState): Boolean =
    slot.isAudioPinned || (uiState.pinnedAudioSlotIndex == null && uiState.focusedSlotIndex == slot.index)

@Composable
private fun UprightBody(
    uiState: MultiViewUiState,
    visibleSlots: List<MultiViewSlot>,
    onBack: () -> Unit,
    onOpenControls: () -> Unit,
    onSelect: (Int) -> Unit,
    onAdd: (Int) -> Unit,
    onMore: (Int) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val columns = if (isRoomyPhoneLayout()) 2 else 1
    val rows = remember(visibleSlots, columns) { visibleSlots.chunked(columns) }

    Column(modifier = Modifier.fillMaxSize().playerPhoneSafeArea()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.xs, vertical = spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            PlayerPhoneIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.multiview_replace_back),
                onClick = onBack,
            )
            // The status text wraps instead of overflowing; the full policy and presets are in the controls sheet.
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                Text(
                    text = telemetryLine(uiState),
                    style = MaterialTheme.typography.labelMedium,
                    color = AppColors.OnGlassOverVideo,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val throttled = uiState.telemetry.throttledReason
                if (!throttled.isNullOrBlank()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = AppColors.OnGlassOverVideo,
                            modifier = Modifier.size(BadgeIconSize),
                        )
                        Text(
                            text = throttled,
                            style = MaterialTheme.typography.labelMedium,
                            color = AppColors.OnGlassOverVideo,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            PlayerPhoneIconButton(
                icon = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.multiview_controls_title),
                onClick = onOpenControls,
            )
        }

        FocusSafeLazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(horizontal = spacing.xs, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            fadeHeight = 0.dp,
        ) {
            items(rows.size, key = { rows[it].first().index }) { rowIndex ->
                val row = rows[rowIndex]
                val compactEmpty = row.all { it.isEmpty }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    row.forEach { slot ->
                        SlotTile(
                            slot = slot,
                            isSelected = uiState.focusedSlotIndex == slot.index,
                            isAudible = isAudible(slot, uiState),
                            onSelect = onSelect,
                            onAdd = onAdd,
                            onMore = onMore,
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (compactEmpty) Modifier.height(CompactEmptyHeight)
                                    else Modifier.aspectRatio(SlotAspectRatio)
                                ),
                        )
                    }
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun LandscapeBody(
    uiState: MultiViewUiState,
    visibleSlots: List<MultiViewSlot>,
    onBack: () -> Unit,
    onOpenControls: () -> Unit,
    onSelect: (Int) -> Unit,
    onAdd: (Int) -> Unit,
    onMore: (Int) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    // Cutout and system-bar insets are applied once here: no 72dp television gutters, and nothing under a notch.
    Row(modifier = Modifier.fillMaxSize().playerPhoneSafeArea()) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = spacing.xxs, vertical = spacing.xxs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            PlayerPhoneIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.multiview_replace_back),
                onClick = onBack,
            )
            PlayerPhoneIconButton(
                icon = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.multiview_controls_title),
                onClick = onOpenControls,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(spacing.xxs),
            contentAlignment = Alignment.Center,
        ) {
            @Composable
            fun Tile(slot: MultiViewSlot, modifier: Modifier) {
                SlotTile(
                    slot = slot,
                    isSelected = uiState.focusedSlotIndex == slot.index,
                    isAudible = isAudible(slot, uiState),
                    onSelect = onSelect,
                    onAdd = onAdd,
                    onMore = onMore,
                    modifier = modifier,
                )
            }

            when {
                visibleSlots.size == 1 -> Tile(visibleSlots.first(), Modifier.aspectRatio(SlotAspectRatio))
                visibleSlots.size == 2 -> Row(horizontalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                    visibleSlots.forEach { slot ->
                        Tile(slot, Modifier.weight(1f).aspectRatio(SlotAspectRatio))
                    }
                }
                else -> Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    visibleSlots.chunked(2).forEach { row ->
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                        ) {
                            row.forEach { slot ->
                                Tile(slot, Modifier.weight(1f).fillMaxHeight())
                            }
                            if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlotTile(
    slot: MultiViewSlot,
    isSelected: Boolean,
    isAudible: Boolean,
    onSelect: (Int) -> Unit,
    onAdd: (Int) -> Unit,
    onMore: (Int) -> Unit,
    modifier: Modifier,
) {
    val shape = LocalAppShapes.current.xSmall
    val tileColors = ClickableSurfaceDefaults.colors(
        containerColor = MultiViewSlotFill,
        contentColor = AppColors.OnGlassOverVideo,
        focusedContainerColor = MultiViewSlotFill,
        focusedContentColor = AppColors.OnGlassOverVideo,
        pressedContainerColor = MultiViewSlotFill,
        pressedContentColor = AppColors.OnGlassOverVideo,
    )
    // No scale: a scaled surface would resize a decoder's video surface on every press.
    val tileScale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f)

    if (slot.isEmpty) {
        val spacing = LocalAppSpacing.current
        TvClickableSurface(
            onClick = { onAdd(slot.index) },
            modifier = modifier,
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = tileColors,
            border = ClickableSurfaceDefaults.border(),
            scale = tileScale,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = spacing.sm),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(TileIconSize),
                )
                Spacer(modifier = Modifier.width(spacing.xs))
                Text(
                    text = stringResource(R.string.multiview_empty_slot),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }

    TvClickableSurface(
        onClick = { onSelect(slot.index) },
        modifier = modifier
            .then(
                if (isSelected) Modifier.border(SelectionRingWidth, AppColors.FocusOverVideo, shape)
                else Modifier
            )
            .semantics { this.selected = isSelected },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = tileColors,
        border = ClickableSurfaceDefaults.border(),
        scale = tileScale,
    ) {
        SlotTileBody(slot = slot, isAudible = isAudible, onMore = onMore)
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.SlotTileBody(
    slot: MultiViewSlot,
    isAudible: Boolean,
    onMore: (Int) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val pillShape = LocalAppShapes.current.pill

    when {
        slot.isLoading -> {
            CircularProgressIndicator(
                color = AppColors.OnGlassOverVideo,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(SpinnerSize),
                strokeWidth = SpinnerStroke,
            )
        }

        slot.hasError -> TileStatus(
            icon = Icons.Filled.Warning,
            title = stringResource(R.string.multiview_stream_error),
            detail = slot.errorMessage,
        )

        !slot.performanceBlockedReason.isNullOrBlank() -> TileStatus(
            icon = Icons.Filled.Schedule,
            title = stringResource(R.string.multiview_policy_blocked),
            detail = slot.performanceBlockedReason,
        )

        else -> {
            val engine = slot.playerEngine
            if (engine != null) {
                PlayerRenderView(
                    playerEngine = engine,
                    resizeMode = PlayerSurfaceResizeMode.FILL,
                    surfaceType = PlayerRenderSurfaceType.SURFACE_VIEW,
                    modifier = Modifier.fillMaxSize(),
                    configureView = {
                        isFocusable = false
                        isFocusableInTouchMode = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                )
            }
            val playbackState = slot.playerEngine?.playbackState?.collectAsStateWithLifecycle()
            if (playbackState?.value == PlaybackState.BUFFERING) {
                // Its own small dark disc: the spinner stays readable on any frame without a layer over the tile.
                CircularProgressIndicator(
                    color = AppColors.OnGlassOverVideo,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(AppColors.GlassOverVideo, pillShape)
                        .padding(spacing.xs)
                        .size(TileIconSize),
                    strokeWidth = SpinnerStroke,
                )
            }
        }
    }

    if (isAudible) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(spacing.xs)
                .background(AppColors.GlassOverVideo, pillShape)
                .padding(horizontal = spacing.xs, vertical = spacing.xxs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = null,
                tint = AppColors.OnGlassOverVideo,
                modifier = Modifier.size(BadgeIconSize),
            )
            Text(
                text = if (slot.isAudioPinned) {
                    stringResource(R.string.multiview_audio_pinned_badge)
                } else {
                    stringResource(R.string.multiview_audio_badge)
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = AppColors.OnGlassOverVideo,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    PlayerPhoneIconButton(
        icon = Icons.Filled.MoreVert,
        contentDescription = stringResource(R.string.player_more),
        onClick = { onMore(slot.index) },
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(spacing.xxs),
    )

    if (slot.title.isNotBlank()) {
        Text(
            text = slot.title,
            style = MaterialTheme.typography.labelMedium,
            color = AppColors.OnGlassOverVideo,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(AppColors.GlassOverVideo)
                .padding(horizontal = spacing.xs, vertical = spacing.xxs),
        )
    }
}

/** Error and standby text of a tile: an icon and words, never colour alone. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.TileStatus(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String?,
) {
    val spacing = LocalAppSpacing.current
    Column(
        modifier = Modifier
            .align(Alignment.Center)
            .padding(horizontal = TileChromeInset),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(TileIconSize),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
