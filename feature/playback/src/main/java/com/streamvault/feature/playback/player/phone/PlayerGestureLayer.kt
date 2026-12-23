package com.streamvault.feature.playback.player.phone

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.PressGestureScope
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.AspectRatio
import com.streamvault.feature.playback.player.PlayerViewModel
import com.streamvault.feature.playback.player.cancelControlsAutoHide
import com.streamvault.feature.playback.player.closeOverlays
import com.streamvault.feature.playback.player.formatVodDuration
import com.streamvault.feature.playback.player.notifyUserActivity
import com.streamvault.feature.playback.player.overlay.formatPlaybackSpeedLabel
import com.streamvault.feature.playback.player.pause
import com.streamvault.feature.playback.player.play
import com.streamvault.feature.playback.player.playNext
import com.streamvault.feature.playback.player.playPrevious
import com.streamvault.feature.playback.player.reverseChannelSwipe
import com.streamvault.feature.playback.player.refreshControlsAutoHide
import com.streamvault.feature.playback.player.SEEK_STEP_MS
import com.streamvault.feature.playback.player.SeekDirection
import com.streamvault.feature.playback.player.seekBy
import com.streamvault.feature.playback.player.seekTo
import com.streamvault.feature.playback.player.setAspectRatio
import com.streamvault.feature.playback.player.setScrubbingMode
import com.streamvault.feature.playback.player.toggleControls
import com.streamvault.feature.playback.player.toggleMute
import com.streamvault.feature.playback.player.updateSeekPreview
import com.streamvault.player.PlayerEngine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** A drag starting this close to an edge belongs to the system back and home gestures. */
private val GestureEdgeGuard = 24.dp

/** How long the heads-up pill lingers after the finger lifts. */
private const val HudLingerMs = 800L

/** A full-width scrub moves at least this far, or a tenth of the duration when that is longer. */
private const val ScrubMinSpanMs = 90_000L
private const val ScrubDurationDivisor = 10L

/** Share of the layer width a live drag must cover before it counts as a channel change. */
private const val ChannelChangeWidthFraction = 0.25f

/** Pinch ratios past which the picture changes. */
private const val PinchZoomRatio = 1.2f
private const val PinchFitRatio = 0.8f

private const val HoldSpeed = 2f
private const val MinBrightness = 0.02f

private val HudBarWidth = 96.dp
private val HudBarHeight = 4.dp
private val HudIconSize = 24.dp

/** Track of the level bar, pale white on the dark pill so the white fill stays 3:1 clear of it. */
private const val HudTrackAlpha = 0.35f

private enum class GestureMode { Undecided, Scrub, Channel, Brightness, Volume, Pinch, Ignored }

private sealed interface GestureHud {
    data class Level(val brightness: Boolean, val fraction: Float) : GestureHud
    data class Scrub(val targetMs: Long, val deltaMs: Long) : GestureHud
    data class Channel(val next: Boolean) : GestureHud
    object Speed : GestureHud
}

/**
 * Touch gestures over the phone player's video: tap, double tap, hold for 2x, scrub or channel change on a
 * horizontal drag, brightness and volume on a vertical drag, pinch for the picture size. Composes nothing in
 * picture-in-picture or outside the phone layouts. Place it directly above the video and below every overlay.
 */
@Composable
internal fun PlayerGestureLayer(
    viewModel: PlayerViewModel,
    playerEngine: PlayerEngine,
    contentType: String,
    isCatchUpPlayback: Boolean,
    isSingleStream: Boolean,
    isPlaying: Boolean,
    showControls: Boolean,
    anyOverlayVisible: Boolean,
    modifier: Modifier = Modifier,
) {
    val state = LocalPlayerPhoneState.current
    if (state == null || !state.interactive) return

    val context = LocalContext.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val spacing = LocalAppSpacing.current
    val controller = remember(viewModel, playerEngine, state) {
        PlayerGestureController(
            viewModel = viewModel,
            engine = playerEngine,
            state = state,
            audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager,
            activity = context.gestureHostActivity(),
        )
    }
    val live = contentType == "LIVE" && !isCatchUpPlayback
    val levelGestures by viewModel.phonePlayerLevelGestures.collectAsStateWithLifecycle()
    val doubleTapSeekMs by viewModel.phoneDoubleTapSeekMs.collectAsStateWithLifecycle()
    SideEffect {
        controller.live = live
        controller.singleStream = isSingleStream
        controller.playing = isPlaying
        controller.overlayVisible = anyOverlayVisible
        controller.rtl = rtl
        controller.levelGestures = levelGestures
        controller.doubleTapSeekMs = doubleTapSeekMs
    }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }

    val holdControls = state.gestureActive || state.sheetOpen
    LaunchedEffect(holdControls) {
        if (holdControls) viewModel.cancelControlsAutoHide() else viewModel.refreshControlsAutoHide()
    }
    LaunchedEffect(controller.hud, controller.hudHeld) {
        if (!controller.hudHeld && controller.hud != null) {
            delay(HudLingerMs)
            controller.hud = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(controller) {
                val longPressMs = viewConfiguration.longPressTimeoutMillis
                detectTapGestures(
                    onPress = { controller.run { onHold(longPressMs) } },
                    // Swallows the tap that would otherwise follow a hold; the hold itself is handled in onPress.
                    onLongPress = { },
                    onDoubleTap = { offset -> controller.onDoubleTap(offset.x / size.width.coerceAtLeast(1)) },
                    onTap = { controller.onTap() },
                )
            }
            .pointerInput(controller) {
                awaitEachGesture { controller.run { drive() } }
            },
    ) {
        controller.hud?.let { hud ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .playerPhoneSafeArea()
                    .padding(top = spacing.md),
            ) {
                GestureHudPill(hud)
            }
        }
    }
}

@Stable
private class PlayerGestureController(
    private val viewModel: PlayerViewModel,
    private val engine: PlayerEngine,
    private val state: PlayerPhoneState,
    private val audioManager: AudioManager?,
    private val activity: Activity?,
) {
    var live = false

    /** One stream opened by address: there is no other channel to swipe to. */
    var singleStream = false
    var playing = false
    var overlayVisible = false
    var rtl = false

    /** Setting: vertical drags change brightness and volume. Off leaves those drags to do nothing. */
    var levelGestures = true

    /** Setting: how far a double tap at either side seeks. */
    var doubleTapSeekMs = SEEK_STEP_MS

    var hud by mutableStateOf<GestureHud?>(null)
    var hudHeld by mutableStateOf(false)

    private var holdActive = false

    // True once the finger of the current touch has travelled past the touch slop. A drag that this layer ignores
    // (level gestures switched off, the portrait page) is not consumed, so without this it would count as a hold.
    private var dragMoved = false
    private var brightnessTouched = false

    fun dispose() {
        state.gestureActive = false
        if (brightnessTouched) {
            activity?.window?.let { window ->
                val params = window.attributes
                params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = params
            }
            brightnessTouched = false
        }
    }

    fun onTap() {
        viewModel.notifyUserActivity()
        when {
            // The lock layer above takes the touches; while an error suspends the lock a tap does nothing.
            state.locked -> Unit
            overlayVisible -> viewModel.closeOverlays()
            else -> viewModel.toggleControls()
        }
    }

    fun onDoubleTap(xFraction: Float) {
        if (state.locked) return
        val seek = doubleTapSeekDirection(xFraction, rtl)
        when {
            seek != null -> if (!live) viewModel.seekBy(seek, doubleTapSeekMs)
            else -> if (playing) viewModel.pause() else viewModel.play()
        }
    }

    /** Hold for [timeoutMs] to play at 2x until the finger lifts. Touches the engine only, so nothing is saved. */
    suspend fun PressGestureScope.onHold(timeoutMs: Long) {
        if (state.locked || live || !state.interactive) return
        val endedEarly = withTimeoutOrNull(timeoutMs) { tryAwaitRelease() }
        if (endedEarly != null || dragMoved) return
        val previous = engine.playbackSpeed.value
        holdActive = true
        state.gestureActive = true
        engine.setPlaybackSpeed(HoldSpeed)
        hud = GestureHud.Speed
        hudHeld = true
        try {
            tryAwaitRelease()
        } finally {
            engine.setPlaybackSpeed(previous)
            holdActive = false
            state.gestureActive = false
            hudHeld = false
        }
    }

    /** One touch sequence: decides between scrub, channel change, brightness, volume and pinch. */
    suspend fun AwaitPointerEventScope.drive() {
        val down = awaitFirstDown(requireUnconsumed = false)
        dragMoved = false
        if (down.isConsumed || state.locked || holdActive) return
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        if (width <= 0f || height <= 0f) return
        val edge = GestureEdgeGuard.toPx()
        val origin = down.position
        if (origin.x < edge || origin.x > width - edge || origin.y < edge || origin.y > height - edge) return

        val slop = viewConfiguration.touchSlop
        val startHalf = if (rtl) origin.x > width / 2f else origin.x < width / 2f
        var mode = GestureMode.Undecided
        var total = Offset.Zero
        var startPosition = 0L
        var duration = 0L
        var scrubTarget = 0L
        var startLevel = 0f
        var pinchStart = 0f
        var pinchDone = false
        var finished = false
        try {
            loop@ while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (state.locked) {
                    abort(mode)
                    finished = true
                    break@loop
                }
                if (pressed.isEmpty()) {
                    when (mode) {
                        GestureMode.Scrub -> {
                            viewModel.seekTo(scrubTarget)
                            viewModel.updateSeekPreview(null)
                            viewModel.setScrubbingMode(false)
                        }
                        GestureMode.Channel -> {
                            if (abs(total.x) > width * ChannelChangeWidthFraction) {
                                if ((total.x < 0f) != viewModel.reverseChannelSwipe) viewModel.playNext() else viewModel.playPrevious()
                            } else {
                                hud = null
                            }
                        }
                        else -> Unit
                    }
                    hudHeld = false
                    finished = true
                    break@loop
                }
                // The hold for 2x took this touch: a finger that drifts afterwards must not also scrub, swipe or
                // change a level. Left unconsumed, or the hold would end.
                if (holdActive) mode = GestureMode.Ignored
                if (pressed.size >= 2) {
                    if (mode != GestureMode.Pinch && mode != GestureMode.Ignored) {
                        abort(mode)
                        if (state.portraitPage) {
                            mode = GestureMode.Ignored
                        } else {
                            mode = GestureMode.Pinch
                            // Two fingers resting on the picture are not a hold either.
                            dragMoved = true
                            state.gestureActive = true
                            pinchStart = (pressed[0].position - pressed[1].position).getDistance()
                            pinchDone = false
                        }
                    }
                    if (mode == GestureMode.Pinch && pinchStart > 0f) {
                        val ratio = (pressed[0].position - pressed[1].position).getDistance() / pinchStart
                        if (!pinchDone && ratio > PinchZoomRatio) {
                            viewModel.setAspectRatio(AspectRatio.ZOOM)
                            pinchDone = true
                        } else if (!pinchDone && ratio < PinchFitRatio) {
                            viewModel.setAspectRatio(AspectRatio.FIT)
                            pinchDone = true
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                    continue@loop
                }
                if (mode == GestureMode.Pinch || mode == GestureMode.Ignored) continue@loop

                val change = pressed.firstOrNull { it.id == down.id } ?: pressed[0]
                total = change.position - origin
                if (mode == GestureMode.Undecided) {
                    if (total.getDistance() <= slop) continue@loop
                    dragMoved = true
                    val horizontal = abs(total.x) > abs(total.y)
                    mode = when {
                        horizontal && live -> if (singleStream) GestureMode.Ignored else GestureMode.Channel
                        horizontal -> {
                            // While casting, the drag seeks the receiver from where it is.
                            val remote = viewModel.castPlayback.value
                            startPosition = remote?.positionMs ?: engine.currentPosition.value
                            duration = remote?.durationMs ?: engine.duration.value
                            if (duration > 0L) {
                                viewModel.setScrubbingMode(true)
                                GestureMode.Scrub
                            } else {
                                GestureMode.Ignored
                            }
                        }
                        state.portraitPage || !levelGestures -> GestureMode.Ignored
                        startHalf -> {
                            startLevel = readBrightness()
                            GestureMode.Brightness
                        }
                        else -> {
                            startLevel = readVolume()
                            GestureMode.Volume
                        }
                    }
                    if (mode == GestureMode.Ignored) continue@loop
                    state.gestureActive = true
                    hudHeld = true
                }
                when (mode) {
                    GestureMode.Scrub -> {
                        val span = min(duration, max(ScrubMinSpanMs, duration / ScrubDurationDivisor))
                        scrubTarget = scrubTargetMs(startPosition, total.x / width, span, duration, rtl)
                        viewModel.updateSeekPreview(scrubTarget)
                        hud = GestureHud.Scrub(scrubTarget, scrubTarget - startPosition)
                    }
                    GestureMode.Channel -> {
                        hud = if (abs(total.x) > width * ChannelChangeWidthFraction) {
                            // The readout names where the swipe will land, so it turns around with the reverse setting.
                            GestureHud.Channel(next = (total.x < 0f) != viewModel.reverseChannelSwipe)
                        } else {
                            null
                        }
                    }
                    GestureMode.Brightness -> {
                        val level = (startLevel - total.y / height).coerceIn(MinBrightness, 1f)
                        applyBrightness(level)
                        hud = GestureHud.Level(brightness = true, fraction = level)
                    }
                    GestureMode.Volume -> {
                        val level = (startLevel - total.y / height).coerceIn(0f, 1f)
                        applyVolume(level)
                        // The player's own mute is separate and remembered: turning the volume up must be heard.
                        if (total.y < 0f && engine.isMuted.value) viewModel.toggleMute()
                        hud = GestureHud.Level(brightness = false, fraction = level)
                    }
                    else -> Unit
                }
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } finally {
            if (!finished) abort(mode)
            state.gestureActive = false
            hudHeld = false
        }
    }

    /** Ends a gesture without acting on it: a scrub is dropped, not committed. */
    private fun abort(mode: GestureMode) {
        if (mode == GestureMode.Scrub) {
            viewModel.updateSeekPreview(null)
            viewModel.setScrubbingMode(false)
        }
        if (mode == GestureMode.Scrub || mode == GestureMode.Channel) hud = null
    }

    private fun readBrightness(): Float {
        val window = activity?.window ?: return 0.5f
        val own = window.attributes.screenBrightness
        if (own >= 0f) return own
        return try {
            Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (_: Exception) {
            0.5f
        }
    }

    private fun applyBrightness(level: Float) {
        val window = activity?.window ?: return
        val params = window.attributes
        params.screenBrightness = level
        window.attributes = params
        brightnessTouched = true
    }

    private fun readVolume(): Float {
        val audio = audioManager ?: return 0f
        val maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maxVolume <= 0) return 0f
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume
    }

    private fun applyVolume(level: Float) {
        val audio = audioManager ?: return
        val maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        // Flags 0: no system volume panel, the pill is the feedback.
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * maxVolume).roundToInt(), 0)
    }
}

/**
 * The side of the picture that was double tapped, as a seek. Null for the middle third. Right-to-left layouts
 * mirror the seek bar, the skip buttons and the remote's Left and Right, so the sides swap here too.
 */
internal fun doubleTapSeekDirection(xFraction: Float, rtl: Boolean): SeekDirection? {
    val fromStart = if (rtl) 1f - xFraction else xFraction
    return when {
        fromStart < 1f / 3f -> SeekDirection.BACKWARD
        fromStart > 2f / 3f -> SeekDirection.FORWARD
        else -> null
    }
}

/** Where a horizontal drag of [dragFraction] of the width lands. It runs the same way as the seek bar. */
internal fun scrubTargetMs(startMs: Long, dragFraction: Float, spanMs: Long, durationMs: Long, rtl: Boolean): Long {
    val forward = if (rtl) -dragFraction else dragFraction
    return (startMs + (forward * spanMs).toLong()).coerceIn(0L, durationMs)
}

private tailrec fun Context.gestureHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.gestureHostActivity()
    else -> null
}

/** The heads-up pill: white on [AppColors.GlassOverVideo], with a number or label next to the icon. */
@Composable
private fun GestureHudPill(hud: GestureHud) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(AppColors.GlassOverVideo)
            .padding(horizontal = spacing.md, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        when (hud) {
            is GestureHud.Level -> {
                val percent = (hud.fraction * 100f).roundToInt()
                Icon(
                    imageVector = when {
                        hud.brightness -> Icons.Filled.BrightnessMedium
                        percent == 0 -> Icons.AutoMirrored.Filled.VolumeOff
                        else -> Icons.AutoMirrored.Filled.VolumeUp
                    },
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(HudIconSize),
                )
                HudText(
                    stringResource(
                        if (hud.brightness) R.string.player_phone_brightness_percent else R.string.player_phone_volume_percent,
                        percent,
                    )
                )
                Box(
                    modifier = Modifier
                        .size(width = HudBarWidth, height = HudBarHeight)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = HudTrackAlpha)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(hud.fraction.coerceIn(0f, 1f))
                            .background(Color.White),
                    )
                }
            }
            is GestureHud.Scrub -> {
                Icon(
                    imageVector = if (hud.deltaMs >= 0L) Icons.Filled.FastForward else Icons.Filled.FastRewind,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(HudIconSize),
                )
                val sign = if (hud.deltaMs >= 0L) "+" else "-"
                HudText("${formatVodDuration(hud.targetMs)} ($sign${formatVodDuration(abs(hud.deltaMs))})")
            }
            is GestureHud.Channel -> {
                Icon(
                    imageVector = if (hud.next) Icons.Filled.SkipNext else Icons.Filled.SkipPrevious,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(HudIconSize),
                )
                HudText(
                    stringResource(
                        if (hud.next) R.string.player_phone_next_channel else R.string.player_phone_previous_channel
                    )
                )
            }
            GestureHud.Speed -> {
                Icon(
                    imageVector = Icons.Filled.Speed,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(HudIconSize),
                )
                HudText(
                    stringResource(R.string.player_playback_speed_value, formatPlaybackSpeedLabel(HoldSpeed))
                )
            }
        }
    }
}

@Composable
private fun HudText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = Color.White,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
