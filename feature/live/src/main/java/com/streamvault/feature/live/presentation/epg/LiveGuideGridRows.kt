package com.streamvault.feature.live.presentation.epg

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import com.streamvault.core.ui.design.requestFocusSafely
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseFocusSpec
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.OnSurface
import com.streamvault.core.ui.design.browse.OnSurfaceDim
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneGridMetrics
import com.streamvault.feature.live.presentation.epg.phone.LiveGuidePhoneRailContent
import com.streamvault.feature.live.presentation.epg.phone.liveGuidePhoneClippedStartInset
import com.streamvault.core.ui.design.browse.SurfaceElevated
import com.streamvault.core.ui.design.browse.SurfaceHighlight
import com.streamvault.core.ui.design.browse.TextPrimary
import com.streamvault.core.ui.design.browse.TextSecondary
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Program
import com.streamvault.domain.playback.archivePlaybackCapability
import com.streamvault.feature.live.presentation.components.LiveFocusedMarqueeText
import com.streamvault.feature.live.presentation.time.LocalLiveTimeFormat
import com.streamvault.feature.live.presentation.time.createLiveTimeFormatter
import java.time.Instant
import com.streamvault.feature.live.presentation.time.rememberSystemZoneId
import java.time.ZoneId
import kotlin.math.max

data class LiveGuideGridLabels(
    val noSchedule: String,
    val archiveBadge: String,
    val favoriteBadge: String
)

fun List<Program>.liveCurrentProgramAt(now: Long): Program? =
    firstOrNull { now in it.startTime until it.endTime }

@Composable
fun LiveGuideGridRow(
    channel: Channel,
    isFavorite: Boolean,
    programs: List<Program>,
    windowStart: Long,
    windowEnd: Long,
    channelRailWidth: Dp,
    timelineGap: Dp,
    timelineViewportWidth: Dp,
    totalTimelineWidth: Dp,
    density: GuideDensity,
    transparentOverlay: Boolean,
    rowHeight: Dp,
    markerStepMs: Long,
    scrollState: androidx.compose.foundation.ScrollState,
    labels: LiveGuideGridLabels,
    focusRequester: FocusRequester? = null,
    onChannelClick: () -> Unit,
    onChannelLongClick: ((Program?) -> Unit)? = null,
    onChannelFocused: (Program?) -> Unit,
    onProgramClick: (Program) -> Unit,
    onProgramFocused: (Program) -> Unit,
    phone: Boolean = false,
    phoneTablet: Boolean = false
) {
    var isFocused by remember { mutableStateOf(false) }
    // Start order is the D-pad order; invalid, off-window, duplicate and overlapping
    // programmes are resolved up front so no invisible focus stops are composed.
    val cells = remember(programs, windowStart, windowEnd) {
        prepareLiveGuideRowCells(programs, windowStart, windowEnd)
    }
    val focusedCell = remember { FocusedGuideCell() }
    // Read while composing, before the old cells are removed and report that they lost focus.
    val lostFocusAt = remember(cells) {
        focusedCell.key?.let { key -> focusedCell.time.takeIf { cells.none { it.key == key } } }
    }
    val refocusKey = lostFocusAt?.let { liveGuideRefocusCell(cells, it)?.key }
    val refocusRequester = remember { FocusRequester() }
    val railFocusRequester = remember { FocusRequester() }
    LaunchedEffect(cells) {
        if (lostFocusAt == null) return@LaunchedEffect
        val target = if (refocusKey != null) refocusRequester else railFocusRequester
        target.requestFocusSafely(target = "Live guide programme after a change")
    }
    // Over video the cell sits on a black scrim of at least 55%, so its text is white (rule 9).
    val onScrim = transparentOverlay && !isFocused
    val ink = if (onScrim) Color.White else BrowseColors.TextPrimary
    val inkDim = if (onScrim) Color.White else BrowseColors.TextSecondary
    val now = currentLiveGuideNow()
    val currentProgram by remember(programs, now) {
        derivedStateOf { programs.liveCurrentProgramAt(now) }
    }
    val hasUsableArchive = channel.archivePlaybackCapability().canBuildReplayCandidate
    val totalDuration = (windowEnd - windowStart).coerceAtLeast(1L)
    val channelPaddingVertical = when (density) {
        GuideDensity.COMPACT -> 3.dp
        GuideDensity.COMFORTABLE -> 4.dp
        GuideDensity.CINEMATIC -> 5.dp
    }
    val channelLogoSize = when (density) {
        GuideDensity.COMPACT -> 22.dp
        GuideDensity.COMFORTABLE -> 24.dp
        GuideDensity.CINEMATIC -> 26.dp
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TvClickableSurface(
            onClick = onChannelClick,
            onLongClick = onChannelLongClick?.let { cb ->
                {
                    val prog = currentProgram
                        ?: programs.minByOrNull { kotlin.math.abs(it.startTime - now) }
                    cb(prog)
                }
            },
            modifier = Modifier
                .width(channelRailWidth)
                .fillMaxHeight()
                .focusRequester(railFocusRequester)
                .then(
                    if (focusRequester != null) {
                        Modifier.focusRequester(focusRequester)
                    } else {
                        Modifier
                    }
                )
                .onFocusChanged {
                    if (it.isFocused && !isFocused) {
                        onChannelFocused(currentProgram)
                    }
                    isFocused = it.isFocused
                },
            colors = ClickableSurfaceDefaults.colors(
                containerColor = if (transparentOverlay) GuideScrim else BrowseColors.SurfaceElevated,
                focusedContainerColor = BrowseColors.SurfaceAccent
            ),
            shape = ClickableSurfaceDefaults.shape(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(
                    border = BorderStroke(BrowseFocusSpec.BorderWidth, BrowseColors.Focus),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
                )
            )
        ) {
            if (phone) LiveGuidePhoneRailContent(
                channel = channel,
                isFavorite = isFavorite,
                hasArchive = hasUsableArchive,
                showName = phoneTablet,
                logoSize = LiveGuidePhoneGridMetrics.logoSize(phoneTablet),
                archiveLabel = labels.archiveBadge,
                favoriteLabel = labels.favoriteBadge
            ) else Row(
                modifier = Modifier
                    .padding(horizontal = 7.dp, vertical = channelPaddingVertical)
                    .fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (channelRailWidth >= 150.dp) ChannelLogoBadge(
                    channelName = channel.name,
                    logoUrl = channel.logoUrl,
                    modifier = Modifier
                        .width(channelLogoSize)
                        .height(channelLogoSize),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    LiveFocusedMarqueeText(
                        text = channel.displayNumber?.let { "$it. ${channel.name}" } ?: channel.name,
                        isFocused = isFocused,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (onScrim) ink else if (isFocused) TextPrimary else OnSurface,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = currentProgram?.title ?: labels.noSchedule,
                        style = MaterialTheme.typography.labelSmall,
                        color = inkDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // An icon, not a text pill: the pill took about 60 dp from the name and cut it to a dozen characters.
                if (isFavorite || hasUsableArchive) {
                    Icon(
                        imageVector = if (hasUsableArchive) Icons.Default.History else Icons.Default.Star,
                        contentDescription = if (hasUsableArchive) labels.archiveBadge else labels.favoriteBadge,
                        tint = ink,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(timelineGap))

        Box(
            modifier = Modifier
                .width(timelineViewportWidth)
                .fillMaxHeight()
                .background(
                    if (transparentOverlay) GuideScrim else BrowseColors.SurfaceElevated,
                    androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
                )
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
        ) {
            Row(
                modifier = Modifier
                    .width(totalTimelineWidth)
                    .horizontalScroll(scrollState)
            ) {
                Box(
                    modifier = Modifier
                        .width(totalTimelineWidth)
                        .fillMaxHeight()
                ) {
                    val markers = remember(windowStart, windowEnd, markerStepMs) {
                        liveGuideTimelineMarkers(windowStart, windowEnd, markerStepMs)
                    }
                    markers.forEach { marker ->
                        val markerRatio = (marker - windowStart).toFloat() / totalDuration.toFloat()
                        Box(
                            modifier = Modifier
                                .padding(start = totalTimelineWidth * markerRatio)
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(AppColors.Divider)
                        )
                    }
                    if (programs.isEmpty() && phone) {
                        // The rail shows no programme title on a phone, so the empty row says so itself, kept at the
                        // visible start of the timeline instead of the middle of the whole window.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .offset { IntOffset(scrollState.value, 0) },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = labels.noSchedule,
                                style = MaterialTheme.typography.labelMedium,
                                color = BrowseColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = LocalAppSpacing.current.sm)
                            )
                        }
                    } else if (programs.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(labels.noSchedule, color = if (transparentOverlay) Color.White else BrowseColors.TextSecondary)
                        }
                    } else {
                        cells.forEachIndexed { index, cell ->
                            val program = cell.program
                            // Keyed by programme, so focus follows it when earlier cells come and go.
                            key(cell.key) {
                                LiveGuideProgramItem(
                                    program = program,
                                    visibleStart = cell.visibleStart,
                                    visibleEnd = cell.visibleEnd,
                                    nextProgramStart = cells.getOrNull(index + 1)?.visibleStart,
                                    density = density,
                                    transparentOverlay = transparentOverlay,
                                    windowStart = windowStart,
                                    windowEnd = windowEnd,
                                    totalTimelineWidth = totalTimelineWidth,
                                    onClick = { onProgramClick(program) },
                                    onFocused = { onProgramFocused(program) },
                                    modifier = Modifier
                                        .then(
                                            if (cell.key == refocusKey) {
                                                Modifier.focusRequester(refocusRequester)
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                focusedCell.key = cell.key
                                                focusedCell.time = cell.visibleStart
                                            } else if (focusedCell.key == cell.key) {
                                                focusedCell.key = null
                                            }
                                        },
                                    phone = phone,
                                    scrollState = if (phone) scrollState else null
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LiveGuideProgramItem(
    program: Program,
    density: GuideDensity,
    transparentOverlay: Boolean,
    windowStart: Long,
    windowEnd: Long,
    totalTimelineWidth: Dp,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
    visibleStart: Long = max(program.startTime, windowStart),
    visibleEnd: Long = minOf(program.endTime, windowEnd),
    nextProgramStart: Long? = null,
    phone: Boolean = false,
    scrollState: androidx.compose.foundation.ScrollState? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    val now = currentLiveGuideNow()
    val isCurrent = now in program.startTime until program.endTime

    val appTimeFormat = LocalLiveTimeFormat.current
    val format = remember(appTimeFormat) { appTimeFormat.createLiveTimeFormatter() }
    val zone = rememberSystemZoneId()
    val startStr = remember(program.startTime, format, zone) {
        format.format(Instant.ofEpochMilli(program.startTime).atZone(zone))
    }
    val endStr = remember(program.endTime, format, zone) {
        format.format(Instant.ofEpochMilli(program.endTime).atZone(zone))
    }
    val totalDuration = (windowEnd - windowStart).coerceAtLeast(1L)
    val startRatio = ((visibleStart - windowStart).toFloat() / totalDuration.toFloat()).coerceIn(0f, 1f)
    val widthRatio = ((visibleEnd - visibleStart).toFloat() / totalDuration.toFloat()).coerceIn(0f, 1f)
    val itemStart = totalTimelineWidth * startRatio
    val minimumItemWidth = when (density) {
        GuideDensity.COMPACT -> 40.dp
        GuideDensity.COMFORTABLE -> 48.dp
        GuideDensity.CINEMATIC -> 56.dp
    }
    val nextStartDp = nextProgramStart?.let { next ->
        val nextRatio = ((max(next, windowStart) - windowStart).toFloat() / totalDuration.toFloat()).coerceIn(0f, 1f)
        (totalTimelineWidth * nextRatio).value
    }
    val itemWidth = liveGuideCellWidthDp(
        naturalWidthDp = (totalTimelineWidth * widthRatio).value,
        minimumWidthDp = minimumItemWidth.value,
        startDp = itemStart.value,
        nextStartDp = nextStartDp
    ).dp
    val cellFocusable = liveGuideCellFocusable(itemWidth.value)
    val isCompactCell = itemWidth < 148.dp
    val isVeryCompactCell = itemWidth < 116.dp
    val outerVerticalPadding = when (density) {
        GuideDensity.COMPACT -> 2.dp
        GuideDensity.COMFORTABLE -> 2.dp
        GuideDensity.CINEMATIC -> 3.dp
    }
    val innerHorizontalPadding = when {
        isVeryCompactCell -> 5.dp
        isCompactCell -> 6.dp
        else -> 8.dp
    }
    val innerVerticalPadding = when (density) {
        GuideDensity.COMPACT -> 2.dp
        GuideDensity.COMFORTABLE -> 3.dp
        GuideDensity.CINEMATIC -> 4.dp
    }
    val titleStyle = when {
        // Phone layouts never go below 12sp: short cells keep one line of 12sp, longer ones the larger title.
        phone && isCompactCell -> MaterialTheme.typography.labelMedium
        phone -> MaterialTheme.typography.labelLarge
        isVeryCompactCell -> MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            lineHeight = 11.sp
        )
        isCompactCell || density == GuideDensity.COMPACT -> MaterialTheme.typography.labelMedium.copy(
            fontSize = 11.sp,
            lineHeight = 12.sp
        )
        else -> MaterialTheme.typography.labelLarge.copy(
            fontSize = 12.sp,
            lineHeight = 14.sp
        )
    }
    val timeStyle = when {
        phone -> MaterialTheme.typography.labelMedium
        isCompactCell || density == GuideDensity.COMPACT -> MaterialTheme.typography.labelSmall.copy(
            fontSize = 9.sp,
            lineHeight = 10.sp
        )
        else -> MaterialTheme.typography.labelSmall.copy(
            fontSize = 10.sp,
            lineHeight = 11.sp
        )
    }

    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .padding(start = itemStart, top = outerVerticalPadding, bottom = outerVerticalPadding)
            .width(itemWidth)
            .fillMaxHeight()
            .focusProperties { canFocus = cellFocusable }
            .onFocusChanged {
                if (it.isFocused && !isFocused) {
                    onFocused()
                }
                isFocused = it.isFocused
            },
        colors = ClickableSurfaceDefaults.colors(
            containerColor = when {
                transparentOverlay -> GuideScrim
                isCurrent -> BrowseColors.SelectedContainer
                else -> BrowseColors.SurfaceElevated
            },
            focusedContainerColor = BrowseColors.SurfaceAccent
        ),
        shape = ClickableSurfaceDefaults.shape(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = BorderStroke(1.dp, AppColors.Outline),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
            ),
            focusedBorder = Border(
                border = BorderStroke(BrowseFocusSpec.BorderWidth, BrowseColors.Focus),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
            )
        )
    ) {
        val onScrim = transparentOverlay && !isFocused
        val titleInk = when {
            isFocused -> BrowseColors.TextPrimary
            onScrim -> Color.White
            isCurrent -> BrowseColors.OnSelectedContainer
            else -> BrowseColors.TextPrimary
        }
        val timeInk = when {
            isFocused -> BrowseColors.TextSecondary
            onScrim -> Color.White
            isCurrent -> BrowseColors.OnSelectedContainer
            else -> BrowseColors.TextSecondary
        }
        Row(
            modifier = Modifier
                .padding(horizontal = innerHorizontalPadding, vertical = innerVerticalPadding)
                .fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(innerHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isCurrent) {
                // Shape cue for "on now" so the state never relies on the container colour alone.
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(if (onScrim) Color.White else titleInk, androidx.compose.foundation.shape.RoundedCornerShape(2.dp))
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        // The start of a cell scrolled off the start edge is clipped; keep the title in what is left.
                        if (phone && scrollState != null) {
                            Modifier.liveGuidePhoneClippedStartInset(scrollState, itemStart)
                        } else {
                            Modifier
                        }
                    ),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = program.title,
                    style = titleStyle,
                    color = titleInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!isVeryCompactCell && !(phone && isCompactCell)) {
                    Text(
                        text = "$startStr - $endStr",
                        style = timeStyle,
                        color = timeInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Black scrim (at least 55%) behind guide text that sits over video. */
private val GuideScrim = Color.Black.copy(alpha = 0.62f)

/**
 * Width of a programme cell. Short programmes are widened to [minimumWidthDp] so they stay
 * focusable, but never past the next programme's start: overlapping focusable cells skew the
 * geometric D-pad search. A programme squeezed below 1dp stays a 1dp sliver rather than vanishing.
 */
internal fun liveGuideCellWidthDp(
    naturalWidthDp: Float,
    minimumWidthDp: Float,
    startDp: Float,
    nextStartDp: Float?
): Float {
    val widened = maxOf(naturalWidthDp, minimumWidthDp)
    val room = nextStartDp?.let { it - startDp } ?: return widened
    return minOf(widened, room).coerceAtLeast(1f)
}


/** Cells narrower than this (dp) are not drawn usefully, so they must not be D-pad stops. */
internal const val LIVE_GUIDE_MIN_FOCUSABLE_CELL_DP = 12f

internal fun liveGuideCellFocusable(widthDp: Float): Boolean = widthDp >= LIVE_GUIDE_MIN_FOCUSABLE_CELL_DP

/** A programme plus the part of it that is actually laid out inside the guide window. */
internal data class LiveGuideRowCell(
    val program: Program,
    val visibleStart: Long,
    val visibleEnd: Long
) {
    /** Identifies the cell across data changes; unique within a row. */
    val key: Pair<Long, String> get() = program.startTime to program.title
}

/** The cell that holds focus, so that a change which removes it can hand focus on. */
private class FocusedGuideCell {
    var key: Pair<Long, String>? = null
    var time: Long = 0L
}

/** The cell to focus when the focused one is gone: the one covering [time], else the nearest after it. */
internal fun liveGuideRefocusCell(cells: List<LiveGuideRowCell>, time: Long): LiveGuideRowCell? =
    cells.firstOrNull { it.visibleEnd > time } ?: cells.lastOrNull()

/**
 * Prepares a row's programmes for layout: drops programmes with stop <= start or no overlap with
 * [windowStart, windowEnd), dedupes by (startTime, title), orders by start and clips an overlapped earlier
 * programme's visible end to the next programme's start so cells never stack and later programmes stay
 * visible. Programmes with nothing left are dropped.
 */
internal fun prepareLiveGuideRowCells(
    programs: List<Program>,
    windowStart: Long,
    windowEnd: Long
): List<LiveGuideRowCell> {
    val result = ArrayList<LiveGuideRowCell>(programs.size)
    programs.asSequence()
        .filter { it.endTime > it.startTime && it.endTime > windowStart && it.startTime < windowEnd }
        .distinctBy { it.startTime to it.title }
        .sortedBy { it.startTime }
        .forEach { program ->
            var visibleStart = max(program.startTime, windowStart)
            val visibleEnd = minOf(program.endTime, windowEnd)
            val previous = result.lastOrNull()
            if (previous != null && visibleStart < previous.visibleEnd) {
                if (visibleStart > previous.visibleStart) {
                    // A later programme keeps its own start; the longer earlier one gives way, so a
                    // "live coverage" block cannot hide the schedule behind it.
                    result[result.lastIndex] = previous.copy(visibleEnd = visibleStart)
                } else {
                    visibleStart = previous.visibleEnd
                }
            }
            if (visibleEnd > visibleStart) {
                result.add(LiveGuideRowCell(program, visibleStart, visibleEnd))
            }
        }
    return result
}
