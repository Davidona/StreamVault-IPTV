package com.streamvault.feature.live.presentation.epg

import com.streamvault.core.ui.layout.isPortraitLayout

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneGridMetrics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.design.holdFocusUntilScrolled
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.live.presentation.model.guideRowKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged

fun liveGuideInitialFocusIndex(
    channels: List<Channel>,
    initialFocusedChannelId: Long?
): Int {
    val resolvedInitialChannelId = initialFocusedChannelId ?: channels.firstOrNull()?.id
    return resolvedInitialChannelId
        ?.let { channelId -> channels.indexOfFirst { it.id == channelId } }
        ?.takeIf { it >= 0 }
        ?: 0
}

/** How many times the grid asks for the page holding a restored-focus channel before giving up. */
private const val MAX_CHANNEL_WINDOW_REQUESTS = 3

@Composable
fun LiveGuideGrid(
    modifier: Modifier = Modifier,
    channels: List<Channel>,
    favoriteChannelIds: Set<Long>,
    programsByChannel: Map<String, List<Program>>,
    guideWindowStart: Long,
    guideWindowEnd: Long,
    density: GuideDensity,
    labels: LiveGuideGridLabels,
    transparentOverlay: Boolean = false,
    initialFocusedChannelId: Long? = null,
    hasMoreChannels: Boolean = false,
    loadedChannelCount: Int = channels.size,
    isLoadingMoreChannels: Boolean = false,
    focusReady: Boolean = true,
    /** False under touch: the grid only scrolls to the initial channel, nothing is focused. */
    takesInitialFocus: Boolean = true,
    onChannelClick: (Channel) -> Unit,
    onChannelLongClick: ((Channel, Program?) -> Unit)? = null,
    onProgramClick: (Channel, Program) -> Unit,
    onChannelFocused: (Channel, Program?, Boolean) -> Unit,
    onProgramFocused: (Channel, Program, Boolean) -> Unit,
    onRequestMoreChannels: () -> Unit = {},
    onRequestChannelWindow: (Long) -> Boolean = { false },
    onVisibleChannelsChanged: (List<Long>) -> Unit = {},
    horizontalScrollState: ScrollState = rememberScrollState()
) {
    val portrait = isPortraitLayout()
    // The phone layouts (a phone on its side, an upright tablet) size the grid for touch. The in-player guide
    // (transparentOverlay) and TV/Wide keep their own sizes.
    val phone = currentAppLayout().isPhone && !transparentOverlay
    val tablet = phone && isRoomyPhoneLayout()
    val channelRailWidth = if (phone) LiveGuidePhoneGridMetrics.railWidth(tablet) else if (portrait) 112.dp else 180.dp
    val timelineGap = 4.dp
    val rowHeight = if (phone) LiveGuidePhoneGridMetrics.rowHeight(tablet) else when (density) {
        GuideDensity.COMPACT -> 38.dp
        GuideDensity.COMFORTABLE -> 44.dp
        GuideDensity.CINEMATIC -> 52.dp
    }
    val phoneInset = if (phone) {
        (LocalAppSpacing.current.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    val verticalListState = rememberLazyListState()
    // The window is always the same width, so an old pixel offset points at a different time once the
    // window start moves (Jump to now, day/page jumps). Reset to the fresh-open offset on a change.
    var lastWindowStart by remember { mutableStateOf(guideWindowStart) }
    LaunchedEffect(guideWindowStart) {
        if (guideWindowStart != lastWindowStart) {
            lastWindowStart = guideWindowStart
            horizontalScrollState.scrollTo(0)
        }
    }
    val requestedChannelId = remember { initialFocusedChannelId }
    var initialFocusApplied by remember { mutableStateOf(false) }
    var channelWindowRequests by remember { mutableIntStateOf(0) }
    val initialFocusIndex = liveGuideInitialFocusIndex(channels, requestedChannelId)
    val resolvedInitialChannelId = channels.getOrNull(initialFocusIndex)?.id
    val initialFocusRequester = remember { FocusRequester() }
    val channelKeys = remember(channels) { liveEpgChannelKeys(channels) }

    LaunchedEffect(channels, loadedChannelCount, hasMoreChannels, isLoadingMoreChannels, focusReady, initialFocusApplied) {
        if (initialFocusApplied || !focusReady || isLoadingMoreChannels || channels.isEmpty()) return@LaunchedEffect
        if (requestedChannelId != null && channelWindowRequests < MAX_CHANNEL_WINDOW_REQUESTS &&
            channels.none { it.id == requestedChannelId } && hasMoreChannels
        ) {
            // Ask for the page holding the target; a republish can discard the first answer, so ask
            // again (a few times) when loading ends without it. If it is not loadable (not in this
            // category, filtered out, search active) fall through and focus the first row.
            channelWindowRequests++
            if (onRequestChannelWindow(requestedChannelId)) return@LaunchedEffect
        }
        verticalListState.scrollToItem((initialFocusIndex - 2).coerceAtLeast(0))
        if (verticalListState.layoutInfo.visibleItemsInfo.none { it.index == initialFocusIndex }) {
            // Short viewport: the -2 lead-in left the target row uncomposed, so bring it in directly.
            verticalListState.scrollToItem(initialFocusIndex)
        }
        if (takesInitialFocus) {
            delay(140)
            initialFocusRequester.requestFocusSafely(target = "Live guide initial row")
        }
        initialFocusApplied = true
    }

    val currentChannels by rememberUpdatedState(channels)
    LaunchedEffect(verticalListState) {
        snapshotFlow { verticalListState.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collect { indexes ->
                val ids = indexes.mapNotNull { currentChannels.getOrNull(it)?.id }
                if (ids.isNotEmpty()) onVisibleChannelsChanged(ids)
            }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = if (phone) phoneInset else 12.dp, vertical = 2.dp)
    ) {
        val timelineViewportWidth = (maxWidth - channelRailWidth - timelineGap).coerceAtLeast(if (phone || portrait) 1.dp else 640.dp)
        val totalDuration = (guideWindowEnd - guideWindowStart).coerceAtLeast(1L)
        val visibleDurationMs = (if (phone) LiveGuidePhoneGridMetrics.visibleHours(tablet) else if (portrait) 1 else 3) * 60 * 60 * 1000L
        val calculatedTimelineWidth = timelineViewportWidth * (totalDuration.toFloat() / visibleDurationMs.toFloat())
        val totalTimelineWidth = if (calculatedTimelineWidth > timelineViewportWidth) {
            calculatedTimelineWidth
        } else {
            timelineViewportWidth
        }
        val markerStepMs = LIVE_GUIDE_MARKER_STEP_MS

        Column(modifier = Modifier.fillMaxSize()) {
            LiveGuideTimelineHeader(
                windowStart = guideWindowStart,
                windowEnd = guideWindowEnd,
                channelRailWidth = channelRailWidth,
                timelineGap = timelineGap,
                timelineViewportWidth = timelineViewportWidth,
                totalTimelineWidth = totalTimelineWidth,
                markerStepMs = markerStepMs,
                scrollState = horizontalScrollState,
                phone = phone
            )
            Spacer(modifier = Modifier.height(4.dp))
            LazyColumn(
                state = verticalListState,
                modifier = Modifier.fillMaxSize().holdFocusUntilScrolled(verticalListState, Orientation.Vertical),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(
                    items = channels,
                    key = { index, _ -> channelKeys[index] },
                    contentType = { _, _ -> "epg_channel" }
                ) { index, channel ->
                    if (index >= channels.size - 15) {
                        LaunchedEffect(channels.size, loadedChannelCount, isLoadingMoreChannels, hasMoreChannels) {
                            if (hasMoreChannels && !isLoadingMoreChannels) onRequestMoreChannels()
                        }
                    }
                    val programs = channel.guideRowKey()?.let { lookupKey ->
                        programsByChannel[lookupKey].orEmpty()
                    }.orEmpty()
                    val isFirstRow = index == 0
                    LiveGuideGridRow(
                        channel = channel,
                        isFavorite = channel.id in favoriteChannelIds,
                        programs = programs,
                        windowStart = guideWindowStart,
                        windowEnd = guideWindowEnd,
                        channelRailWidth = channelRailWidth,
                        timelineGap = timelineGap,
                        timelineViewportWidth = timelineViewportWidth,
                        totalTimelineWidth = totalTimelineWidth,
                        density = density,
                        transparentOverlay = transparentOverlay,
                        rowHeight = rowHeight,
                        markerStepMs = markerStepMs,
                        scrollState = horizontalScrollState,
                        labels = labels,
                        focusRequester = if (channel.id == resolvedInitialChannelId) initialFocusRequester else null,
                        onChannelClick = { onChannelClick(channel) },
                        onChannelLongClick = onChannelLongClick?.let { cb -> { prog -> cb(channel, prog) } },
                        onChannelFocused = { onChannelFocused(channel, it, isFirstRow) },
                        onProgramClick = { program -> onProgramClick(channel, program) },
                        onProgramFocused = { program -> onProgramFocused(channel, program, isFirstRow) },
                        phone = phone,
                        phoneTablet = tablet
                    )
                }
            }
        }
    }
}
