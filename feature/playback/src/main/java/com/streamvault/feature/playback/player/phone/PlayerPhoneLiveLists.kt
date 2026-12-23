package com.streamvault.feature.playback.player.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.time.LocalUiTimeFormat
import com.streamvault.core.ui.time.createTimeFormat
import com.streamvault.domain.model.Category
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.PlayerViewModel
import com.streamvault.feature.playback.player.openLastVisitedCategory
import com.streamvault.feature.playback.player.playerCategoryOverlayItemKey
import com.streamvault.feature.playback.player.playerChannelOverlayItemKey
import com.streamvault.feature.playback.player.playerProgramOverlayItemKey
import com.streamvault.feature.playback.player.selectCategoryFromOverlay
import com.streamvault.feature.playback.player.zapToChannel
import com.streamvault.feature.playback.ui.localizedName
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

/*
 * The list composables of the phone live player. They are shared by the page under the video (upright) and by the
 * side sheets (phone on its side), and call the same view-model functions as the television overlays.
 */

private val RowMinHeight = 56.dp
private val ChannelLogoSize = 40.dp
// Wide enough for two digits; longer numbers widen their own row instead of being cut.
private val NumberColumnMinWidth = 24.dp
private val StateIconSize = 20.dp
private val GuideTimeWidth = 72.dp
private val RecentPillMaxWidth = 200.dp

/** The playing channel is scrolled to with this many rows above it, as in the television list. */
private const val ScrollContextRows = 2

/** How often progress and "now" markers are re-evaluated. */
private const val ClockTickMs = 30_000L

/** The wall clock, refreshed every [ClockTickMs] so progress bars and the "now" marker stay current. */
@Composable
internal fun rememberPhoneNowMillis(): Long {
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            delay(ClockTickMs)
            value = System.currentTimeMillis()
        }
    }
    return now
}

/** Programme times in the app's own time format, as the television guide overlay shows them. */
@Composable
internal fun rememberPhoneTimeFormat(): DateFormat {
    val appTimeFormat = LocalUiTimeFormat.current
    return remember(appTimeFormat) { appTimeFormat.createTimeFormat() }
}

/**
 * Secondary-weight pill, at least 48dp tall: the category picker and the "last group" shortcut. A pill that stands
 * for a choice made shows [leadingIcon] (a check); one that opens a picker shows [trailingIcon].
 */
@Composable
internal fun PlayerPhonePill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.heightIn(min = PlayerPhoneTouchTarget),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrowseColors.ControlContainer,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = BrowseColors.SurfaceAccent,
            focusedContentColor = BrowseColors.TextPrimary,
            pressedContainerColor = BrowseColors.SurfaceAccent,
            pressedContentColor = BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = PlayerPhoneTouchTarget)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            if (leadingIcon != null) {
                Icon(imageVector = leadingIcon, contentDescription = null, modifier = Modifier.size(StateIconSize))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Content),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (trailingIcon != null) {
                Icon(imageVector = trailingIcon, contentDescription = null, modifier = Modifier.size(StateIconSize))
            }
        }
    }
}

/**
 * The channel list of the live player: a category pill with the "last group" shortcut, then the "recent" row and the
 * channels. Tapping a channel calls [PlayerViewModel.zapToChannel]. The list scrolls to the playing channel when it
 * first fills in, when the browsed category changes and when the playing channel changes out of view.
 *
 * [onOpenCategories] opens the category picker (the page's sheet, or the side sheet's category list).
 * [onChannelSelected] runs after a tap (the side sheet closes itself with it). [onInteraction] runs on a tap.
 */
@Composable
internal fun PlayerPhoneChannelsPane(
    viewModel: PlayerViewModel,
    currentChannel: Channel?,
    internalChannelId: Long,
    onOpenCategories: () -> Unit,
    modifier: Modifier = Modifier,
    onChannelSelected: () -> Unit = {},
    onInteraction: () -> Unit = {},
) {
    val spacing = LocalAppSpacing.current
    val channels by viewModel.currentChannelList.collectAsStateWithLifecycle()
    val recentChannels by viewModel.recentChannels.collectAsStateWithLifecycle()
    val categories by viewModel.availableCategories.collectAsStateWithLifecycle()
    val activeCategoryId by viewModel.activeCategoryId.collectAsStateWithLifecycle()
    val lastVisitedCategory by viewModel.lastVisitedCategory.collectAsStateWithLifecycle()
    val playingId = currentChannel?.id ?: internalChannelId
    val activeCategory = remember(categories, activeCategoryId) { categories.firstOrNull { it.id == activeCategoryId } }
    val listState = rememberLazyListState()
    val recentCount = if (recentChannels.isEmpty()) 0 else 1

    // Keyed on the list's first channel, not its instance: a guide refresh re-emits the list and must not move it
    // under the finger. A new category (new first channel) or a zap from elsewhere does scroll.
    val firstChannelId = channels.firstOrNull()?.id
    LaunchedEffect(playingId, firstChannelId, activeCategoryId) {
        if (channels.isEmpty()) return@LaunchedEffect
        val index = channels.indexOfFirst { it.id == playingId }
        if (index < 0) {
            listState.scrollToItem(0)
            return@LaunchedEffect
        }
        val itemIndex = index + recentCount
        val onScreen = listState.layoutInfo.visibleItemsInfo.any { it.index == itemIndex }
        if (!onScreen) {
            listState.scrollToItem(if (index <= ScrollContextRows) 0 else index - ScrollContextRows + recentCount)
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        val lastGroup = lastVisitedCategory
        if (categories.isNotEmpty() || lastGroup != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (categories.isNotEmpty()) {
                    PlayerPhonePill(
                        label = activeCategory?.localizedName() ?: stringResource(R.string.label_categories),
                        trailingIcon = Icons.Default.ExpandMore,
                        onClick = {
                            onInteraction()
                            onOpenCategories()
                        },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (lastGroup != null && lastGroup.name.isNotBlank()) {
                    PlayerPhonePill(
                        label = stringResource(R.string.player_last_group_label, lastGroup.localizedName()),
                        onClick = {
                            onInteraction()
                            viewModel.openLastVisitedCategory()
                        },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }

        if (channels.isEmpty()) {
            Text(
                text = stringResource(R.string.multiview_no_channels),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                modifier = Modifier.padding(vertical = spacing.md),
            )
        }
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            fadeHeight = 0.dp,
        ) {
            if (recentChannels.isNotEmpty()) {
                item(key = "recent", contentType = "recent") {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                        Text(
                            text = stringResource(R.string.player_recent_channels),
                            style = MaterialTheme.typography.labelMedium,
                            color = BrowseColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FocusSafeLazyRow(
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            fadeWidth = 0.dp,
                        ) {
                            itemsIndexed(
                                items = recentChannels,
                                key = { index, channel -> "recent:${channel.id}:$index" },
                                contentType = { _, _ -> "recent_channel" },
                            ) { _, channel ->
                                PlayerPhonePill(
                                    label = channel.name,
                                    leadingIcon = if (channel.id == playingId) Icons.Default.Check else null,
                                    onClick = {
                                        onInteraction()
                                        viewModel.zapToChannel(channel.id)
                                        onChannelSelected()
                                    },
                                    modifier = Modifier.widthIn(max = RecentPillMaxWidth),
                                )
                            }
                        }
                    }
                }
            }
            itemsIndexed(
                items = channels,
                key = { _, channel -> playerChannelOverlayItemKey(channel) },
                contentType = { _, _ -> "channel" },
            ) { index, channel ->
                PhoneChannelRow(
                    channel = channel,
                    number = if (channel.numberVisible) channel.displayNumber ?: (index + 1) else null,
                    playing = channel.id == playingId,
                    onClick = {
                        onInteraction()
                        viewModel.zapToChannel(channel.id)
                        onChannelSelected()
                    },
                )
            }
        }
    }
}

/** One channel: logo, number, name, a catch-up icon and, on the playing channel, an icon with the "Now" label. */
@Composable
private fun PhoneChannelRow(
    channel: Channel,
    number: Int?,
    playing: Boolean,
    onClick: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val hasArchive = remember(channel) { channel.archivePlaybackCapability().canBuildReplayCandidate }
    val container = if (playing) BrowseColors.SurfaceElevated else Color.Transparent
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .semantics { selected = playing },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = BrowseColors.SurfaceEmphasis,
            focusedContentColor = BrowseColors.TextPrimary,
            pressedContainerColor = BrowseColors.SurfaceEmphasis,
            pressedContentColor = BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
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
            if (number != null) {
                Text(
                    text = number.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.widthIn(min = NumberColumnMinWidth),
                )
            }
            Text(
                text = channel.name,
                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content),
                color = BrowseColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (hasArchive) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = stringResource(R.string.player_archive_badge),
                    tint = BrowseColors.TextSecondary,
                    modifier = Modifier.size(StateIconSize),
                )
            }
            if (playing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = BrowseColors.TextPrimary,
                        modifier = Modifier.size(StateIconSize),
                    )
                    Text(
                        text = stringResource(R.string.player_channel_selected),
                        style = MaterialTheme.typography.labelMedium,
                        color = BrowseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The category list of the side sheet: name, a lock icon on a locked category, the channel count and a check on the
 * browsed one. Tapping calls [PlayerViewModel.selectCategoryFromOverlay], so a locked category still asks for the PIN.
 */
@Composable
internal fun PlayerPhoneCategoryList(
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier,
    onInteraction: () -> Unit = {},
) {
    val spacing = LocalAppSpacing.current
    val categories by viewModel.availableCategories.collectAsStateWithLifecycle()
    val activeCategoryId by viewModel.activeCategoryId.collectAsStateWithLifecycle()
    val parentalControlLevel by viewModel.parentalControlLevel.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val hasCategories = categories.isNotEmpty()
    LaunchedEffect(hasCategories) {
        val index = categories.indexOfFirst { it.id == activeCategoryId }
        if (index > ScrollContextRows) listState.scrollToItem(index - ScrollContextRows)
    }
    FocusSafeLazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(bottom = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        fadeHeight = 0.dp,
    ) {
        itemsIndexed(
            items = categories,
            key = { _, category -> playerCategoryOverlayItemKey(category) },
            contentType = { _, _ -> "category" },
        ) { _, category ->
            val active = category.id == activeCategoryId
            val locked = parentalControlLevel in 1..2 && (category.isAdult || category.isUserProtected)
            PhoneCategoryRow(
                category = category,
                active = active,
                locked = locked,
                onClick = {
                    onInteraction()
                    viewModel.selectCategoryFromOverlay(category)
                },
            )
        }
    }
}

@Composable
private fun PhoneCategoryRow(
    category: Category,
    active: Boolean,
    locked: Boolean,
    onClick: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .semantics { selected = active },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (active) BrowseColors.SurfaceElevated else Color.Transparent,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = BrowseColors.SurfaceEmphasis,
            focusedContentColor = BrowseColors.TextPrimary,
            pressedContainerColor = BrowseColors.SurfaceEmphasis,
            pressedContentColor = BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.localizedName(),
                    style = MaterialTheme.typography.titleMedium,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // Combined source: the provider under the category name, in the count's ink.
                category.providerLabel?.let { provider ->
                    Text(
                        text = provider,
                        style = MaterialTheme.typography.bodySmall,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (locked) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = stringResource(R.string.home_locked_short),
                    tint = BrowseColors.TextSecondary,
                    modifier = Modifier.size(StateIconSize),
                )
            }
            Text(
                text = category.count.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (active) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = BrowseColors.TextPrimary,
                    modifier = Modifier.size(StateIconSize),
                )
            }
        }
    }
}

/**
 * The guide list of the live player: the catch-up entry (when the channel has an archive), then the programme on air
 * marked "now", the next one and the upcoming ones.
 */
@Composable
internal fun PlayerPhoneGuidePane(
    viewModel: PlayerViewModel,
    currentChannel: Channel?,
    onOpenArchive: () -> Unit,
    modifier: Modifier = Modifier,
    onInteraction: () -> Unit = {},
) {
    val spacing = LocalAppSpacing.current
    val currentProgram by viewModel.currentProgram.collectAsStateWithLifecycle()
    val nextProgram by viewModel.nextProgram.collectAsStateWithLifecycle()
    val upcomingPrograms by viewModel.upcomingPrograms.collectAsStateWithLifecycle()
    val timeFormat = rememberPhoneTimeFormat()
    val archiveCapability = remember(currentChannel) { currentChannel?.archivePlaybackCapability() }
    val hasArchive = archiveCapability?.canBuildReplayCandidate == true
    val catchUpLabel = archiveCapability?.windowDays?.let { days ->
        pluralStringResource(R.plurals.epg_catchup_available, days, days)
    } ?: stringResource(R.string.epg_catchup_available_unknown)
    val nowKey = currentProgram?.let(::playerProgramOverlayItemKey)
    val nextKey = nextProgram?.let(::playerProgramOverlayItemKey)
    val programs = remember(currentProgram, nextProgram, upcomingPrograms) {
        buildList {
            currentProgram?.let(::add)
            nextProgram?.let(::add)
            addAll(upcomingPrograms)
        }.distinctBy(::playerProgramOverlayItemKey)
    }

    if (programs.isEmpty() && !hasArchive) {
        Text(
            text = stringResource(R.string.epg_no_info),
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
            modifier = modifier.padding(vertical = spacing.md),
        )
        return
    }
    FocusSafeLazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        fadeHeight = 0.dp,
    ) {
        if (hasArchive) {
            item(key = "archive", contentType = "archive") {
                PhoneArchiveEntry(
                    label = catchUpLabel,
                    onClick = {
                        onInteraction()
                        onOpenArchive()
                    },
                )
            }
        }
        itemsIndexed(
            items = programs,
            key = { _, program -> playerProgramOverlayItemKey(program) },
            contentType = { _, _ -> "program" },
        ) { _, program ->
            val programKey = playerProgramOverlayItemKey(program)
            PhoneProgramRow(
                program = program,
                isNow = programKey == nowKey,
                isNext = programKey == nextKey && programKey != nowKey,
                timeFormat = timeFormat,
            )
        }
    }
}

@Composable
private fun PhoneArchiveEntry(label: String, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = RowMinHeight),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = BrowseColors.ControlContainer,
            contentColor = BrowseColors.TextPrimary,
            focusedContainerColor = BrowseColors.SurfaceAccent,
            focusedContentColor = BrowseColors.TextPrimary,
            pressedContainerColor = BrowseColors.SurfaceAccent,
            pressedContentColor = BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RowMinHeight)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                modifier = Modifier.size(StateIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.size(StateIconSize),
            )
        }
    }
}

/** One programme: start time, title, time range, description (two lines) and an archive icon. */
@Composable
private fun PhoneProgramRow(
    program: Program,
    isNow: Boolean,
    isNext: Boolean,
    timeFormat: DateFormat,
) {
    val spacing = LocalAppSpacing.current
    val shape = BrowseShapes.Control
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .clip(shape)
            .background(if (isNow) BrowseColors.SurfaceElevated else Color.Transparent)
            .padding(horizontal = spacing.sm, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = timeFormat.format(Date(program.startTime)),
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(GuideTimeWidth),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            if (isNow) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = BrowseColors.TextPrimary,
                        modifier = Modifier.size(StateIconSize),
                    )
                    Text(
                        text = stringResource(R.string.epg_now_playing),
                        style = MaterialTheme.typography.labelMedium,
                        color = BrowseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (isNext) {
                Text(
                    text = stringResource(R.string.epg_up_next),
                    style = MaterialTheme.typography.labelMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = program.title,
                style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                color = BrowseColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    R.string.time_range_format,
                    timeFormat.format(Date(program.startTime)),
                    timeFormat.format(Date(program.endTime)),
                ),
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (program.description.isNotBlank()) {
                Text(
                    text = program.description,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                    color = BrowseColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (program.hasArchive) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = stringResource(R.string.player_archive_badge),
                    tint = BrowseColors.TextSecondary,
                    modifier = Modifier.size(StateIconSize),
                )
            }
        }
    }
}
