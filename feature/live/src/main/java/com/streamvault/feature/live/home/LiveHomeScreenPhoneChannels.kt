@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.streamvault.feature.live.home

import androidx.compose.ui.graphics.isSpecified
import com.streamvault.core.ui.design.contentOnColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.LocalAppTypeTokens
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.VirtualCategoryIds
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.feature.live.R
import com.streamvault.feature.live.presentation.components.liveChannelProgressFraction
import java.util.Date
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

private val BadgeMaxWidth = 96.dp
private val ProgressBarHeight = 4.dp

/**
 * The channel area of the phone Live TV layouts: the same loading, error, locked and empty states as the TV
 * `LiveChannelContentHost`, then the list.
 */
@Composable
internal fun LivePhoneChannelContent(
    m: LivePhoneModel,
    metrics: LivePhoneListMetrics,
    gutter: Dp,
    modifier: Modifier = Modifier,
) {
    val uiState = m.uiState
    val selectedCategory = uiState.selectedCategory
    LiveChannelContentHost(
        isLoading = uiState.isLoading,
        errorMessage = uiState.errorMessage,
        hasChannels = uiState.hasChannels,
        isBlockedCategorySearch = m.isBlockedCategorySearch,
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
        onRetry = { m.viewModel.retryChannels() },
        modifier = modifier
    ) {
        LivePhoneChannelList(m = m, metrics = metrics, gutter = gutter)
    }
}

@Composable
private fun LivePhoneChannelList(
    m: LivePhoneModel,
    metrics: LivePhoneListMetrics,
    gutter: Dp,
) {
    val spacing = LocalAppSpacing.current
    val uiState = m.uiState
    val channels = uiState.filteredChannels
    val listState = rememberLazyListState()
    val currentHasMoreChannels by rememberUpdatedState(uiState.hasMoreChannels)
    val viewModel = m.viewModel
    var movedChannelId by remember { mutableStateOf<Long?>(null) }

    // Which channels are on screen: the view model uses it to fetch their programme data.
    LaunchedEffect(listState, channels) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.mapNotNull { item -> channels.getOrNull(item.index)?.id }
        }
            .distinctUntilChanged()
            .collect { visibleIds -> viewModel.updateVisibleChannelWindow(visibleIds, null) }
    }
    DisposableEffect(Unit) {
        onDispose { viewModel.updateVisibleChannelWindow(emptyList(), null) }
    }
    // Next page when the end is near, as in the TV list.
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            total.takeIf { currentHasMoreChannels && total > 0 && lastVisible >= total - 5 }
        }
            .distinctUntilChanged()
            .filter { it != null }
            .collect { viewModel.loadMoreChannels() }
    }
    // A channel moved with the arrow buttons stays in view, with a neighbour for context.
    LaunchedEffect(uiState.isChannelReorderMode, movedChannelId, channels) {
        if (!uiState.isChannelReorderMode) return@LaunchedEffect
        val movedId = movedChannelId ?: return@LaunchedEffect
        val index = channels.indexOfFirst { it.id == movedId }
        if (index < 0) return@LaunchedEffect
        val visible = listState.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull()?.index
        val last = visible.lastOrNull()?.index
        if (first != null && last != null && (index <= first || index >= last)) {
            listState.animateScrollToItem((index - 1).coerceAtLeast(0))
        }
    }

    FocusSafeLazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = gutter, end = gutter, bottom = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs)
    ) {
        itemsIndexed(
            items = channels,
            key = { _, channel -> channel.id },
            contentType = { _, _ -> "live_channel" }
        ) { index, channel ->
            LivePhoneChannelRow(
                m = m,
                channel = channel,
                isFirst = index == 0,
                isLast = index == channels.lastIndex,
                metrics = metrics,
                onMoved = { movedChannelId = it.id }
            )
        }
    }
}

/**
 * One channel: logo, number, name, state labels, the current programme with its progress and end time, a favourite
 * star and an overflow button. Tap plays, long-press and the overflow button open the channel menu. In reorder mode
 * the row has explicit move up and move down buttons instead.
 */
@Composable
private fun LivePhoneChannelRow(
    m: LivePhoneModel,
    channel: Channel,
    isFirst: Boolean,
    isLast: Boolean,
    metrics: LivePhoneListMetrics,
    onMoved: (Channel) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val uiState = m.uiState
    val locked = m.isChannelLocked(channel)
    val isReorderMode = uiState.isChannelReorderMode
    val lockedLabel = stringResource(R.string.a11y_locked)
    val hasArchive = channel.archivePlaybackCapability().canBuildReplayCandidate
    val sourceBadgeLabel = uiState.currentCombinedProfileMembers
        .firstOrNull { it.providerId == channel.providerId }
        ?.providerName
        ?.ifBlank { m.providerNameById[channel.providerId] }
        ?.takeIf { uiState.isCombinedLiveSource }
    val description = buildString {
        append(
            channel.displayNumber?.let {
                stringResource(R.string.a11y_channel_with_number, it, channel.name)
            } ?: channel.name
        )
        channel.currentProgram?.title?.takeIf { it.isNotBlank() && !locked }?.let {
            append(". ")
            append(stringResource(R.string.a11y_now_playing, it))
        }
        if (channel.isFavorite) {
            append(". ")
            append(stringResource(R.string.a11y_favorite))
        }
        if (hasArchive && !locked) {
            append(". ")
            append(stringResource(R.string.a11y_catch_up_available))
        }
    }
    val rowSemantics = Modifier.semantics(mergeDescendants = true) {
        contentDescription = description
        if (locked) stateDescription = lockedLabel
    }
    val body: @Composable () -> Unit = {
        LivePhoneChannelRowBody(
            m = m,
            channel = channel,
            locked = locked,
            hasArchive = hasArchive,
            sourceBadgeLabel = sourceBadgeLabel,
            metrics = metrics,
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = metrics.rowHeight)
            // Not clipped: the keyboard focus ring of the row is drawn just outside it and must stay whole.
            .background(BrowseColors.SurfaceElevated, BrowseShapes.Control),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isReorderMode) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = metrics.rowHeight)
                    .then(rowSemantics)
            ) { body() }
            val canMove = !uiState.isSavingChannelOrder
            TvIconButton(
                onClick = {
                    m.viewModel.moveChannelUp(channel)
                    onMoved(channel)
                },
                enabled = canMove && !isFirst,
                modifier = Modifier.size(LivePhoneTouchTarget)
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.live_phone_move_up, channel.name),
                    modifier = Modifier.size(LivePhoneIconSize)
                )
            }
            TvIconButton(
                onClick = {
                    m.viewModel.moveChannelDown(channel)
                    onMoved(channel)
                },
                enabled = canMove && !isLast,
                modifier = Modifier.size(LivePhoneTouchTarget)
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.live_phone_move_down, channel.name),
                    modifier = Modifier.size(LivePhoneIconSize)
                )
            }
        } else {
            // The row and its menu button are siblings, so a tap on either is unambiguous.
            TvClickableSurface(
                onClick = { m.activateChannel(channel) },
                onLongClick = { m.showChannelOptions(channel) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = metrics.rowHeight)
                    .then(rowSemantics),
                shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    contentColor = BrowseColors.TextPrimary,
                    focusedContainerColor = BrowseColors.SurfaceEmphasis,
                    focusedContentColor = BrowseColors.TextPrimary,
                    pressedContainerColor = BrowseColors.SurfaceEmphasis,
                    pressedContentColor = BrowseColors.TextPrimary,
                ),
                border = selectableFocusBorder(BrowseShapes.Control),
            ) { body() }
            TvIconButton(
                onClick = { m.showChannelOptions(channel) },
                modifier = Modifier.size(LivePhoneTouchTarget)
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.live_phone_item_options, channel.name),
                    modifier = Modifier.size(LivePhoneIconSize)
                )
            }
        }
    }
}

@Composable
private fun LivePhoneChannelRowBody(
    m: LivePhoneModel,
    channel: Channel,
    locked: Boolean,
    hasArchive: Boolean,
    sourceBadgeLabel: String?,
    metrics: LivePhoneListMetrics,
) {
    val spacing = LocalAppSpacing.current
    val program = channel.currentProgram
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = metrics.rowHeight)
            .padding(start = spacing.sm, end = spacing.xs, top = spacing.xxs, bottom = spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm)
    ) {
        ChannelLogoBadge(
            channelName = channel.name,
            logoUrl = channel.logoUrl,
            modifier = Modifier.size(metrics.logoSize),
            shape = BrowseShapes.Artwork,
            backgroundColor = BrowseColors.SurfaceEmphasis,
            contentPadding = PaddingValues(spacing.xxs),
            textStyle = MaterialTheme.typography.titleMedium,
            textColor = BrowseColors.TextSecondary,
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (channel.numberVisible) {
                    Text(
                        text = channel.displayNumber?.toString()?.padStart(2, '0') ?: "--",
                        style = LocalAppTypeTokens.current.labelNumeric,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1
                    )
                }
                // Provider channel names mix scripts; Content direction aligns each name to its own first strong character.
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!locked) {
                    if (hasArchive) {
                        // A quiet label: nearly every channel of some providers has catch-up, and a brand fill on
                        // each row would outweigh the screen's real actions.
                        LivePhoneBadge(
                            label = stringResource(R.string.badge_catch_up),
                            containerColor = BrowseColors.SurfaceEmphasis,
                            contentColor = BrowseColors.TextPrimary
                        )
                    }
                    sourceBadgeLabel?.takeIf { it.isNotBlank() }?.let {
                        LivePhoneBadge(
                            label = it,
                            containerColor = BrowseColors.SurfaceEmphasis,
                            contentColor = BrowseColors.TextPrimary,
                            modifier = Modifier.widthIn(max = BadgeMaxWidth)
                        )
                    }
                }
            }
            when {
                locked -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = BrowseColors.TextSecondary,
                        modifier = Modifier.size(LivePhoneChipIconSize)
                    )
                    Text(
                        text = stringResource(R.string.home_locked_short),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                program != null -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!metrics.compact) {
                            LivePhoneBadge(
                                label = stringResource(R.string.card_live_badge),
                                containerColor = BrowseColors.Live
                            )
                        }
                        Text(
                            text = program.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = BrowseColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LinearProgressIndicator(
                            progress = { liveChannelProgressFraction(m.nowMs, program.startTime, program.endTime) },
                            modifier = Modifier
                                .weight(1f)
                                .height(ProgressBarHeight)
                                .clip(BrowseShapes.Control),
                            color = BrowseColors.Info,
                            trackColor = BrowseColors.SurfaceEmphasis
                        )
                        Text(
                            text = m.timeFormat.format(Date(program.endTime)),
                            style = MaterialTheme.typography.labelMedium,
                            color = BrowseColors.TextSecondary,
                            maxLines = 1
                        )
                    }
                }

                else -> Text(
                    text = stringResource(R.string.label_no_schedule),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (channel.isFavorite && !locked) {
            // A star shape (the row description names it too), so the favourite never relies on colour.
            Icon(
                imageVector = Icons.Filled.Star,
                contentDescription = null,
                tint = BrowseColors.TextPrimary,
                modifier = Modifier.size(LivePhoneIconSize)
            )
        }
    }
}

/** A small state label of a channel row: text in a small container, 12sp. */
@Composable
private fun LivePhoneBadge(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    contentColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
) {
    val spacing = LocalAppSpacing.current
    StatusPill(
        label = label,
        modifier = modifier,
        containerColor = containerColor,
        // Chosen here, not left to the pill: its own choice only knows the standard palette's status colours.
        contentColor = if (contentColor.isSpecified) contentColor else contentOnColor(containerColor),
        horizontalPadding = spacing.xs,
        verticalPadding = spacing.xxs,
        textStyle = MaterialTheme.typography.labelMedium
    )
}

// -- Reorder bar ---------------------------------------------------------------------------------------------------

/**
 * Phone version of the reorder top bar: Save is the one primary; Cancel, Move, Undo and Redo are secondary. A phone
 * on its side keeps everything on one line to leave the list its height.
 */
@Composable
internal fun LivePhoneReorderBar(
    m: LivePhoneModel,
    wide: Boolean,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val uiState = m.uiState
    val enabled = !uiState.isSavingChannelOrder
    val categoryName = uiState.reorderCategory?.localizedName()
        ?: uiState.selectedCategory?.localizedName()
        ?: stringResource(R.string.nav_live_tv)
    val title = stringResource(R.string.label_reordering, categoryName)
    val toolPadding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xxs)

    val tools: @Composable (Modifier) -> Unit = { toolModifier ->
        TvSecondaryButton(
            onClick = m.onOpenMoveTools,
            enabled = enabled,
            modifier = toolModifier,
            contentPadding = toolPadding,
            minHeight = LivePhoneTouchTarget
        ) { LivePhoneButtonLabel(stringResource(R.string.live_order_move)) }
        TvSecondaryButton(
            onClick = m.viewModel::undoChannelReorder,
            enabled = enabled && uiState.canUndoChannelReorder,
            modifier = toolModifier,
            contentPadding = toolPadding,
            minHeight = LivePhoneTouchTarget
        ) { LivePhoneButtonLabel(stringResource(R.string.live_order_undo)) }
        TvSecondaryButton(
            onClick = m.viewModel::redoChannelReorder,
            enabled = enabled && uiState.canRedoChannelReorder,
            modifier = toolModifier,
            contentPadding = toolPadding,
            minHeight = LivePhoneTouchTarget
        ) { LivePhoneButtonLabel(stringResource(R.string.live_order_redo)) }
    }
    val cancelSave: @Composable (Modifier) -> Unit = { buttonModifier ->
        TvSecondaryButton(
            onClick = m.onRequestExitReorder,
            enabled = enabled,
            modifier = buttonModifier,
            contentPadding = toolPadding,
            minHeight = LivePhoneTouchTarget
        ) { LivePhoneButtonLabel(stringResource(R.string.action_cancel)) }
        TvPrimaryButton(
            onClick = { m.viewModel.saveChannelReorder() },
            enabled = enabled,
            modifier = buttonModifier.heightIn(min = LivePhoneTouchTarget),
            contentPadding = toolPadding
        ) { LivePhoneButtonLabel(stringResource(R.string.action_save_order)) }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = spacing.xs)
            .clip(BrowseShapes.Panel)
            .background(BrowseColors.SurfaceElevated)
            .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs)
    ) {
        if (wide) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                tools(Modifier)
                cancelSave(Modifier)
            }
        } else {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = BrowseColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) { tools(Modifier.weight(1f)) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) { cancelSave(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun LivePhoneButtonLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}
