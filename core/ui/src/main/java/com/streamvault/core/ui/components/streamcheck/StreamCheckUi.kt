package com.streamvault.core.ui.components.streamcheck

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.R
import com.streamvault.core.ui.components.shell.StatusPill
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
    val framesPerSecond: Int? = null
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

/**
 * "1920×1080 · 50 fps · 6.2 Mbps" for a working channel, otherwise what is wrong with it. Also read out by TalkBack.
 * [compact] writes "1920×1080@50 · 6.2 Mbps", for cards too narrow for the long form.
 */
@Composable
fun streamCheckLabel(badge: StreamCheckBadge, compact: Boolean = false): String = when (badge.result) {
    StreamCheckResult.CHECKING -> stringResource(R.string.stream_check_checking)
    StreamCheckResult.CHECKING_AGAIN -> stringResource(R.string.stream_check_checking_again)
    StreamCheckResult.AUDIO_ONLY -> stringResource(R.string.stream_check_audio_only)
    StreamCheckResult.BLACK_SCREEN -> stringResource(R.string.stream_check_black_screen)
    StreamCheckResult.NOT_WORKING -> stringResource(R.string.stream_check_not_working)
    StreamCheckResult.UNKNOWN -> stringResource(R.string.stream_check_unknown)
    StreamCheckResult.WORKING -> {
        val size = streamSizeText(badge.width, badge.height, badge.framesPerSecond.takeIf { compact })
        val frameRate = badge.framesPerSecond?.takeUnless { compact && size != null }
            ?.let { stringResource(R.string.stream_check_fps, it) }
        val bitrate = badge.bitrateBps?.let { bps ->
            val amount = bitrateAmount(bps, rememberAppLocale())
            stringResource(if (bps < ONE_MBPS) R.string.stream_check_kbps else R.string.stream_check_mbps, amount)
        }
        listOfNotNull(size, frameRate, bitrate).joinToString(SEPARATOR).ifEmpty { stringResource(R.string.stream_check_working) }
    }
}

/** The size as one left-to-right unit, so right-to-left text does not turn 1920×1080 into 1080×1920. */
internal fun streamSizeText(width: Int, height: Int, framesPerSecond: Int? = null): String? =
    if (width > 0 && height > 0) "\u2066$width×$height${framesPerSecond?.let { "@$it" }.orEmpty()}\u2069" else null

internal fun bitrateAmount(bps: Long, locale: Locale): String = when {
    bps < ONE_MBPS -> String.format(locale, "%d", (bps + 500L) / 1_000L)
    bps < 10 * ONE_MBPS -> String.format(locale, "%.1f", bps / ONE_MBPS.toDouble())
    else -> String.format(locale, "%d", (bps + ONE_MBPS / 2) / ONE_MBPS)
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

/** The result on a channel card or row, next to its other status pills. */
@Composable
fun StreamCheckPill(
    badge: StreamCheckBadge,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 999.dp,
    compact: Boolean = false
) {
    val palette = BrowseColors.current
    StatusPill(
        label = streamCheckLabel(badge, compact),
        modifier = modifier,
        containerColor = streamCheckContainer(badge.result, palette),
        contentColor = streamCheckInk(badge.result, palette),
        cornerRadius = cornerRadius,
        horizontalPadding = PillHorizontalPadding,
        verticalPadding = PillVerticalPadding,
        textStyle = rememberAppTypeTokens().labelReadable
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
