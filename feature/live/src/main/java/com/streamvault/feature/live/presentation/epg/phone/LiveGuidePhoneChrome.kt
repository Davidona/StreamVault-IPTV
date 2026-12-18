package com.streamvault.feature.live.presentation.epg.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.AppFilterChip
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.feature.live.presentation.epg.LiveGuideDayLabels
import com.streamvault.feature.live.presentation.epg.dayRelativeLabel
import com.streamvault.feature.live.presentation.epg.shiftGuideDayStart
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

private val PillChevronSize = 18.dp

/** Widest the category pill grows when the time chips share its line. */
private val CategoryPillMaxWidth = 220.dp

/** How many full hours follow the "Now" chip. Three fit beside the day chip on a 360dp phone without a long scroll. */
private const val HOUR_CHIP_COUNT = 3

/** Days offered by the day picker, relative to the shown day: the same -1..+3 the TV day row offers. */
private val DayPickerOffsets = -1L..3L

/** Padding that puts content on the screen gutter: the shell already pads by [LocalPhoneContentGutter]. */
@Composable
internal fun liveGuidePhoneInnerGutter(): Dp =
    (LocalAppSpacing.current.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)

/** `edgeBleed` for a `FocusSafeLazyColumn` whose items must reach the screen edges. */
@Composable
internal fun liveGuidePhoneListEdgeBleed(): Dp =
    (LocalPhoneContentGutter.current - FocusOverflowPadding).coerceAtLeast(0.dp)

/**
 * The compact toolbar row that replaces the TV toolbar: a category pill that opens the category picker, the day
 * pill (when [dayLabel] is given), then the search and options actions, all at least 48dp by 48dp. With
 * [inlineChips] (a wide window) the time chips sit on the same line between the category and the day.
 */
@Composable
internal fun LiveGuidePhoneToolbar(
    categoryName: String,
    searchLabel: String,
    optionsLabel: String,
    onOpenCategoryPicker: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenOptions: () -> Unit,
    modifier: Modifier = Modifier,
    dayLabel: String? = null,
    onOpenDayPicker: () -> Unit = {},
    inlineChips: List<LiveGuidePhoneTimeChip>? = null
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = liveGuidePhoneInnerGutter()),
        horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TvSecondaryButton(
            onClick = onOpenCategoryPicker,
            modifier = if (inlineChips == null) Modifier.weight(1f) else Modifier.widthIn(max = CategoryPillMaxWidth),
            minHeight = LiveGuidePhoneMinTouchTarget,
            contentPadding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xs)
        ) {
            Text(
                text = categoryName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = inlineChips == null)
            )
            Spacer(modifier = Modifier.width(spacing.xs))
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(PillChevronSize)
            )
        }
        if (inlineChips != null) {
            FocusSafeLazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = spacing.xxs),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                edgeGutterStart = 0.dp,
                edgeGutterEnd = 0.dp,
                fadeWidth = 0.dp
            ) {
                items(items = inlineChips, key = { it.key }) { chip ->
                    AppFilterChip(
                        label = chip.label,
                        selected = chip.selected,
                        onClick = chip.onClick,
                        modifier = Modifier.heightIn(min = LiveGuidePhoneMinTouchTarget)
                    )
                }
            }
        }
        if (dayLabel != null) {
            TvSecondaryButton(
                onClick = onOpenDayPicker,
                minHeight = LiveGuidePhoneMinTouchTarget,
                contentPadding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xs)
            ) {
                Text(text = dayLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(modifier = Modifier.width(spacing.xxs))
                Icon(
                    imageVector = Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(PillChevronSize)
                )
            }
        }
        TvIconButton(
            onClick = onOpenSearch,
            modifier = Modifier.size(LiveGuidePhoneMinTouchTarget)
        ) {
            Icon(imageVector = Icons.Default.Search, contentDescription = searchLabel)
        }
        TvIconButton(
            onClick = onOpenOptions,
            modifier = Modifier.size(LiveGuidePhoneMinTouchTarget)
        ) {
            Icon(imageVector = Icons.Default.MoreVert, contentDescription = optionsLabel)
        }
    }
}

/** One time chip. [selected] is drawn as the chip's tonal fill plus a check, never by colour alone. */
internal data class LiveGuidePhoneTimeChip(
    val key: String,
    val label: String,
    val selected: Boolean,
    val onClick: () -> Unit
)

/**
 * The time chip row that replaces the TV time controls on an upright phone: "Now" and the next full hours, sliding
 * off both screen edges. (The day pill is on the toolbar line.)
 */
@Composable
internal fun LiveGuidePhoneTimeChipRow(
    chips: List<LiveGuidePhoneTimeChip>,
    modifier: Modifier = Modifier
) {
    val spacing = LocalAppSpacing.current
    val inner = liveGuidePhoneInnerGutter()
    FocusSafeLazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = inner),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        edgeGutterStart = LocalPhoneContentGutter.current,
        edgeGutterEnd = LocalPhoneContentGutter.current,
        fadeWidth = 0.dp
    ) {
        items(items = chips, key = { it.key }) { chip ->
            AppFilterChip(
                label = chip.label,
                selected = chip.selected,
                onClick = chip.onClick,
                modifier = Modifier.heightIn(min = LiveGuidePhoneMinTouchTarget)
            )
        }
    }
}

/**
 * The next full hours after [baseTime] (in [zone]) that lie inside the guide window. The window reaches six hours
 * past its anchor, so the hour chips never need the guide to move.
 */
internal fun liveGuidePhoneHourChipTimes(
    baseTime: Long,
    windowStart: Long,
    windowEnd: Long,
    zone: ZoneId,
    count: Int = HOUR_CHIP_COUNT
): List<Long> {
    val firstHour = Instant.ofEpochMilli(baseTime).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
    return (0 until count)
        .map { firstHour.plusHours(it.toLong()).toInstant().toEpochMilli() }
        .filter { it >= windowStart && it < windowEnd }
}

/** The label of the day chip: the relative name of the day the guide shows. */
@Composable
internal fun liveGuidePhoneDayChipLabel(selectedDayStart: Long, labels: LiveGuideDayLabels): String =
    dayRelativeLabel(selectedDayStart, labels)

/** Day picker sheet: the same days the TV day row offers. Picking one closes the sheet. */
@Composable
internal fun LiveGuidePhoneDaySheet(
    selectedDayStart: Long,
    labels: LiveGuideDayLabels,
    onDaySelected: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val spacing = LocalAppSpacing.current
    val dayFormat = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }
    val dayAnchors = remember(selectedDayStart) {
        DayPickerOffsets.map { shiftGuideDayStart(selectedDayStart, it) }
    }
    LiveGuidePhoneSheet(title = labels.section, onDismiss = onDismiss) {
        FocusSafeLazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            fadeHeight = 0.dp
        ) {
            items(items = dayAnchors, key = { it }) { dayStart ->
                LiveGuidePhoneChoiceRow(
                    label = dayRelativeLabel(dayStart, labels),
                    supporting = dayFormat.format(Date(dayStart)),
                    selected = dayStart == selectedDayStart,
                    onClick = {
                        onDaySelected(dayStart)
                        onDismiss()
                    }
                )
            }
        }
    }
}
