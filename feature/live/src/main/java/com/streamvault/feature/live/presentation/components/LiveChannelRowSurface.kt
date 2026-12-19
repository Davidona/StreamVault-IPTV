package com.streamvault.feature.live.presentation.components

import com.streamvault.core.ui.components.shell.BadgeScrimAlpha
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.LocalAppTypeTokens
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.live.R
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.shell.StatusPill
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.AppMotion
import com.streamvault.core.ui.design.BrowseFocusSpec as FocusSpec
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.mouseClickable
import com.streamvault.core.ui.interaction.rememberTvInteractionSounds
import com.streamvault.domain.model.Channel
import com.streamvault.domain.playback.archivePlaybackCapability

@Composable
fun LiveChannelRowSurface(
    channel: Channel,
    nowMs: Long,
    onClick: () -> Unit,
    sourceBadgeLabel: String? = null,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    isLocked: Boolean = false,
    isReorderMode: Boolean = false,
    isDragging: Boolean = false,
    rowHeight: Dp = 68.dp,
    liveLabel: String = stringResource(R.string.card_live_badge),
    noScheduleLabel: String = stringResource(R.string.label_no_schedule),
    lockedLabel: String = stringResource(R.string.a11y_locked),
    movingLabel: String = stringResource(R.string.badge_moving),
    savedLabel: String = stringResource(R.string.badge_saved),
    catchUpLabel: String = stringResource(R.string.badge_catch_up),
    accessibilityDescription: String? = null
) {
    var isFocused by remember { mutableStateOf(false) }
    val sounds = rememberTvInteractionSounds()
    val focusRequester = remember { FocusRequester() }
    val hasArchive = channel.archivePlaybackCapability().canBuildReplayCandidate
    val resolvedAccessibilityDescription = accessibilityDescription ?: buildString {
        append(
            channel.displayNumber
                ?.let { stringResource(R.string.a11y_channel_with_number, it, channel.name) }
                ?: channel.name
        )
        channel.currentProgram?.title?.takeIf { it.isNotBlank() }
            ?.let { append(". ").append(stringResource(R.string.a11y_now_playing, it)) }
        if (channel.isFavorite) append(". ").append(stringResource(R.string.a11y_favorite))
        if (hasArchive) append(". ").append(stringResource(R.string.a11y_catch_up_available))
    }
    val scale by animateFloatAsState(
        targetValue = if (isDragging) FocusSpec.FocusedScale else 1f,
        animationSpec = AppMotion.FocusSpec,
        label = "liveRowScale"
    )
    val channelDescription = buildString {
        append(channel.displayNumber?.let { "$it  ${channel.name}" } ?: channel.name)
        channel.currentProgram?.title?.takeIf { it.isNotBlank() }?.let { append(". $it") }
        if (channel.isFavorite) append(". ").append(stringResource(R.string.a11y_favorite))
        if (hasArchive) append(". ").append(stringResource(R.string.a11y_catch_up_available))
    }
    Surface(
        onClick = { sounds.playSelect(); onClick() },
        onLongClick = onLongClick,
        modifier = modifier
            .focusRequester(focusRequester)
            .fillMaxWidth()
            .mouseClickable(focusRequester = focusRequester, onLongClick = onLongClick, onClick = { sounds.playSelect(); onClick() })
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .semantics(mergeDescendants = true) {
                contentDescription = resolvedAccessibilityDescription
                if (isLocked) stateDescription = lockedLabel
            }
            .onFocusChanged { if (it.isFocused && !isFocused) sounds.playNavigate(); isFocused = it.isFocused },
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        colors = ClickableSurfaceDefaults.colors(containerColor = AppColors.SurfaceElevated, focusedContainerColor = AppColors.SurfaceEmphasis),
        // No stroke at rest (rule 14): the ring is the only stroke, and the container change carries focus with it.
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(if (isDragging) 4.dp else FocusSpec.SelectableRingWidth, if (isDragging) AppColors.Warning else AppColors.Focus),
                shape = BrowseShapes.Control
            )
        )
    ) {
        Box {
            LiveChannelRowCard(
                highlighted = isFocused,
                channel = channel,
                nowMs = nowMs,
                sourceBadgeLabel = sourceBadgeLabel,
                modifier = Modifier.fillMaxWidth(),
                rowHeight = rowHeight,
                liveLabel = liveLabel,
                noScheduleLabel = noScheduleLabel,
                savedLabel = savedLabel,
                catchUpLabel = catchUpLabel
            )
            if (isLocked) {
                Box(modifier = Modifier.fillMaxSize().background(AppColors.HeroBottom.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
                    StatusPill(label = lockedLabel, containerColor = AppColors.SurfaceEmphasis, contentColor = AppColors.TextPrimary)
                }
            }
            if (isReorderMode && isDragging) {
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                    StatusPill(label = movingLabel, containerColor = AppColors.Warning, contentColor = Color.Black)
                }
            }
            if (!isLocked && !isReorderMode && channel.isFavorite) {
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color.Black.copy(alpha = BadgeScrimAlpha), RoundedCornerShape(4.dp)).padding(4.dp)) {
                    Icon(imageVector = Icons.Filled.Star, contentDescription = null, tint = AppColors.MediaWarning, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

@Composable
fun LiveChannelRowCard(
    highlighted: Boolean = false,
    channel: Channel,
    nowMs: Long,
    sourceBadgeLabel: String? = null,
    modifier: Modifier = Modifier,
    rowHeight: Dp = 68.dp,
    liveLabel: String = stringResource(R.string.card_live_badge),
    noScheduleLabel: String = stringResource(R.string.label_no_schedule),
    savedLabel: String = stringResource(R.string.badge_saved),
    catchUpLabel: String = stringResource(R.string.badge_catch_up)
) {
    val dense = rowHeight <= 56.dp
    val ultraCompact = rowHeight <= 60.dp
    val logoWidth = if (dense) 42.dp else if (ultraCompact) 46.dp else 52.dp
    val hasArchive = channel.archivePlaybackCapability().canBuildReplayCandidate
    Box(modifier = modifier.clip(BrowseShapes.Panel).background(if (highlighted) AppColors.SurfaceEmphasis else AppColors.SurfaceElevated).fillMaxWidth().height(rowHeight)) {
        Row(modifier = Modifier.fillMaxSize().padding(horizontal = if (ultraCompact) 8.dp else 10.dp, vertical = if (ultraCompact) 5.dp else 6.dp), horizontalArrangement = Arrangement.spacedBy(if (ultraCompact) 8.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.width(logoWidth).fillMaxHeight().clip(BrowseShapes.Artwork)) {
                ChannelLogoBadge(channelName = channel.name, logoUrl = channel.logoUrl, backgroundColor = AppColors.SurfaceEmphasis, contentPadding = PaddingValues(if (dense) 5.dp else 8.dp), textStyle = MaterialTheme.typography.titleLarge, textColor = AppColors.TextSecondary, modifier = Modifier.fillMaxSize())
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!dense) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(label = liveLabel, containerColor = AppColors.Live)
                        if (channel.isFavorite) StatusPill(label = savedLabel, containerColor = AppColors.Warning, contentColor = Color.Black)
                        if (hasArchive) StatusPill(label = catchUpLabel, containerColor = AppColors.Brand)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (channel.numberVisible) {
                        Text(
                            text = channel.displayNumber?.toString()?.padStart(2, '0') ?: "--",
                            style = LocalAppTypeTokens.current.labelNumeric,
                            color = AppColors.TextSecondary,
                            maxLines = 1
                        )
                    }
                    // Provider channel names mix scripts; Content direction aligns each name to its own first strong character.
                    LiveFocusedMarqueeText(
                        text = channel.name,
                        isFocused = highlighted,
                        style = (if (dense) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleSmall).copy(textDirection = TextDirection.Content),
                        color = AppColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
                val program = channel.currentProgram
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (program != null) {
                        LiveFocusedMarqueeText(text = program.title, isFocused = highlighted, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextSecondary, modifier = Modifier.weight(1f))
                    } else {
                        Text(text = noScheduleLabel, style = MaterialTheme.typography.bodyMedium, color = AppColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    LiveChannelProviderName(sourceBadgeLabel)
                }
                if (program != null) {
                    if (!dense) {
                        LinearProgressIndicator(progress = { liveChannelProgressFraction(nowMs, program.startTime, program.endTime) }, modifier = Modifier.fillMaxWidth().height(2.dp).clip(BrowseShapes.Control), color = AppColors.Info, trackColor = AppColors.SurfaceEmphasis)
                    }
                }
            }
        }
    }
}
