package com.streamvault.feature.playback.player.phone

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.focusRingButtonBorder
import com.streamvault.core.ui.design.secondaryButtonColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.domain.model.Episode
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.PlayerNoticeAction
import com.streamvault.feature.playback.player.PlayerNoticeState
import com.streamvault.feature.playback.player.SkippableChapterType
import com.streamvault.feature.playback.player.overlay.playerNoticeActionLabel
import com.streamvault.player.PlayerError

/*
 * Phone versions of the small overlays drawn inside the video band. The smallest band is 360dp by 202dp upright, so
 * every card is compact, buttons are 48dp tall, text is 12sp or more, and a modal prompt blocks touches to the
 * gesture layer under it. Each one is reached from a gate at the top of its television composable.
 */

private val NoticeMaxWidth = 480.dp
private val PromptMaxWidth = 480.dp
private val ErrorMaxWidth = 480.dp
private val CountdownMaxWidth = 320.dp
private val SkipMaxWidth = 280.dp
private val CountdownArcSize = 44.dp
private val CountdownArcStroke = 4.dp
private const val ModalScrimAlpha = 0.85f
private const val CountdownAnimationMs = 900

/** Keeps touches inside a modal prompt from reaching the gesture layer drawn under it. */
private fun Modifier.blockTouchBehind(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
}

@Composable
private fun phonePrimaryColors() = ClickableSurfaceDefaults.colors(
    containerColor = AppColors.Brand,
    contentColor = BrowseColors.OnPrimary,
    focusedContainerColor = AppColors.Brand,
    focusedContentColor = BrowseColors.OnPrimary,
    pressedContainerColor = AppColors.Brand,
    pressedContentColor = BrowseColors.OnPrimary,
)

@Composable
private fun phoneSecondaryColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.ControlContainer,
    contentColor = AppColors.TextPrimary,
    focusedContainerColor = BrowseColors.ControlContainer,
    focusedContentColor = AppColors.TextPrimary,
    pressedContainerColor = BrowseColors.ControlContainer,
    pressedContentColor = AppColors.TextPrimary,
)

/** Full-width label button of a prompt card: 48dp tall, filled brand when [primary], else filled secondary. */
@Composable
private fun PromptButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.heightIn(min = PlayerPhoneTouchTarget),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = if (primary) phonePrimaryColors() else phoneSecondaryColors(),
        border = selectableFocusBorder(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PlayerPhoneTouchTarget)
                .padding(horizontal = spacing.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (primary) BrowseColors.OnPrimary else AppColors.TextPrimary,
                fontWeight = if (primary) FontWeight.Bold else null,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A recovery action of the notice or error card, as a button in a sideways-scrolling row. */
@Composable
private fun ActionButton(label: String, primary: Boolean, onClick: () -> Unit) {
    TvButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = PlayerPhoneTouchTarget),
        shape = ButtonDefaults.shape(BrowseShapes.Control),
        colors = if (primary) browsePrimaryButtonColors() else secondaryButtonColors(),
        border = focusRingButtonBorder(BrowseShapes.Control),
        scale = ButtonDefaults.scale(focusedScale = 1f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Notice banner on a phone: an opaque card at the top of the band with the message (four lines) and its actions in a
 * row that scrolls sideways, plus a 48dp close button. The coordinator places it below the top controls row.
 */
@Composable
internal fun PlayerNoticeBannerPhone(
    notice: PlayerNoticeState?,
    onDismiss: () -> Unit,
    onAction: (PlayerNoticeAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (notice == null) return
    val spacing = LocalAppSpacing.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.sm),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = NoticeMaxWidth)
                .fillMaxWidth()
                .clip(BrowseShapes.Control)
                .background(AppColors.Surface)
                .padding(start = spacing.md, top = spacing.xs, bottom = spacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Text(
                    text = notice.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextPrimary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                if (notice.actions.isNotEmpty()) {
                    FocusSafeLazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                        fadeWidth = 0.dp,
                    ) {
                        items(items = notice.actions, key = { it.name }) { action ->
                            ActionButton(
                                label = playerNoticeActionLabel(action, notice.qualityVersion),
                                primary = false,
                                onClick = { onAction(action) },
                            )
                        }
                    }
                }
            }
            TvClickableSurface(
                onClick = onDismiss,
                modifier = Modifier.size(PlayerPhoneTouchTarget),
                shape = ClickableSurfaceDefaults.shape(CircleShape),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = AppColors.TextPrimary,
                    focusedContainerColor = BrowseColors.ControlContainer,
                    focusedContentColor = AppColors.TextPrimary,
                    pressedContainerColor = BrowseColors.ControlContainer,
                    pressedContentColor = AppColors.TextPrimary,
                ),
                border = selectableFocusBorder(BrowseShapes.Control),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            ) {
                Box(modifier = Modifier.size(PlayerPhoneTouchTarget), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.player_close),
                        modifier = Modifier.size(PlayerPhoneIconSize),
                    )
                }
            }
        }
    }
}

/**
 * Error overlay on a phone: an opaque card centred in the band with the title, the message (three lines), and every
 * recovery action (retry as the one primary, then alternate stream, last channel, back) in a row that scrolls
 * sideways, so none is cut off at 360dp. The remote-key hint line is left out.
 */
@Composable
internal fun PlayerErrorOverlayPhone(
    playerError: PlayerError?,
    contentType: String,
    hasAlternateStream: Boolean,
    hasLastChannel: Boolean,
    onAction: (PlayerNoticeAction) -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val fallbackMessage = when (playerError) {
        is PlayerError.NetworkError -> stringResource(R.string.player_error_network)
        is PlayerError.SourceError -> stringResource(R.string.player_error_source)
        is PlayerError.DecoderError -> stringResource(R.string.player_error_decoder)
        is PlayerError.DrmError -> stringResource(R.string.player_error_drm)
        is PlayerError.UnknownError -> stringResource(R.string.player_error_unknown)
        null -> stringResource(R.string.player_error_unknown)
    }
    val errorMessage = playerError?.message?.takeIf { it.isNotBlank() } ?: fallbackMessage
    val recoveryActions = buildList {
        add(PlayerNoticeAction.RETRY)
        if (contentType == "LIVE" && hasAlternateStream) add(PlayerNoticeAction.ALTERNATE_STREAM)
        if (contentType == "LIVE" && hasLastChannel) add(PlayerNoticeAction.LAST_CHANNEL)
    }
    val backLabel = stringResource(R.string.player_back_to_menu)
    val spacing = LocalAppSpacing.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .playerPhoneSafeArea()
            .padding(horizontal = spacing.sm, vertical = spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = ErrorMaxWidth)
                .fillMaxWidth()
                .clip(BrowseShapes.Control)
                .background(AppColors.Surface)
                .padding(horizontal = spacing.md, vertical = spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Text(
                text = stringResource(R.string.player_error_title),
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            FocusSafeLazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                fadeWidth = 0.dp,
            ) {
                items(items = recoveryActions, key = { it.name }) { action ->
                    ActionButton(
                        label = playerNoticeActionLabel(action),
                        primary = action == PlayerNoticeAction.RETRY,
                        onClick = { onAction(action) },
                    )
                }
                if (onBack != null) {
                    item(key = "back") {
                        ActionButton(label = backLabel, primary = false, onClick = onBack)
                    }
                }
            }
        }
    }
}

/**
 * Resume prompt on a phone: a compact card on a dark scrim with the title, the question, and two 48dp buttons side
 * by side, "Resume" as the one primary and "Start over" secondary. About 160dp tall, so it fits the upright band.
 */
@Composable
internal fun PlayerResumePromptPhone(
    title: String,
    onStartOver: () -> Unit,
    onResume: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = ModalScrimAlpha))
            .blockTouchBehind()
            .playerPhoneSafeArea()
            .padding(horizontal = spacing.md, vertical = spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = PromptMaxWidth)
                .fillMaxWidth()
                .clip(BrowseShapes.Control)
                .background(AppColors.CanvasElevated)
                .padding(spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Text(
                text = stringResource(R.string.player_resume_title),
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.player_resume_desc, title),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                PromptButton(
                    label = stringResource(R.string.player_resume_start_over),
                    primary = false,
                    onClick = onStartOver,
                    modifier = Modifier.weight(1f),
                )
                PromptButton(
                    label = stringResource(R.string.player_resume),
                    primary = true,
                    onClick = onResume,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Close-playback confirmation on a phone: same compact card as [PlayerResumePromptPhone]; "No" is the primary. */
@Composable
internal fun PlayerClosePlaybackConfirmationPhone(
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = ModalScrimAlpha))
            .blockTouchBehind()
            .playerPhoneSafeArea()
            .padding(horizontal = spacing.md, vertical = spacing.xs),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = PromptMaxWidth)
                .fillMaxWidth()
                .clip(BrowseShapes.Control)
                .background(AppColors.CanvasElevated)
                .padding(spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Text(
                text = stringResource(R.string.player_close_playback_title),
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.player_close_playback_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                PromptButton(
                    label = stringResource(R.string.player_close_playback_confirm),
                    primary = false,
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                )
                PromptButton(
                    label = stringResource(R.string.player_close_playback_cancel),
                    primary = true,
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * Next-episode countdown on a phone: an opaque card about 140dp tall at the bottom end of the band, with the
 * countdown arc, the episode and two 48dp buttons ("Play now" primary, "Cancel" secondary). No thumbnail.
 */
@Composable
internal fun NextEpisodeCountdownOverlayPhone(
    nextEpisode: Episode,
    secondsRemaining: Int,
    totalSeconds: Int = 10,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val trackColor = BrowseColors.ControlContainer
    val progressColor = AppColors.Brand
    val progress = (secondsRemaining.toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)
    val animatedSweep by animateFloatAsState(
        targetValue = 360f * progress,
        animationSpec = tween(durationMillis = CountdownAnimationMs, easing = LinearEasing),
        label = "countdown_arc_phone",
    )
    val episodeLabel = buildString {
        append("S${nextEpisode.seasonNumber}E${nextEpisode.episodeNumber}")
        if (nextEpisode.title.isNotBlank()) append(" · ${nextEpisode.title}")
    }

    Column(
        modifier = modifier
            .widthIn(max = CountdownMaxWidth)
            .clip(BrowseShapes.Control)
            .background(AppColors.CanvasElevated)
            .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(CountdownArcSize)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawArc(
                        color = trackColor,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = CountdownArcStroke.toPx()),
                    )
                    drawArc(
                        color = progressColor,
                        startAngle = -90f,
                        sweepAngle = animatedSweep,
                        useCenter = false,
                        style = Stroke(width = CountdownArcStroke.toPx(), cap = StrokeCap.Round),
                    )
                }
                Text(
                    text = secondsRemaining.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = AppColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.player_up_next),
                    style = MaterialTheme.typography.labelMedium,
                    color = AppColors.TextSecondary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = episodeLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.player_auto_play_countdown, secondsRemaining),
                    style = MaterialTheme.typography.labelMedium,
                    color = AppColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            PromptButton(
                label = stringResource(R.string.player_auto_play_play_now),
                primary = true,
                onClick = onPlayNow,
                modifier = Modifier.weight(1f),
            )
            PromptButton(
                label = stringResource(R.string.player_auto_play_cancel),
                primary = false,
                onClick = onCancel,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Skip-chapter button on a phone: the shared over-video pill (own scrim, 48dp tall) with a skip icon. */
@Composable
internal fun SkipChapterOverlayPhone(
    chapterType: SkippableChapterType,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = when (chapterType) {
        SkippableChapterType.INTRO -> stringResource(R.string.player_skip_intro)
        SkippableChapterType.OPENING -> stringResource(R.string.player_skip_opening)
        SkippableChapterType.RECAP -> stringResource(R.string.player_skip_recap)
        SkippableChapterType.OUTRO -> stringResource(R.string.player_skip_outro)
    }
    Box(modifier = modifier.widthIn(max = SkipMaxWidth)) {
        PlayerPhoneLabeledAction(
            icon = Icons.Default.SkipNext,
            label = label,
            onClick = onSkip,
        )
    }
}
