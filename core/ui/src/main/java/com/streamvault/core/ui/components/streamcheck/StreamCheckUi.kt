package com.streamvault.core.ui.components.streamcheck

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.R
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.components.shell.StatusPillContainer
import com.streamvault.core.ui.design.AppPalette
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.rememberAppLocale
import com.streamvault.core.ui.design.rememberAppTypeTokens
import com.streamvault.core.ui.design.secondarySurfaceColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvClickableSurface
import java.util.Locale

enum class StreamCheckResult { CHECKING, CHECKING_AGAIN, WORKING, AUDIO_ONLY, BLACK_SCREEN, NOT_WORKING, UNKNOWN }

/** What a channel check found, for display. Zero sizes and null values mean "not measured". */
data class StreamCheckBadge(
    val result: StreamCheckResult,
    val width: Int = 0,
    val height: Int = 0,
    val bitrateBps: Long? = null,
    val framesPerSecond: Int? = null,
    /** HEVC and newer codecs, which need less bitrate for the same picture. */
    val efficientCodec: Boolean = false
) {
    /** The check reached a verdict, which is newer than any error remembered from earlier playback. */
    val isVerdict: Boolean
        get() = when (result) {
            StreamCheckResult.WORKING, StreamCheckResult.AUDIO_ONLY,
            StreamCheckResult.BLACK_SCREEN, StreamCheckResult.NOT_WORKING -> true
            StreamCheckResult.CHECKING, StreamCheckResult.CHECKING_AGAIN, StreamCheckResult.UNKNOWN -> false
        }
}

/** State of the "Check channels" control: progress while [running], otherwise the counts of the last check. */
data class StreamCheckBarState(
    val running: Boolean = false,
    val checked: Int = 0,
    val total: Int = 0,
    val working: Int = 0,
    val problems: Int = 0,
    val unknown: Int = 0
)

/** One measured number of a working channel and how good it is, or a null [level] when that cannot be said. */
private class StreamValue(val text: String, val level: StreamQualityLevel?)

@Composable
private fun sizeValue(badge: StreamCheckBadge): StreamValue? =
    resolutionLabel(badge.width, badge.height)?.let { StreamValue(it, resolutionLevel(badge.width, badge.height)) }

@Composable
private fun frameRateValue(badge: StreamCheckBadge): StreamValue? =
    badge.framesPerSecond?.let { StreamValue(stringResource(R.string.stream_check_fps, it), frameRateLevel(it)) }

@Composable
private fun bitrateValue(badge: StreamCheckBadge): StreamValue? = badge.bitrateBps?.let { bps ->
    val amount = bitrateAmount(bps, rememberAppLocale())
    StreamValue(
        text = stringResource(if (bps < ONE_MBPS) R.string.stream_check_kbps else R.string.stream_check_mbps, amount),
        level = bitrateLevel(shownBitrateBps(bps), badge.width, badge.height, badge.efficientCodec)
    )
}

/**
 * The whole result in words, for TalkBack: "FHD, good · 25 fps · 1.2 Mbps, weak" for a working channel,
 * otherwise what is wrong with it.
 */
@Composable
fun streamCheckLabel(badge: StreamCheckBadge): String = when (badge.result) {
    StreamCheckResult.CHECKING -> stringResource(R.string.stream_check_checking)
    StreamCheckResult.CHECKING_AGAIN -> stringResource(R.string.stream_check_checking_again)
    StreamCheckResult.AUDIO_ONLY -> stringResource(R.string.stream_check_audio_only)
    StreamCheckResult.BLACK_SCREEN -> stringResource(R.string.stream_check_black_screen)
    StreamCheckResult.NOT_WORKING -> stringResource(R.string.stream_check_not_working)
    StreamCheckResult.UNKNOWN -> stringResource(R.string.stream_check_unknown)
    StreamCheckResult.WORKING -> listOfNotNull(sizeValue(badge), frameRateValue(badge), bitrateValue(badge))
        .map { value ->
            when (value.level) {
                StreamQualityLevel.BEST -> stringResource(R.string.stream_check_level_best, value.text)
                StreamQualityLevel.GOOD -> stringResource(R.string.stream_check_level_good, value.text)
                StreamQualityLevel.WEAK -> stringResource(R.string.stream_check_level_weak, value.text)
                StreamQualityLevel.OK, null -> value.text
            }
        }
        .joinToString(SEPARATOR)
        .ifEmpty { stringResource(R.string.stream_check_working) }
}

internal fun bitrateAmount(bps: Long, locale: Locale): String = when {
    bps < ONE_MBPS -> String.format(locale, "%d", (bps + 500L) / 1_000L)
    bps < 10 * ONE_MBPS -> String.format(locale, "%.1f", bps / ONE_MBPS.toDouble())
    else -> String.format(locale, "%d", (bps + ONE_MBPS / 2) / ONE_MBPS)
}

/** [bps] as rounded by [bitrateAmount]. Rating this keeps two channels that both say "15 Mbps" at the same level. */
internal fun shownBitrateBps(bps: Long): Long {
    val step = when {
        bps < ONE_MBPS -> 1_000L
        bps < 10 * ONE_MBPS -> ONE_MBPS / 10
        else -> ONE_MBPS
    }
    return (bps + step / 2) / step * step
}

internal fun streamCheckContainer(result: StreamCheckResult, palette: AppPalette): Color = when (result) {
    StreamCheckResult.NOT_WORKING -> palette.live
    StreamCheckResult.BLACK_SCREEN -> palette.warning
    // Opaque, so the text stays readable over a channel logo.
    else -> palette.surfaceEmphasis.compositeOver(palette.surface)
}

internal fun streamCheckInk(result: StreamCheckResult, palette: AppPalette): Color = when (result) {
    StreamCheckResult.NOT_WORKING, StreamCheckResult.BLACK_SCREEN -> contentOnColor(streamCheckContainer(result, palette))
    else -> palette.textPrimary
}

/** The user's choice in Settings: whether the values of a checked channel are green and amber or all in the text color. */
val LocalStreamCheckColors = staticCompositionLocalOf { true }

/** Text and level line of a value on the badge. For [StreamQualityLevel.BEST] it is the block behind the text. */
internal fun streamValueColor(level: StreamQualityLevel?, palette: AppPalette, colored: Boolean = true): Color = when {
    !colored -> palette.textPrimary
    level == StreamQualityLevel.BEST || level == StreamQualityLevel.GOOD -> palette.qualityGood
    level == StreamQualityLevel.WEAK -> palette.qualityWeak
    else -> palette.textPrimary
}

/**
 * The result on a channel card or row, next to its other status pills. The values of a working channel are colored
 * by how good each one is, unless [LocalStreamCheckColors] is off.
 */
@Composable
fun StreamCheckPill(
    badge: StreamCheckBadge,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp
) {
    val palette = BrowseColors.current
    val textStyle = rememberAppTypeTokens().labelReadable
    val container = streamCheckContainer(badge.result, palette)
    val values = listOfNotNull(sizeValue(badge), frameRateValue(badge), bitrateValue(badge))
    if (badge.result != StreamCheckResult.WORKING || values.isEmpty()) {
        StatusPill(
            label = streamCheckLabel(badge),
            modifier = modifier,
            containerColor = container,
            contentColor = streamCheckInk(badge.result, palette),
            cornerRadius = cornerRadius,
            horizontalPadding = PillHorizontalPadding,
            verticalPadding = PillVerticalPadding,
            textStyle = textStyle
        )
        return
    }
    // Less padding makes up for the level line, so the badge is as tall as every other pill: list cards have no spare height.
    StatusPillContainer(modifier, container, cornerRadius, PillHorizontalPadding, PillVerticalPadding - LevelLineHeight / 2) {
        // One height for all values: letters of the unit can be taller than digits, as in Arabic.
        Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(ValueGap)) {
            values.forEach { StreamValueText(it, palette, textStyle) }
        }
    }
}

/**
 * Green and amber are about equally bright, so the level also shows without color: a solid block for the best, else
 * a small meter below that is a third, two thirds or completely full.
 */
@Composable
private fun StreamValueText(value: StreamValue, palette: AppPalette, textStyle: TextStyle) {
    val color = streamValueColor(value.level, palette, LocalStreamCheckColors.current)
    val filledPart = when (value.level) {
        StreamQualityLevel.WEAK -> 1f / 3f
        StreamQualityLevel.OK -> 2f / 3f
        StreamQualityLevel.GOOD -> 1f
        StreamQualityLevel.BEST, null -> 0f
    }
    val best = value.level == StreamQualityLevel.BEST
    Text(
        text = value.text,
        style = textStyle,
        color = if (best) contentOnColor(color) else color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (best) {
            Modifier
                .fillMaxHeight()
                .padding(bottom = LevelLineHeight)
                .wrapContentHeight()
                .background(color, RoundedCornerShape(BestBlockCorner))
                .padding(horizontal = BestBlockPadding)
        } else {
            Modifier
                .fillMaxHeight()
                .drawBehind {
                    if (filledPart == 0f) return@drawBehind
                    val line = Size(size.width * filledPart, LevelLineHeight.toPx())
                    val left = if (layoutDirection == LayoutDirection.Rtl) size.width - line.width else 0f
                    drawRect(palette.textPrimary.copy(alpha = MeterTrackAlpha), Offset(0f, size.height - line.height), line.copy(width = size.width))
                    drawRect(color, Offset(left, size.height - line.height), line)
                }
                .padding(bottom = LevelLineHeight)
                .wrapContentHeight()
        }
    )
}

/**
 * The button that starts and stops a check, with its progress or outcome beside it. The button stays one element
 * when it turns from "Check" into "Stop", so remote focus is kept.
 */
@Composable
fun StreamCheckBar(
    state: StreamCheckBarState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    buttonModifier: Modifier = Modifier,
    buttonMinHeight: Dp = 0.dp
) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TvClickableSurface(
            onClick = if (state.running) onStop else onStart,
            modifier = buttonModifier.heightIn(min = buttonMinHeight),
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = FocusedButtonScale),
            colors = secondarySurfaceColors(),
            border = selectableFocusBorder(CircleShape)
        ) {
            Box(modifier = Modifier.heightIn(min = buttonMinHeight), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(if (state.running) R.string.stream_check_stop else R.string.stream_check_start),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = spacing.md, vertical = spacing.xs)
                )
            }
        }
        Text(
            text = streamCheckStatusText(state),
            style = MaterialTheme.typography.bodyMedium,
            color = BrowseColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun streamCheckStatusText(state: StreamCheckBarState): String = when {
    state.running -> stringResource(R.string.stream_check_progress, state.checked, state.total)
    state.working + state.problems + state.unknown == 0 -> stringResource(R.string.stream_check_hint)
    else -> buildList {
        add(stringResource(R.string.stream_check_count_working, state.working))
        add(stringResource(R.string.stream_check_count_problems, state.problems))
        if (state.unknown > 0) add(stringResource(R.string.stream_check_count_unknown, state.unknown))
    }.joinToString(SEPARATOR)
}

/**
 * Put once on a screen or dialog that offers the check. Leaving it stops the check, so no provider connection is
 * held in the background, and the screen saver stays away while a check runs.
 */
@Composable
fun StreamCheckSession(running: Boolean, onStop: () -> Unit) {
    val stop by rememberUpdatedState(onStop)
    LifecycleStartEffect(Unit) { onStopOrDispose { stop() } }
    val view = LocalView.current
    DisposableEffect(view, running) {
        val before = view.keepScreenOn
        if (running) view.keepScreenOn = true
        onDispose { view.keepScreenOn = before }
    }
}

private const val ONE_MBPS = 1_000_000L
private const val SEPARATOR = " · "
private const val FocusedButtonScale = 1.03f
private val PillHorizontalPadding = 6.dp
private val PillVerticalPadding = 2.dp
private val ValueGap = 6.dp
private val LevelLineHeight = 2.dp
private const val MeterTrackAlpha = 0.18f
private val BestBlockPadding = 4.dp
private val BestBlockCorner = 3.dp
