package com.streamvault.feature.playback.player.phone

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.design.AppColors
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.formatVodDuration

/** Height of the touch area: the whole band answers a finger, not just the thin track. */
private val TimelineTouchHeight = PlayerPhoneTouchTarget
private val TimelineTrackThickness = 4.dp
private val TimelineThumbRadiusResting = 6.dp
private val TimelineThumbRadiusDragging = 10.dp

/** Room kept at each end so a thumb at 0 or 100 percent is not cut off by the edge of the touch area. */
private val TimelineEndInset = TimelineThumbRadiusDragging
private const val REMOVAL_CHECK_MS = 1L

/**
 * Touch timeline for the phone player, drawn over video. A tap seeks and a drag scrubs; both report through
 * [onScrubStart], [onScrub] (the position under the finger) and [onScrubEnd] (the position to seek to), a tap being
 * all three in one go. A drag that is cut short because the timeline leaves the screen reports [onScrubCancel]
 * instead of [onScrubEnd], so whoever entered scrubbing mode can always leave it. The track is
 * [AppColors.GlassOverVideo], the played part and the thumb are white. Positions follow the layout direction: in
 * right-to-left the bar runs from the right. Time labels are the caller's.
 */
@Composable
internal fun PlayerPhoneTimeline(
    positionMs: Long,
    durationMs: Long,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val latestOnScrubCancel by rememberUpdatedState(onScrubCancel)
    val safeDurationMs = durationMs.coerceAtLeast(1L)
    // Non-null while a finger is down: the fraction under it, so the thumb follows the finger and not playback.
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val shownFraction = dragFraction
        ?: (positionMs.coerceIn(0L, safeDurationMs).toFloat() / safeDurationMs)
    val thumbRadius by animateDpAsState(
        targetValue = if (dragFraction != null) TimelineThumbRadiusDragging else TimelineThumbRadiusResting,
        label = "phoneTimelineThumb",
    )
    val trackColor = AppColors.GlassOverVideo
    val playedColor = Color.White
    val timelineDescription = stringResource(R.string.player_vod_timeline)
    val positionDescription = formatVodDuration((shownFraction * safeDurationMs).toLong())

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(TimelineTouchHeight)
            .semantics {
                contentDescription = timelineDescription
                stateDescription = positionDescription
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = positionMs.coerceIn(0L, safeDurationMs).toFloat(),
                    range = 0f..safeDurationMs.toFloat(),
                )
                if (enabled && durationMs > 0L) {
                    setProgress { target ->
                        val positionTarget = target.toLong().coerceIn(0L, safeDurationMs)
                        onScrubStart()
                        onScrub(positionTarget)
                        onScrubEnd(positionTarget)
                        true
                    }
                }
            }
            .pointerInput(enabled, isRtl) {
                if (!enabled) return@pointerInput
                val endInsetPx = TimelineEndInset.toPx()
                fun positionAt(x: Float): Pair<Float, Long> {
                    val trackWidth = (size.width - 2f * endInsetPx).coerceAtLeast(1f)
                    val travelled = ((x - endInsetPx) / trackWidth).coerceIn(0f, 1f)
                    val fraction = if (isRtl) 1f - travelled else travelled
                    return fraction to (fraction * latestDurationMs).toLong()
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (latestDurationMs <= 0L) return@awaitEachGesture
                    down.consume()
                    var (fraction, position) = positionAt(down.position.x)
                    dragFraction = fraction
                    latestOnScrubStart()
                    latestOnScrub(position)
                    var released = false
                    try {
                        val lifted = drag(down.id) { change ->
                            change.consume()
                            val next = positionAt(change.position.x)
                            fraction = next.first
                            position = next.second
                            dragFraction = fraction
                            latestOnScrub(position)
                        }
                        // Removing the timeline also ends the drag as "taken over", just before this coroutine is
                        // cancelled. Waiting a moment lets that cancellation arrive.
                        if (!lifted) withTimeoutOrNull(REMOVAL_CHECK_MS) { awaitPointerEvent() }
                        released = true
                    } finally {
                        dragFraction = null
                        // Lifted or taken over: either way playback seeks to where it stopped. A removed
                        // timeline does not seek, as the item under it may be another one by now.
                        if (released) latestOnScrubEnd(position) else latestOnScrubCancel()
                    }
                }
            }
    ) {
        val inset = TimelineEndInset.toPx()
        val trackWidth = (size.width - 2f * inset).coerceAtLeast(0f)
        val thickness = TimelineTrackThickness.toPx()
        val centerY = size.height / 2f
        val top = centerY - thickness / 2f
        val corner = CornerRadius(thickness / 2f)
        drawRoundRect(trackColor, Offset(inset, top), Size(trackWidth, thickness), corner)

        val travelled = if (isRtl) 1f - shownFraction else shownFraction
        val thumbX = inset + trackWidth * travelled
        val playedLeft = if (isRtl) thumbX else inset
        val playedRight = if (isRtl) inset + trackWidth else thumbX
        if (playedRight > playedLeft) {
            drawRoundRect(playedColor, Offset(playedLeft, top), Size(playedRight - playedLeft, thickness), corner)
        }
        drawCircle(playedColor, radius = thumbRadius.toPx(), center = Offset(thumbX, centerY))
    }
}
