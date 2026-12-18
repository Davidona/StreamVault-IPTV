package com.streamvault.feature.playback.player

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.AppSpacing
import com.streamvault.feature.playback.R
import com.streamvault.player.PlayerChapter

private const val VOD_DPAD_SEEK_STEP_MS = 10_000L
private val TIMELINE_THUMB_RESTING = 12.dp
private val TIMELINE_THUMB_FOCUSED = 20.dp
private val TIMELINE_THUMB_SLOT = TIMELINE_THUMB_FOCUSED
private val CHAPTER_GAP = 3.dp
private val CHAPTER_SEGMENT_CURRENT_THICKNESS = 6.dp
// Chapters shorter than this on screen merge into their neighbour so a long chapter list cannot turn the track into dust.
private val CHAPTER_SEGMENT_MIN_WIDTH = 8.dp

private val DefaultSpacing = AppSpacing()

// Geometry the seek feedback strip copies so it lands exactly on the overlay's timeline.
internal val VOD_OVERLAY_HORIZONTAL_PADDING = DefaultSpacing.lg
internal val VOD_OVERLAY_VERTICAL_PADDING = DefaultSpacing.md
internal val VOD_OVERLAY_ROW_GAP = DefaultSpacing.xs
internal val VOD_TIMELINE_HEIGHT = 32.dp
internal val VOD_TIMELINE_TRACK_THICKNESS = 4.dp
internal val VOD_TIMELINE_TRACK_INSET = TIMELINE_THUMB_SLOT / 2
internal val VOD_TIMELINE_THUMB_SIZE = TIMELINE_THUMB_RESTING

// Fixed row heights under the timeline (time row, button row). They are fixed so the timeline's
// distance from the bottom edge is a constant the seek strip can copy.
internal val VOD_TIME_ROW_HEIGHT = 24.dp
internal val VOD_BUTTON_ROW_HEIGHT = 56.dp

/** Distance from the screen bottom to the bottom edge of the timeline box. */
internal val VOD_TIMELINE_BOTTOM_OFFSET =
    VOD_OVERLAY_VERTICAL_PADDING +
        VOD_BUTTON_ROW_HEIGHT + VOD_OVERLAY_ROW_GAP +
        VOD_TIME_ROW_HEIGHT + VOD_OVERLAY_ROW_GAP

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VodTimeline(
    chapters: List<PlayerChapter>,
    currentChapter: PlayerChapter?,
    currentPositionMs: Long,
    durationMs: Long,
    timelineFocusRequester: FocusRequester,
    playButtonFocusRequester: FocusRequester,
    onSeekToPosition: (Long) -> Unit,
    onSetScrubbingMode: (Boolean) -> Unit,
    onSeekPreviewPositionChanged: (Long?) -> Unit,
    onUserInteraction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timelineDescription = stringResource(R.string.player_vod_timeline)
    val layoutDirection = LocalLayoutDirection.current
    val isRtl = layoutDirection == LayoutDirection.Rtl
    val safeDurationMs = durationMs.coerceAtLeast(1L)
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var isTimelineFocused by remember { mutableStateOf(false) }
    var isKeyboardScrubbing by remember { mutableStateOf(false) }
    var keyboardPositionMs by remember { mutableLongStateOf(0L) }
    val currentFraction = currentPositionMs.coerceIn(0L, safeDurationMs).toFloat() / safeDurationMs
    val value = if (isScrubbing) scrubFraction else currentFraction
    val chapterCutFractions = remember(chapters, safeDurationMs) {
        chapters.map { (it.startTimeMs.toFloat() / safeDurationMs) }
            .filter { it > 0f && it < 1f }
            .distinct()
            .sorted()
    }
    val currentChapterStartFraction = currentChapter?.let { (it.startTimeMs.toFloat() / safeDurationMs).coerceIn(0f, 1f) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(VOD_TIMELINE_HEIGHT)
            .semantics { contentDescription = timelineDescription }
    ) {
        Slider(
            value = value,
            onValueChange = { fraction ->
                isKeyboardScrubbing = false
                scrubFraction = fraction
                isScrubbing = true
                onSetScrubbingMode(true)
                onSeekPreviewPositionChanged((fraction * safeDurationMs).toLong())
                onUserInteraction()
            },
            onValueChangeFinished = {
                val positionMs = (scrubFraction * safeDurationMs).toLong().coerceIn(0L, safeDurationMs)
                isKeyboardScrubbing = false
                onSetScrubbingMode(false)
                onSeekPreviewPositionChanged(null)
                onSeekToPosition(positionMs)
                isScrubbing = false
            },
            modifier = Modifier
                .matchParentSize()
                .focusRequester(timelineFocusRequester)
                .focusProperties { down = playButtonFocusRequester }
                .onFocusChanged { isTimelineFocused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    val nativeEvent = event.nativeKeyEvent
                    val seekDeltaMs = when (nativeEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (layoutDirection == LayoutDirection.Ltr) {
                            -VOD_DPAD_SEEK_STEP_MS
                        } else {
                            VOD_DPAD_SEEK_STEP_MS
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (layoutDirection == LayoutDirection.Ltr) {
                            VOD_DPAD_SEEK_STEP_MS
                        } else {
                            -VOD_DPAD_SEEK_STEP_MS
                        }
                        else -> return@onPreviewKeyEvent false
                    }
                    if (durationMs <= 0L) return@onPreviewKeyEvent false

                    when (nativeEvent.action) {
                        KeyEvent.ACTION_DOWN -> {
                            if (!isKeyboardScrubbing) {
                                keyboardPositionMs = currentPositionMs.coerceIn(0L, durationMs)
                                isKeyboardScrubbing = true
                            }
                            keyboardPositionMs = (keyboardPositionMs + seekDeltaMs).coerceIn(0L, durationMs)
                            scrubFraction = keyboardPositionMs.toFloat() / safeDurationMs
                            isScrubbing = true
                            onSetScrubbingMode(true)
                            onSeekPreviewPositionChanged(keyboardPositionMs)
                            onUserInteraction()
                            true
                        }
                        KeyEvent.ACTION_UP -> {
                            if (!isKeyboardScrubbing) return@onPreviewKeyEvent false
                            val positionMs = keyboardPositionMs.coerceIn(0L, durationMs)
                            isKeyboardScrubbing = false
                            onSetScrubbingMode(false)
                            onSeekPreviewPositionChanged(null)
                            onSeekToPosition(positionMs)
                            isScrubbing = false
                            onUserInteraction()
                            true
                        }
                        else -> false
                    }
                },
            thumb = {
                // Slider gives the thumb slot a 16dp minimum height and top-aligns its content, so a
                // smaller resting dot would sit above the track centre. A fixed slot as tall as the
                // focused dot, with the dot centred in it, keeps it on the track in both states.
                Box(modifier = Modifier.size(TIMELINE_THUMB_SLOT), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(if (isTimelineFocused) TIMELINE_THUMB_FOCUSED else TIMELINE_THUMB_RESTING)
                            .background(Color.White, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isTimelineFocused) {
                            Box(Modifier.size(8.dp).background(AppColors.Canvas, CircleShape))
                        }
                    }
                }
            },
            track = { sliderState ->
                ChapterSegmentedTrack(
                    sliderState = sliderState,
                    chapterCutFractions = chapterCutFractions,
                    currentChapterStartFraction = currentChapterStartFraction,
                    isRtl = isRtl
                )
            },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.24f)
            )
        )
    }
}

/**
 * Track cut into one segment per chapter, with a gap at each chapter start. The current chapter's
 * segment is thicker. There are no marker dots, so nothing on the track can be mistaken for the
 * playhead, and the chapters read the same on the played and unplayed side.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChapterSegmentedTrack(
    sliderState: SliderState,
    chapterCutFractions: List<Float>,
    currentChapterStartFraction: Float?,
    isRtl: Boolean
) {
    // The segment layout depends only on the size and the chapters, so it is built once per change; each frame
    // only reads the playhead and paints, with no allocation.
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .height(CHAPTER_SEGMENT_CURRENT_THICKNESS)
            .drawWithCache {
                val width = size.width
                val centerY = size.height / 2f
                val cutXs = chapterCutFractions
                    .map { width * vodTimelinePhysicalFraction(it, isRtl) }
                    .sorted()
                val spans = chapterSegmentSpans(cutXs, width, CHAPTER_GAP.toPx() / 2f, CHAPTER_SEGMENT_MIN_WIDTH.toPx())
                val currentStartX = currentChapterStartFraction
                    ?.let { width * vodTimelinePhysicalFraction(it, isRtl) }
                    ?: -1f
                onDrawBehind {
                    val playedX = width * vodTimelinePhysicalFraction(sliderState.value.coerceIn(0f, 1f), isRtl)
                    for (i in spans.indices) {
                        val span = spans[i]
                        val isCurrent = currentStartX >= span.start && currentStartX < span.end
                        drawChapterSegment(span.left, span.right, centerY, isCurrent, playedX, isRtl)
                    }
                }
            }
    )
}

/** One drawn chapter segment: [start] and [end] are the chapter cuts, [left] and [right] the painted bounds after the gaps. */
internal data class ChapterSegmentSpan(val start: Float, val end: Float, val left: Float, val right: Float)

/**
 * Cuts the track at [cutXs] (sorted, in px) and merges a chapter into its neighbour when it is narrower than
 * [minWidth] on screen, measured between cuts before the gaps are taken out.
 */
internal fun chapterSegmentSpans(cutXs: List<Float>, width: Float, halfGap: Float, minWidth: Float): List<ChapterSegmentSpan> {
    val spans = mutableListOf<ChapterSegmentSpan>()
    var segmentStart = 0f
    // One extra pass at the end closes the last segment at the track's right edge.
    for (i in 0..cutXs.size) {
        val cutX = if (i < cutXs.size) cutXs[i] else width
        val isLast = i == cutXs.size
        if (!isLast && (cutX - segmentStart < minWidth || width - cutX < minWidth)) continue
        val left = if (segmentStart == 0f) 0f else segmentStart + halfGap
        val right = if (isLast) width else cutX - halfGap
        spans += ChapterSegmentSpan(segmentStart, cutX, left, right)
        segmentStart = cutX
    }
    return spans
}

internal fun vodTimelinePhysicalFraction(fraction: Float, isRtl: Boolean): Float =
    if (isRtl) 1f - fraction else fraction

internal fun vodTimelinePlayedBounds(
    left: Float,
    right: Float,
    playedX: Float,
    isRtl: Boolean
): Pair<Float, Float>? {
    val playedLeft = if (isRtl) maxOf(left, playedX) else left
    val playedRight = if (isRtl) right else minOf(right, playedX)
    return if (playedRight > playedLeft) playedLeft to playedRight else null
}

private fun DrawScope.drawChapterSegment(
    left: Float,
    right: Float,
    centerY: Float,
    isCurrent: Boolean,
    playedX: Float,
    isRtl: Boolean
) {
    val thickness = (if (isCurrent) CHAPTER_SEGMENT_CURRENT_THICKNESS else VOD_TIMELINE_TRACK_THICKNESS).toPx()
    val top = centerY - thickness / 2f
    val segmentSize = Size(right - left, thickness)
    val corner = CornerRadius(thickness / 2f)
    drawRoundRect(Color.White.copy(alpha = 0.28f), Offset(left, top), segmentSize, corner)
    val playedBounds = vodTimelinePlayedBounds(left, right, playedX, isRtl)
    if (playedBounds != null) {
        clipRect(left = playedBounds.first, top = top, right = playedBounds.second, bottom = top + thickness) {
            drawRoundRect(Color.White, Offset(left, top), segmentSize, corner)
        }
    }
}
