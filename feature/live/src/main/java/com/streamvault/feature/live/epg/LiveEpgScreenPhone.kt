package com.streamvault.feature.live.epg

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.phone.PhonePullToRefresh
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvPrimaryButton
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.core.ui.layout.isWidePhoneLayout
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.feature.live.R
import com.streamvault.feature.live.presentation.epg.LiveGuideContentMessage
import com.streamvault.feature.live.presentation.epg.LiveGuideContentMode
import com.streamvault.feature.live.presentation.epg.LiveGuideDayLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideGrid
import com.streamvault.feature.live.presentation.epg.LiveGuideGridLabels
import com.streamvault.feature.live.presentation.epg.LiveGuideMessageState
import com.streamvault.feature.live.presentation.epg.LiveGuideNowProvider
import com.streamvault.feature.live.presentation.epg.currentLiveGuideNow
import com.streamvault.feature.live.presentation.epg.liveGuideContentMode
import com.streamvault.feature.live.presentation.epg.liveGuideOptionsDayStart
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneDaySheet
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneGridMetrics
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneNowNextList
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneScheduleSheet
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneTimeChip
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneTimeChipRow
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneToolbar
import com.streamvault.feature.live.presentation.epg.phone.liveGuidePhoneDayChipLabel
import com.streamvault.feature.live.presentation.epg.phone.liveGuidePhoneHourChipTimes
import com.streamvault.feature.live.presentation.epg.phone.liveGuidePhoneInnerGutter
import com.streamvault.feature.live.presentation.epg.phone.liveGuidePhoneIsTimeOnScreen
import com.streamvault.feature.live.presentation.epg.phone.liveGuidePhoneScrollFor
import com.streamvault.feature.live.presentation.model.guideRowKey
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.feature.live.presentation.time.createLiveTimeFormatter
import com.streamvault.feature.live.presentation.time.rememberSystemZoneId
import java.time.Instant
import kotlinx.coroutines.launch

/** Where "Now" sits in the grid after the "Now" chip or pill scrolls to it: a quarter of the visible time in. */
private const val NOW_LEAD_DIVISOR = 4L

/** Length of a synthesized programme for a channel with no schedule, as the TV long-press does. */
private const val FALLBACK_PROGRAM_MS = 60L * 60L * 1000L

/**
 * The guide in the phone layouts, drawn inside the shell in place of `LiveGuideContent`.
 *
 * Upright phone: a "now and next" list, one card per channel. Phone on its side and upright tablet: the time grid
 * sized for touch. Both share a compact toolbar and a time chip row. State and view-model calls stay in
 * [LiveEpgScreen]; this reads [uiState] and calls the callbacks it is given, which are the TV screen's own.
 */
@Composable
internal fun LiveEpgPhoneContent(
    uiState: EpgUiState,
    contentMessage: LiveGuideContentMessage?,
    selectedCategoryName: String,
    onOpenCategoryPicker: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenOptions: () -> Unit,
    onPlayChannel: (Channel) -> Unit,
    onProgramClick: (Channel, Program) -> Unit,
    onJumpToNow: () -> Unit,
    onJumpToDay: (Long) -> Unit,
    onRefresh: () -> Unit,
    onRequestMoreChannels: () -> Unit,
    onRequestChannelWindow: (Long) -> Boolean,
    onVisibleChannelsChanged: (List<Long>) -> Unit,
    modifier: Modifier = Modifier,
    /** The channel the guide was opened for; the list starts there. */
    initialChannelId: Long? = null
) {
    val searchLabel = stringResource(R.string.epg_search_label)
    val optionsLabel = stringResource(R.string.epg_options_short)
    Column(
        modifier = modifier.fillMaxSize()
    ) {
        when (liveGuideContentMode(uiState.isInitialLoading, uiState.channels.isNotEmpty(), contentMessage != null)) {
            LiveGuideContentMode.INITIAL_LOADING -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.epg_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary
                    )
                }
            }

            LiveGuideContentMode.MESSAGE -> {
                val message = requireNotNull(contentMessage)
                LiveGuidePhoneToolbar(
                    categoryName = selectedCategoryName,
                    searchLabel = searchLabel,
                    optionsLabel = optionsLabel,
                    onOpenCategoryPicker = onOpenCategoryPicker,
                    onOpenSearch = onOpenSearch,
                    onOpenOptions = onOpenOptions
                )
                LiveGuideMessageState(
                    modifier = Modifier.weight(1f),
                    title = message.title,
                    subtitle = message.subtitle,
                    actionLabel = message.actionLabel,
                    onAction = message.onAction
                )
            }

            LiveGuideContentMode.GRID -> {
                LiveGuideNowProvider {
                    LiveEpgPhoneGuide(
                        uiState = uiState,
                        selectedCategoryName = selectedCategoryName,
                        searchLabel = searchLabel,
                        optionsLabel = optionsLabel,
                        onOpenCategoryPicker = onOpenCategoryPicker,
                        onOpenSearch = onOpenSearch,
                        onOpenOptions = onOpenOptions,
                        onPlayChannel = onPlayChannel,
                        onProgramClick = onProgramClick,
                        onJumpToNow = onJumpToNow,
                        onJumpToDay = onJumpToDay,
                        onRefresh = onRefresh,
                        onRequestMoreChannels = onRequestMoreChannels,
                        onRequestChannelWindow = onRequestChannelWindow,
                        onVisibleChannelsChanged = onVisibleChannelsChanged,
                        initialChannelId = initialChannelId
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveEpgPhoneGuide(
    uiState: EpgUiState,
    selectedCategoryName: String,
    searchLabel: String,
    optionsLabel: String,
    onOpenCategoryPicker: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenOptions: () -> Unit,
    onPlayChannel: (Channel) -> Unit,
    onProgramClick: (Channel, Program) -> Unit,
    onJumpToNow: () -> Unit,
    onJumpToDay: (Long) -> Unit,
    onRefresh: () -> Unit,
    onRequestMoreChannels: () -> Unit,
    onRequestChannelWindow: (Long) -> Boolean,
    onVisibleChannelsChanged: (List<Long>) -> Unit,
    initialChannelId: Long?
) {
    val spacing = LocalAppSpacing.current
    val wide = isWidePhoneLayout()
    val tablet = isRoomyPhoneLayout()
    val zone = rememberSystemZoneId()
    val appTimeFormat = LocalLiveTimeFormat.current
    val timeFormatter = remember(appTimeFormat) { appTimeFormat.createLiveTimeFormatter() }
    val scope = rememberCoroutineScope()
    val now = currentLiveGuideNow()

    // The hour the user picked in the chip row, or null for "Now" (the guide's own clock). A picked hour that has left
    // the loaded window falls back to "Now".
    var selectedTime by rememberSaveable { mutableStateOf<Long?>(null) }
    var showDayPicker by rememberSaveable { mutableStateOf(false) }
    var scheduleChannelId by rememberSaveable { mutableStateOf<Long?>(null) }

    val windowStart = uiState.guideWindowStart
    val windowEnd = uiState.guideWindowEnd
    val following = uiState.isFollowingNow
    val baseTime = if (following) now else uiState.guideAnchorTime
    val chosenTime = selectedTime?.takeIf { it >= windowStart && it < windowEnd }
    val displayTime = chosenTime ?: baseTime
    val hourTimes = liveGuidePhoneHourChipTimes(baseTime, windowStart, windowEnd, zone)
    val dayLabels = LiveGuideDayLabels(
        section = stringResource(R.string.epg_day_selector_label),
        yesterday = stringResource(R.string.epg_day_yesterday),
        today = stringResource(R.string.epg_day_today),
        tomorrow = stringResource(R.string.epg_day_tomorrow)
    )
    val selectedDayStart = liveGuideOptionsDayStart(windowStart, EpgViewModel.LOOKBACK_MS)
    val noScheduleLabel = stringResource(R.string.epg_no_schedule_short)
    val nowLabel = stringResource(R.string.epg_jump_now)

    // Grid-only state: the one horizontal scroll position every row and the time header share.
    val visibleMs = LiveGuidePhoneGridMetrics.visibleHours(tablet) * 60L * 60L * 1000L
    val gridScroll = rememberScrollState()
    val programmaticScroll = remember { booleanArrayOf(false) }
    val nowOnScreen by remember(now, windowStart, windowEnd, visibleMs) {
        derivedStateOf {
            liveGuidePhoneIsTimeOnScreen(now, gridScroll.value, gridScroll.maxValue, windowStart, windowEnd, visibleMs)
        }
    }
    if (wide) {
        // Dragging the grid by hand ends the chip selection, so no chip claims a position the grid has left.
        LaunchedEffect(gridScroll) {
            snapshotFlow { gridScroll.isScrollInProgress }.collect { inProgress ->
                if (inProgress && !programmaticScroll[0]) selectedTime = null
            }
        }
        LaunchedEffect(uiState.selectedCategoryId) { gridScroll.scrollTo(0) }
    }

    fun scrollGridTo(time: Long, leadMs: Long) {
        scope.launch {
            val target = liveGuidePhoneScrollFor(
                time = time,
                leadMs = leadMs,
                maxScroll = gridScroll.maxValue,
                windowStart = windowStart,
                windowEnd = windowEnd,
                visibleMs = visibleMs
            )
            programmaticScroll[0] = true
            try {
                gridScroll.animateScrollTo(target)
            } finally {
                programmaticScroll[0] = false
            }
        }
    }

    fun goToNow() {
        selectedTime = null
        if (following && now >= windowStart && now < windowEnd) {
            if (wide) scrollGridTo(now, visibleMs / NOW_LEAD_DIVISOR)
        } else {
            onJumpToNow()
        }
    }

    val chips = buildList {
        add(
            LiveGuidePhoneTimeChip(
                key = "now",
                label = nowLabel,
                selected = chosenTime == null && following && (!wide || nowOnScreen),
                onClick = { goToNow() }
            )
        )
        if (!following && chosenTime == null) {
            // Showing another day at its own clock time: the chip for that time is the selected one.
            add(
                LiveGuidePhoneTimeChip(
                    key = "anchor",
                    label = timeFormatter.format(Instant.ofEpochMilli(baseTime).atZone(zone)),
                    selected = true,
                    onClick = {}
                )
            )
        }
        hourTimes.forEach { hour ->
            add(
                LiveGuidePhoneTimeChip(
                    key = "hour:$hour",
                    label = timeFormatter.format(Instant.ofEpochMilli(hour).atZone(zone)),
                    selected = chosenTime == hour,
                    onClick = {
                        selectedTime = hour
                        if (wide) scrollGridTo(hour, 0L)
                    }
                )
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // A wide window has room for the time chips on the toolbar line, which leaves the grid one more row.
        LiveGuidePhoneToolbar(
            categoryName = selectedCategoryName,
            searchLabel = searchLabel,
            optionsLabel = optionsLabel,
            dayLabel = liveGuidePhoneDayChipLabel(selectedDayStart, dayLabels),
            onOpenCategoryPicker = onOpenCategoryPicker,
            onOpenDayPicker = { showDayPicker = true },
            onOpenSearch = onOpenSearch,
            onOpenOptions = onOpenOptions,
            inlineChips = chips.takeIf { wide }
        )
        if (!wide) {
            LiveGuidePhoneTimeChipRow(
                chips = chips,
                modifier = Modifier.padding(top = LocalAppSpacing.current.xs)
            )
        }
        Spacer(modifier = Modifier.height(LocalAppSpacing.current.xs))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            PhonePullToRefresh(
                isRefreshing = uiState.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                if (wide) {
                    key(uiState.selectedCategoryId, uiState.focusRestoreGeneration) {
                        LiveGuideGrid(
                            modifier = Modifier.fillMaxSize(),
                            channels = uiState.channels,
                            favoriteChannelIds = uiState.favoriteChannelIds,
                            programsByChannel = uiState.programsByChannel,
                            guideWindowStart = windowStart,
                            guideWindowEnd = windowEnd,
                            density = uiState.selectedDensity,
                            labels = LiveGuideGridLabels(
                                noSchedule = noScheduleLabel,
                                archiveBadge = stringResource(R.string.player_archive_badge),
                                favoriteBadge = stringResource(R.string.epg_favorite_badge)
                            ),
                            hasMoreChannels = uiState.hasMoreChannels,
                            loadedChannelCount = uiState.loadedChannelCount,
                            isLoadingMoreChannels = uiState.isLoadingMoreChannels,
                            // Nothing is focused under touch: the grid only scrolls, and only to a channel it was opened for.
                            initialFocusedChannelId = initialChannelId,
                            focusReady = initialChannelId != null && !uiState.isRefreshing,
                            takesInitialFocus = false,
                            onChannelClick = onPlayChannel,
                            onChannelLongClick = { channel, program ->
                                val start = System.currentTimeMillis()
                                onProgramClick(
                                    channel,
                                    program ?: Program(
                                        channelId = channel.id.toString(),
                                        title = channel.name,
                                        startTime = start,
                                        endTime = start + FALLBACK_PROGRAM_MS
                                    )
                                )
                            },
                            onProgramClick = onProgramClick,
                            onChannelFocused = { _, _, _ -> },
                            onProgramFocused = { _, _, _ -> },
                            onRequestMoreChannels = onRequestMoreChannels,
                            onRequestChannelWindow = onRequestChannelWindow,
                            onVisibleChannelsChanged = onVisibleChannelsChanged,
                            horizontalScrollState = gridScroll
                        )
                    }
                } else {
                    LiveGuidePhoneNowNextList(
                        modifier = Modifier.fillMaxSize(),
                        channels = uiState.channels,
                        favoriteChannelIds = uiState.favoriteChannelIds,
                        programsByChannel = uiState.programsByChannel,
                        windowStart = windowStart,
                        windowEnd = windowEnd,
                        displayTime = displayTime,
                        hasMoreChannels = uiState.hasMoreChannels,
                        loadedChannelCount = uiState.loadedChannelCount,
                        isLoadingMoreChannels = uiState.isLoadingMoreChannels,
                        noScheduleLabel = noScheduleLabel,
                        onPlayChannel = onPlayChannel,
                        onProgramClick = onProgramClick,
                        onOpenSchedule = { channel -> scheduleChannelId = channel.id },
                        onRequestMoreChannels = onRequestMoreChannels,
                        onVisibleChannelsChanged = onVisibleChannelsChanged,
                        initialChannelId = initialChannelId.takeUnless { uiState.isRefreshing },
                        onRequestChannelWindow = onRequestChannelWindow
                    )
                }
            }
            if (wide && !nowOnScreen) {
                // The one filled primary of the grid: it brings the timeline back to the current time.
                TvPrimaryButton(
                    onClick = { goToNow() },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(spacing.md)
                ) {
                    Text(text = nowLabel, maxLines = 1)
                }
            }
        }
    }

    if (showDayPicker) {
        LiveGuidePhoneDaySheet(
            selectedDayStart = selectedDayStart,
            labels = dayLabels,
            onDaySelected = { dayStart ->
                selectedTime = null
                onJumpToDay(dayStart)
            },
            onDismiss = { showDayPicker = false }
        )
    }

    val scheduleChannel = scheduleChannelId?.let { id -> uiState.channels.firstOrNull { it.id == id } }
    if (scheduleChannel != null) {
        val schedulePrograms = remember(scheduleChannel, uiState.programsByChannel) {
            scheduleChannel.guideRowKey()?.let { uiState.programsByChannel[it] }.orEmpty()
        }
        LiveGuidePhoneScheduleSheet(
            channel = scheduleChannel,
            programs = schedulePrograms,
            windowStart = windowStart,
            windowEnd = windowEnd,
            now = now,
            noScheduleLabel = noScheduleLabel,
            onProgramClick = { program -> onProgramClick(scheduleChannel, program) },
            onDismiss = { scheduleChannelId = null }
        )
    }
}
