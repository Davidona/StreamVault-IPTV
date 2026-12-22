package com.streamvault.feature.live.presentation.epg.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.domain.playback.isArchivePlayable
import com.streamvault.feature.live.R
import com.streamvault.feature.live.presentation.epg.currentLiveGuideNow
import com.streamvault.feature.live.presentation.epg.liveEpgChannelKeys
import com.streamvault.feature.live.presentation.epg.prepareLiveGuideRowCells
import com.streamvault.feature.live.presentation.model.guideRowKey
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.feature.live.presentation.time.createLiveTimeFormatter
import com.streamvault.feature.live.presentation.time.rememberSystemZoneId
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.distinctUntilChanged

private val ChannelLogoSize = 40.dp
private val CardHeaderMinHeight = 48.dp
private val ProgrammeLineMinHeight = 48.dp
private val ProgressBarHeight = 4.dp
private val BadgeCorner = 4.dp
private val StateIconSize = 16.dp
private val AgendaTimeWidth = 72.dp
private val AgendaRowMinHeight = 56.dp

/** Channels from the end of the list at which the next page is requested, as in the TV grid. */
private const val LOAD_MORE_THRESHOLD = 15

/** A channel's programmes laid out for one moment: what is on at [time], and what follows. */
internal class LiveGuidePhoneNowNext(
    val current: Program?,
    val next: Program?,
    val hasSchedule: Boolean
)

/**
 * Picks the programme on air at [time] and the one after it from a channel's programmes. Overlapping and duplicate
 * entries are resolved the way the TV grid resolves them, so a card shows what the grid would.
 */
internal fun liveGuidePhoneNowNext(
    programs: List<Program>,
    windowStart: Long,
    windowEnd: Long,
    time: Long
): LiveGuidePhoneNowNext {
    val cells = prepareLiveGuideRowCells(programs, windowStart, windowEnd)
    val currentIndex = cells.indexOfFirst { time >= it.visibleStart && time < it.visibleEnd }
    val next = if (currentIndex >= 0) {
        cells.getOrNull(currentIndex + 1)
    } else {
        cells.firstOrNull { it.visibleStart > time }
    }
    return LiveGuidePhoneNowNext(
        current = cells.getOrNull(currentIndex)?.program,
        next = next?.program,
        hasSchedule = cells.isNotEmpty()
    )
}

/** Time text of a programme in the app's time format. */
@Composable
private fun rememberTimeFormatter(): DateTimeFormatter {
    val appTimeFormat = LocalLiveTimeFormat.current
    return remember(appTimeFormat) { appTimeFormat.createLiveTimeFormatter() }
}

@Composable
private fun LiveBadge(label: String) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = contentOnColor(palette.live),
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(BadgeCorner))
            .background(palette.live)
            .padding(horizontal = spacing.xs, vertical = spacing.xxs)
    )
}

@Composable
private fun ArchiveLabel(label: String) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.History,
            contentDescription = null,
            tint = palette.textSecondary,
            modifier = Modifier.size(StateIconSize)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * The now-and-next list of the upright phone guide: one card per channel with the programme at the shown time and the
 * one after it. Loads the next page of channels near the end, as the TV grid does.
 */
@Composable
internal fun LiveGuidePhoneNowNextList(
    channels: List<Channel>,
    favoriteChannelIds: Set<Long>,
    programsByChannel: Map<String, List<Program>>,
    windowStart: Long,
    windowEnd: Long,
    displayTime: Long,
    hasMoreChannels: Boolean,
    loadedChannelCount: Int,
    isLoadingMoreChannels: Boolean,
    noScheduleLabel: String,
    onPlayChannel: (Channel) -> Unit,
    onProgramClick: (Channel, Program) -> Unit,
    onOpenSchedule: (Channel) -> Unit,
    onRequestMoreChannels: () -> Unit,
    onVisibleChannelsChanged: (List<Long>) -> Unit,
    modifier: Modifier = Modifier,
    /** Scrolled to once, when it is in the list. */
    initialChannelId: Long? = null,
    onRequestChannelWindow: (Long) -> Boolean = { false }
) {
    val spacing = LocalAppSpacing.current
    val listState = rememberLazyListState()
    val channelKeys = remember(channels) { liveEpgChannelKeys(channels) }
    var scrolledToInitial by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialChannelId, channels, isLoadingMoreChannels) {
        val target = initialChannelId ?: return@LaunchedEffect
        if (scrolledToInitial || isLoadingMoreChannels || channels.isEmpty()) return@LaunchedEffect
        val index = channels.indexOfFirst { it.id == target }
        // Further down than what is loaded: ask for its page and come back when it is here.
        if (index < 0 && onRequestChannelWindow(target)) return@LaunchedEffect
        if (index >= 0) listState.scrollToItem(index)
        scrolledToInitial = true
    }
    val currentChannels by rememberUpdatedState(channels)
    val currentOnVisible by rememberUpdatedState(onVisibleChannelsChanged)
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collect { indexes ->
                val ids = indexes.mapNotNull { currentChannels.getOrNull(it)?.id }
                if (ids.isNotEmpty()) currentOnVisible(ids)
            }
    }
    FocusSafeLazyColumn(
        modifier = modifier,
        state = listState,
        contentPadding = PaddingValues(top = spacing.xxs, bottom = spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.cardGap),
        fadeHeight = 0.dp,
        edgeBleed = liveGuidePhoneListEdgeBleed()
    ) {
        itemsIndexed(
            items = channels,
            key = { index, _ -> channelKeys[index] },
            contentType = { _, _ -> "epg_phone_channel" }
        ) { index, channel ->
            if (index >= channels.size - LOAD_MORE_THRESHOLD) {
                LaunchedEffect(channels.size, loadedChannelCount, isLoadingMoreChannels, hasMoreChannels) {
                    if (hasMoreChannels && !isLoadingMoreChannels) onRequestMoreChannels()
                }
            }
            val programs = remember(programsByChannel, channel) {
                channel.guideRowKey()?.let { programsByChannel[it] }.orEmpty()
            }
            val nowNext = remember(programs, windowStart, windowEnd, displayTime) {
                liveGuidePhoneNowNext(programs, windowStart, windowEnd, displayTime)
            }
            LiveGuidePhoneChannelCard(
                channel = channel,
                isFavorite = channel.id in favoriteChannelIds,
                nowNext = nowNext,
                noScheduleLabel = noScheduleLabel,
                onPlay = { onPlayChannel(channel) },
                onProgramClick = { program -> onProgramClick(channel, program) },
                onOpenSchedule = { onOpenSchedule(channel) },
                modifier = Modifier.padding(horizontal = liveGuidePhoneInnerGutter())
            )
        }
    }
}

@Composable
private fun LiveGuidePhoneChannelCard(
    channel: Channel,
    isFavorite: Boolean,
    nowNext: LiveGuidePhoneNowNext,
    noScheduleLabel: String,
    onPlay: () -> Unit,
    onProgramClick: (Program) -> Unit,
    onOpenSchedule: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val now = currentLiveGuideNow()
    val formatter = rememberTimeFormatter()
    val zone = rememberSystemZoneId()
    val hasArchive = remember(channel) { channel.archivePlaybackCapability().canBuildReplayCandidate }
    val liveLabel = stringResource(R.string.live_sports_live_badge)
    val archiveLabel = stringResource(R.string.player_archive_badge)
    val favoriteLabel = stringResource(R.string.epg_favorite_badge)
    val scheduleLabel = stringResource(R.string.epg_phone_schedule_for_channel, channel.name)
    fun timeText(millis: Long): String = formatter.format(Instant.ofEpochMilli(millis).atZone(zone))
    val transparentSurface = ClickableSurfaceDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = palette.textPrimary,
        focusedContainerColor = palette.surfaceAccent,
        focusedContentColor = palette.textPrimary,
        pressedContainerColor = palette.surfaceAccent,
        pressedContentColor = palette.textPrimary
    )
    val noScale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    val rowShape = ClickableSurfaceDefaults.shape(BrowseShapes.Control)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(BrowseShapes.Panel)
            .background(palette.surfaceElevated)
    ) {
        // Header: tapping the channel plays it; the chevron opens its schedule.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvClickableSurface(
                onClick = onPlay,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = CardHeaderMinHeight),
                colors = transparentSurface,
                scale = noScale,
                shape = rowShape,
                border = selectableFocusBorder(BrowseShapes.Control)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.sm, vertical = spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ChannelLogoBadge(
                        channelName = channel.name,
                        logoUrl = channel.logoUrl,
                        modifier = Modifier.size(ChannelLogoSize),
                        shape = BrowseShapes.Control
                    )
                    Text(
                        text = channel.displayNumber?.let { "$it. ${channel.name}" } ?: channel.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isFavorite) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = favoriteLabel,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(StateIconSize)
                        )
                    }
                    if (hasArchive) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = archiveLabel,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(StateIconSize)
                        )
                    }
                }
            }
            TvIconButton(
                onClick = onOpenSchedule,
                modifier = Modifier.size(LiveGuidePhoneMinTouchTarget)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = scheduleLabel
                )
            }
        }

        val current = nowNext.current
        if (current == null) {
            Text(
                text = noScheduleLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.sm, vertical = spacing.xs)
            )
        } else {
            val onAir = now >= current.startTime && now < current.endTime
            val isPast = current.endTime <= now
            val archivePlayable = isPast && channel.isArchivePlayable(current, now)
            TvClickableSurface(
                onClick = { onProgramClick(current) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ProgrammeLineMinHeight),
                colors = transparentSurface,
                scale = noScale,
                shape = rowShape,
                border = selectableFocusBorder(BrowseShapes.Control)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.sm, vertical = spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(spacing.xxs)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${timeText(current.startTime)} - ${timeText(current.endTime)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (onAir) LiveBadge(liveLabel)
                        if (archivePlayable) ArchiveLabel(archiveLabel)
                    }
                    Text(
                        text = current.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (onAir) {
                        LinearProgressIndicator(
                            progress = {
                                ((now - current.startTime).toFloat() / (current.endTime - current.startTime).toFloat())
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = ProgressBarHeight, max = ProgressBarHeight),
                            color = palette.brand,
                            trackColor = palette.surfaceEmphasis
                        )
                    }
                    // What follows, on the same tap target: its own details are one tap away in the schedule sheet.
                    nowNext.next?.let { upcoming ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = timeText(upcoming.startTime),
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary,
                                maxLines = 1
                            )
                            Text(
                                text = upcoming.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // Only when nothing is on at the chosen time does the next programme get a line of its own.
        val next = nowNext.next
        if (next != null && current == null) {
            TvClickableSurface(
                onClick = { onProgramClick(next) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ProgrammeLineMinHeight),
                colors = transparentSurface,
                scale = noScale,
                shape = rowShape,
                border = selectableFocusBorder(BrowseShapes.Control)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.sm, vertical = spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = timeText(next.startTime),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary,
                        maxLines = 1
                    )
                    Text(
                        text = next.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/**
 * A channel's programmes in the loaded window as a vertical agenda, scrolled to the programme on air. Past programmes
 * are in secondary ink and carry the catch-up label where replay is possible. Tapping one opens the programme sheet.
 */
@Composable
internal fun LiveGuidePhoneScheduleSheet(
    channel: Channel,
    programs: List<Program>,
    windowStart: Long,
    windowEnd: Long,
    now: Long,
    noScheduleLabel: String,
    onProgramClick: (Program) -> Unit,
    onDismiss: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    val formatter = rememberTimeFormatter()
    val zone = rememberSystemZoneId()
    val liveLabel = stringResource(R.string.live_sports_live_badge)
    val archiveLabel = stringResource(R.string.player_archive_badge)
    val cells = remember(programs, windowStart, windowEnd) {
        prepareLiveGuideRowCells(programs, windowStart, windowEnd)
    }
    val onAirIndex = remember(cells, now) { cells.indexOfFirst { now < it.visibleEnd }.coerceAtLeast(0) }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = onAirIndex)
    fun timeText(millis: Long): String = formatter.format(Instant.ofEpochMilli(millis).atZone(zone))

    LiveGuidePhoneSheet(
        title = channel.displayNumber?.let { "$it. ${channel.name}" } ?: channel.name,
        onDismiss = onDismiss
    ) {
        if (cells.isEmpty()) {
            Text(
                text = noScheduleLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.sm)
            )
        } else {
            FocusSafeLazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                state = listState,
                contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
                fadeHeight = 0.dp
            ) {
                itemsIndexed(
                    items = cells,
                    key = { index, cell -> "${cell.program.startTime}:${cell.program.title}:$index" }
                ) { _, cell ->
                    val program = cell.program
                    val isOnAir = now >= program.startTime && now < program.endTime
                    val isPast = program.endTime <= now
                    val archivePlayable = isPast && channel.isArchivePlayable(program, now)
                    val titleInk = if (isPast) palette.textSecondary else palette.textPrimary
                    TvClickableSurface(
                        onClick = {
                            onDismiss()
                            onProgramClick(program)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = AgendaRowMinHeight),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = palette.surfaceElevated,
                            contentColor = titleInk,
                            focusedContainerColor = palette.surfaceAccent,
                            focusedContentColor = palette.textPrimary,
                            pressedContainerColor = palette.surfaceAccent,
                            pressedContentColor = palette.textPrimary
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
                        border = selectableFocusBorder(BrowseShapes.Control)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = spacing.md, vertical = spacing.xs),
                            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = timeText(program.startTime),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isPast) palette.textSecondary else palette.textPrimary,
                                maxLines = 1,
                                modifier = Modifier.widthIn(min = AgendaTimeWidth)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(spacing.xxs)
                            ) {
                                Text(
                                    text = program.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = titleInk,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = timeText(program.endTime),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = palette.textSecondary,
                                        maxLines = 1
                                    )
                                    if (isOnAir) LiveBadge(liveLabel)
                                    if (archivePlayable) ArchiveLabel(archiveLabel)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
