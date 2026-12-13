package com.streamvault.feature.playback.player.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvIconButton

/** Smallest touch target of the phone player (rule 20). */
internal val PlayerPhoneTouchTarget = 48.dp

/** The play/pause button in the centre cluster. */
internal val PlayerPhonePlayButtonSize = 64.dp

/** Seek, previous and next beside the play button. */
internal val PlayerPhoneTransportButtonSize = 56.dp

/** Glyph size inside a 48dp button, and inside the larger centre buttons. */
internal val PlayerPhoneIconSize = 24.dp
internal val PlayerPhoneTransportIconSize = 32.dp

/** Share of the video height each edge scrim covers. */
private const val ScrimHeightFraction = 0.38f

/** Black behind text on the picture; the contrast test measures white text on it over a white frame. */
internal const val PlayerPhoneTextScrimAlpha = 0.72f

/** Black at this alpha is the least a scrim under text over video may be (rule 9). */
private const val ScrimEdgeAlpha = 0.72f

/** A pressed over-video button lightens its scrim so the press shows without colour alone doing the work. */
private const val PressedScale = 0.94f

/**
 * Round button drawn over video. It carries its own scrim ([AppColors.GlassOverVideo], black at 85%), so the
 * white glyph keeps its contrast on any frame. [primary] is the one filled brand button of the overlay (play).
 */
@Composable
internal fun PlayerPhoneIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = PlayerPhoneTouchTarget,
    iconSize: Dp = PlayerPhoneIconSize,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val container = if (primary) AppColors.Brand else AppColors.GlassOverVideo
    // The player is outside the browsing palette, whose onPrimary is the only one measured against brand.
    val content = if (primary) contentOnColor(AppColors.Brand) else Color.White
    TvIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(size),
        shape = IconButtonDefaults.shape(CircleShape),
        scale = IconButtonDefaults.scale(focusedScale = 1f, pressedScale = PressedScale),
        colors = IconButtonDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = AppColors.FocusOverVideo,
            focusedContentColor = AppColors.OnFocusOverVideo,
            pressedContainerColor = container,
            pressedContentColor = content,
            disabledContainerColor = AppColors.GlassOverVideo,
            disabledContentColor = AppColors.OnGlassOverVideo.copy(alpha = 0.5f),
        ),
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription, modifier = Modifier.size(iconSize))
    }
}

/**
 * Labelled action for the bottom row of the phone controls: icon and text on one over-video pill, 48dp tall.
 * [active] marks a state that is on (for example subtitles showing) with a check-style filled container plus
 * the caller's own icon change, never colour alone.
 */
@Composable
internal fun PlayerPhoneLabeledAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
) {
    val spacing = LocalAppSpacing.current
    val container = if (active) AppColors.FocusOverVideo else AppColors.GlassOverVideo
    val content = if (active) AppColors.OnFocusOverVideo else Color.White
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minWidth = PlayerPhoneTouchTarget, minHeight = PlayerPhoneTouchTarget),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = AppColors.FocusOverVideo,
            focusedContentColor = AppColors.OnFocusOverVideo,
            pressedContainerColor = container,
            pressedContentColor = content,
        ),
        border = ClickableSurfaceDefaults.border(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = PressedScale),
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = PlayerPhoneTouchTarget)
                .padding(horizontal = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(PlayerPhoneIconSize))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The two edge scrims under the phone controls' text: black fading to clear, top and bottom, each limited to
 * its own band (rule 9: no full-screen layer over the video).
 */
@Composable
internal fun BoxScope.PlayerPhoneEdgeScrims() {
    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .fillMaxHeight(ScrimHeightFraction)
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = ScrimEdgeAlpha), Color.Transparent)
                )
            )
    )
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .fillMaxHeight(ScrimHeightFraction)
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = ScrimEdgeAlpha))
                )
            )
    )
}

/**
 * Backs a piece of text that sits on the picture with its own black (72%), so it reads over any frame without
 * darkening more of the video than the text covers.
 */
@Composable
internal fun Modifier.playerPhoneTextScrim(): Modifier {
    val spacing = LocalAppSpacing.current
    return clip(RoundedCornerShape(spacing.xs))
        .background(Color.Black.copy(alpha = PlayerPhoneTextScrimAlpha))
        .padding(horizontal = spacing.xs, vertical = spacing.xxs)
}

/**
 * Keeps the phone controls clear of a display cutout and, when the video fills the window, of the system bars'
 * edges (the gesture bar). On the upright page the app shell has already padded the window, so the insets are
 * consumed there and this adds nothing.
 */
@Composable
internal fun Modifier.playerPhoneSafeArea(): Modifier =
    windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.systemBars))

/**
 * Calls [onUserInteraction] on every finger-down inside the element without consuming it, so pressing any control
 * restarts the auto-hide countdown (the television overlay restarts it only on keys).
 */
@Composable
internal fun Modifier.restartAutoHideOnTouch(onUserInteraction: () -> Unit): Modifier {
    val latest by rememberUpdatedState(onUserInteraction)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) latest()
            }
        }
    }
}
