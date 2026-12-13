package com.streamvault.feature.live.presentation.epg.phone

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.domain.model.Channel

/**
 * Sizes of the programme grid in the wide phone layouts (a phone on its side, an upright tablet), phone plan section
 * 7.9. [tablet] is true for the upright tablet, whose rows, rail and logos are about a quarter larger.
 */
internal object LiveGuidePhoneGridMetrics {
    private val RailWidthPhone = 96.dp
    private val RailWidthTablet = 140.dp
    private val RowHeightPhone = 56.dp
    private val RowHeightTablet = 64.dp
    private val LogoSizePhone = 36.dp
    private val LogoSizeTablet = 44.dp
    private val HeaderHeightValue = 28.dp

    /** Hours the timeline shows at once. */
    private const val VISIBLE_HOURS_PHONE = 2
    private const val VISIBLE_HOURS_TABLET = 3

    fun railWidth(tablet: Boolean): Dp = if (tablet) RailWidthTablet else RailWidthPhone
    fun rowHeight(tablet: Boolean): Dp = if (tablet) RowHeightTablet else RowHeightPhone
    fun logoSize(tablet: Boolean): Dp = if (tablet) LogoSizeTablet else LogoSizePhone
    fun visibleHours(tablet: Boolean): Int = if (tablet) VISIBLE_HOURS_TABLET else VISIBLE_HOURS_PHONE

    /** Height of the time marker strip: room for a 12sp label above the tick. */
    val headerHeight: Dp get() = HeaderHeightValue
}

private val RailLogoCorner = 6.dp
private val RailIconSize = 16.dp

/**
 * Content of the channel rail cell: the logo and the channel number, with the name under it on a tablet, and small
 * icons for favourite and catch-up. A channel without a number shows its name instead. Text is 12sp or larger.
 */
@Composable
internal fun LiveGuidePhoneRailContent(
    channel: Channel,
    isFavorite: Boolean,
    hasArchive: Boolean,
    showName: Boolean,
    logoSize: Dp,
    archiveLabel: String,
    favoriteLabel: String,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val palette = BrowseColors.current
    Row(
        modifier = modifier
            .padding(horizontal = spacing.xs, vertical = spacing.xxs)
            .fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChannelLogoBadge(
            channelName = channel.name,
            logoUrl = channel.logoUrl,
            modifier = Modifier.size(logoSize),
            shape = RoundedCornerShape(RailLogoCorner),
            // Channel initials must fit the small rail logo on one line.
            textStyle = MaterialTheme.typography.labelMedium
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = if (channel.number > 0) channel.number.toString() else channel.name,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (showName && channel.number > 0) {
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isFavorite || hasArchive) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.xxs)) {
                    if (isFavorite) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = favoriteLabel,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(RailIconSize)
                        )
                    }
                    if (hasArchive) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = archiveLabel,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(RailIconSize)
                        )
                    }
                }
            }
        }
    }
}

/** The part of a programme title that always stays readable when its cell is scrolled mostly off the start edge. */
private val MinVisibleTitleWidth = 32.dp

/**
 * Keeps the text of a programme cell inside the part of the cell that is still on screen. When the cell's start has
 * scrolled off the start edge, the content is pushed in by the clipped amount and given the remaining width, so the
 * title is never lost behind a blank block. [cellStart] is the cell's offset inside the scrolling timeline.
 */
internal fun Modifier.liveGuidePhoneClippedStartInset(scrollState: ScrollState, cellStart: Dp): Modifier =
    layout { measurable, constraints ->
        val clipped = (scrollState.value - cellStart.roundToPx()).coerceAtLeast(0)
        val room = (constraints.maxWidth - MinVisibleTitleWidth.roundToPx()).coerceAtLeast(0)
        val inset = clipped.coerceAtMost(room)
        val placeable = measurable.measure(
            constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth - inset).coerceAtLeast(0))
        )
        layout(constraints.constrainWidth(placeable.width + inset), constraints.constrainHeight(placeable.height)) {
            placeable.placeRelative(inset, 0)
        }
    }

/**
 * Pixels per millisecond of the guide timeline. The scroll range is `viewport * (window / visible - 1)`, so the
 * viewport width, and from it the scale, follows from the range without reading the grid's layout. Zero until the
 * timeline has been measured.
 */
internal fun liveGuidePhonePxPerMs(maxScroll: Int, windowMs: Long, visibleMs: Long): Float {
    if (maxScroll <= 0 || visibleMs <= 0L) return 0f
    val ratio = windowMs.toFloat() / visibleMs.toFloat() - 1f
    if (ratio <= 0f) return 0f
    return maxScroll / ratio / visibleMs.toFloat()
}

/** Scroll position that puts [time] at the start edge of the timeline, kept inside the scroll range. */
internal fun liveGuidePhoneScrollFor(
    time: Long,
    leadMs: Long,
    maxScroll: Int,
    windowStart: Long,
    windowEnd: Long,
    visibleMs: Long
): Int {
    val pxPerMs = liveGuidePhonePxPerMs(maxScroll, windowEnd - windowStart, visibleMs)
    if (pxPerMs <= 0f) return 0
    return ((time - leadMs - windowStart) * pxPerMs).toInt().coerceIn(0, maxScroll)
}

/** True when [time] lies in the part of the timeline that is on screen at [scroll]. */
internal fun liveGuidePhoneIsTimeOnScreen(
    time: Long,
    scroll: Int,
    maxScroll: Int,
    windowStart: Long,
    windowEnd: Long,
    visibleMs: Long
): Boolean {
    val pxPerMs = liveGuidePhonePxPerMs(maxScroll, windowEnd - windowStart, visibleMs)
    // Not measured yet: treat as on screen so the "Now" pill does not flash in on first composition.
    if (pxPerMs <= 0f) return true
    if (time < windowStart || time >= windowEnd) return false
    val x = (time - windowStart) * pxPerMs
    return x >= scroll && x <= scroll + visibleMs * pxPerMs
}
