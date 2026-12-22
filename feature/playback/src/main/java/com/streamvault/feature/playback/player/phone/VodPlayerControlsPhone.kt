package com.streamvault.feature.playback.player.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.player.SeekPreviewState
import com.streamvault.feature.playback.player.VodBadges
import com.streamvault.feature.playback.player.VodEndsAtRow
import com.streamvault.feature.playback.player.VodEpisodeHeader
import com.streamvault.feature.playback.player.VodOverlayState
import com.streamvault.feature.playback.player.VodPanelOpenerFocus
import com.streamvault.feature.playback.player.VodStartBadgeContainer
import com.streamvault.feature.playback.player.formatVodDuration

/** Black behind a text run over video: at least 55% (rule 9), limited to the text itself. */
private const val TextScrimAlpha = PlayerPhoneTextScrimAlpha

/** Stream badges (quality, codecs) only fit beside the title when the video is at least this wide. */
private val BadgesMinWidth = 600.dp

/**
 * VOD controls for the phone player (films and episodes), drawn over video: a top row (back, title, picture in
 * picture, settings), a centre cluster (episode skips, seek, play/pause) and a bottom block (timeline and, on its
 * side, the labelled actions). Same inputs as the television overlay, plus [onBack] and [onEnterPictureInPicture].
 * It draws nothing in picture-in-picture or while touch is locked (the gesture layer owns the unlock button).
 * [playButtonFocusRequester] and [panelOpenerFocus] are unused: touch has no focus.
 */
@Composable
internal fun VodPlayerControlsPhone(
    visible: Boolean,
    title: String,
    overlayState: VodOverlayState,
    episodeHeader: VodEpisodeHeader?,
    badges: List<String>,
    isPlaying: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    seekPreview: SeekPreviewState,
    playButtonFocusRequester: FocusRequester,
    panelOpenerFocus: VodPanelOpenerFocus = remember { VodPanelOpenerFocus() },
    onTogglePlayPause: () -> Unit,
    onSeekBackward: () -> Unit,
    onSeekForward: () -> Unit,
    onPreviousChapter: () -> Unit,
    onNextChapter: () -> Unit,
    onOpenChapters: () -> Unit,
    onOpenEpisodes: () -> Unit,
    onPlayPreviousEpisode: () -> Unit = {},
    onPlayNextEpisode: () -> Unit = {},
    onOpenSubtitleTracks: () -> Unit,
    onOpenAudioTracks: () -> Unit,
    onOpenSettings: () -> Unit,
    onSeekToPosition: (Long) -> Unit,
    onSetScrubbingMode: (Boolean) -> Unit,
    onSeekPreviewPositionChanged: (Long?) -> Unit,
    onUserInteraction: () -> Unit,
    onBack: () -> Unit,
    onEnterPictureInPicture: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state = LocalPlayerPhoneState.current ?: return
    if (!state.interactive || state.locked) return

    val spacing = LocalAppSpacing.current
    val vodControlsLabel = stringResource(R.string.player_vod_controls)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val portraitPage = state.portraitPage
    // The position the finger is on while scrubbing, shown in place of the current time.
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    val shownPositionMs = scrubMs ?: if (seekPreview.visible) seekPreview.positionMs else currentPositionMs
    val isScrubbing = scrubMs != null || seekPreview.visible

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .restartAutoHideOnTouch(onUserInteraction)
                .semantics { contentDescription = vodControlsLabel }
        ) {
            PlayerPhoneEdgeScrims()
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .playerPhoneSafeArea()
                    .padding(horizontal = spacing.xs, vertical = spacing.xs)
            ) {
                val bandWidth = maxWidth
                // Top row: back, title block, badges (on its side), picture in picture, settings.
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                ) {
                    PlayerPhoneIconButton(
                        icon = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.player_phone_back),
                        onClick = onBack
                    )
                    if (portraitPage) {
                        Spacer(modifier = Modifier.weight(1f))
                    } else {
                        val episodeCode = if (
                            episodeHeader != null && episodeHeader.seasonNumber > 0 && episodeHeader.episodeNumber > 0
                        ) {
                            stringResource(
                                R.string.player_episode_code_format,
                                episodeHeader.seasonNumber,
                                episodeHeader.episodeNumber
                            )
                        } else {
                            null
                        }
                        val chapterText = overlayState.currentChapter?.let { chapter ->
                            stringResource(R.string.player_chapter_title, chapter.index, chapter.title)
                        }
                        val subtitle = listOfNotNull(
                            episodeCode,
                            episodeHeader?.episodeTitle?.takeIf { it.isNotBlank() },
                            chapterText
                        ).joinToString(" · ").ifEmpty { null }
                        Box(modifier = Modifier.weight(1f)) {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .clip(RoundedCornerShape(spacing.xs))
                                    .background(Color.Black.copy(alpha = TextScrimAlpha))
                                    .padding(horizontal = spacing.xs, vertical = spacing.xxs)
                            ) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (subtitle != null) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (bandWidth >= BadgesMinWidth) {
                            VodBadges(badges = badges, container = VodStartBadgeContainer)
                        }
                    }
                    PlayerPhoneIconButton(
                        icon = Icons.Default.PictureInPictureAlt,
                        contentDescription = stringResource(R.string.player_picture_in_picture),
                        onClick = onEnterPictureInPicture
                    )
                    if (overlayState.showSettingsAction) {
                        PlayerPhoneIconButton(
                            icon = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.player_playback_settings),
                            onClick = onOpenSettings
                        )
                    }
                }

                // Centre cluster. Chapter skips sit here only on its side, where there is room; upright they are
                // reached through the Chapters sheet.
                val showChapterSkip = overlayState.showChapterSkipActions && !portraitPage
                // Previous and next episode keep a slot each whenever either exists, so play stays in the middle.
                val episodeSlots = overlayState.showPreviousEpisodeAction || overlayState.showNextEpisodeAction
                val buttonCount = 3 +
                    (if (episodeSlots) 2 else 0) +
                    (if (showChapterSkip) 2 else 0)
                val fitsDefault = PlayerPhoneTransportButtonSize * (buttonCount - 1) +
                    PlayerPhonePlayButtonSize +
                    spacing.sm * (buttonCount - 1) <= maxWidth
                val transportSize = if (fitsDefault) PlayerPhoneTransportButtonSize else PlayerPhoneTouchTarget
                val transportIconSize = if (fitsDefault) PlayerPhoneTransportIconSize else PlayerPhoneIconSize
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (fitsDefault) spacing.sm else spacing.xs)
                ) {
                    if (showChapterSkip) {
                        PlayerPhoneIconButton(
                            icon = if (isRtl) Icons.Default.FastForward else Icons.Default.FastRewind,
                            contentDescription = stringResource(R.string.player_previous_chapter),
                            onClick = onPreviousChapter,
                            size = transportSize,
                            iconSize = transportIconSize
                        )
                    }
                    if (overlayState.showPreviousEpisodeAction) {
                        PlayerPhoneIconButton(
                            icon = if (isRtl) Icons.Default.SkipNext else Icons.Default.SkipPrevious,
                            contentDescription = stringResource(R.string.player_previous_episode),
                            onClick = onPlayPreviousEpisode,
                            size = transportSize,
                            iconSize = transportIconSize
                        )
                    } else if (episodeSlots) {
                        Spacer(modifier = Modifier.size(transportSize))
                    }
                    PlayerPhoneIconButton(
                        icon = if (isRtl) Icons.Default.Forward10 else Icons.Default.Replay10,
                        contentDescription = stringResource(R.string.player_rewind_10_seconds),
                        onClick = onSeekBackward,
                        size = transportSize,
                        iconSize = transportIconSize
                    )
                    PlayerPhoneIconButton(
                        icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.player_pause else R.string.player_play),
                        onClick = onTogglePlayPause,
                        size = PlayerPhonePlayButtonSize,
                        iconSize = PlayerPhoneTransportIconSize,
                        primary = true
                    )
                    PlayerPhoneIconButton(
                        icon = if (isRtl) Icons.Default.Replay10 else Icons.Default.Forward10,
                        contentDescription = stringResource(R.string.player_forward_10_seconds),
                        onClick = onSeekForward,
                        size = transportSize,
                        iconSize = transportIconSize
                    )
                    if (overlayState.showNextEpisodeAction) {
                        PlayerPhoneIconButton(
                            icon = if (isRtl) Icons.Default.SkipPrevious else Icons.Default.SkipNext,
                            contentDescription = stringResource(R.string.player_next_episode),
                            onClick = onPlayNextEpisode,
                            size = transportSize,
                            iconSize = transportIconSize
                        )
                    } else if (episodeSlots) {
                        Spacer(modifier = Modifier.size(transportSize))
                    }
                    if (showChapterSkip) {
                        PlayerPhoneIconButton(
                            icon = if (isRtl) Icons.Default.FastRewind else Icons.Default.FastForward,
                            contentDescription = stringResource(R.string.player_next_chapter),
                            onClick = onNextChapter,
                            size = transportSize,
                            iconSize = transportIconSize
                        )
                    }
                }

                // Bottom block: ends-at line, timeline row, then (on its side) the labelled actions.
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    if (!portraitPage) {
                        // The television line relies on a text shadow; here it gets its own black, sized to the text.
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            VodEndsAtRow(
                                positionMs = currentPositionMs,
                                durationMs = durationMs,
                                playbackSpeed = playbackSpeed,
                                modifier = Modifier
                                    .width(IntrinsicSize.Max)
                                    .clip(RoundedCornerShape(spacing.xs))
                                    .background(Color.Black.copy(alpha = TextScrimAlpha))
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PhoneTimeLabel(text = formatVodDuration(shownPositionMs), emphasised = isScrubbing)
                        PlayerPhoneTimeline(
                            positionMs = currentPositionMs,
                            durationMs = durationMs,
                            onScrubStart = {
                                onSetScrubbingMode(true)
                                onUserInteraction()
                            },
                            onScrub = { positionMs ->
                                scrubMs = positionMs
                                onSeekPreviewPositionChanged(positionMs)
                            },
                            onScrubEnd = { positionMs ->
                                scrubMs = null
                                onSeekToPosition(positionMs)
                                onSeekPreviewPositionChanged(null)
                                onSetScrubbingMode(false)
                            },
                            onScrubCancel = {
                                scrubMs = null
                                onSeekPreviewPositionChanged(null)
                                onSetScrubbingMode(false)
                            },
                            modifier = Modifier.weight(1f),
                            enabled = durationMs > 0L
                        )
                        PhoneTimeLabel(text = formatVodDuration(durationMs))
                        if (portraitPage && state.canRotate) {
                            PlayerPhoneIconButton(
                                icon = Icons.Default.Fullscreen,
                                contentDescription = stringResource(R.string.player_phone_fullscreen),
                                onClick = state.toggleOrientation
                            )
                        }
                    }
                    if (!portraitPage) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(spacing.xs)
                            ) {
                                if (overlayState.showSubtitleAction) {
                                    PlayerPhoneLabeledAction(
                                        icon = Icons.Default.ClosedCaption,
                                        label = stringResource(R.string.player_subs),
                                        onClick = onOpenSubtitleTracks
                                    )
                                }
                                if (overlayState.showAudioAction) {
                                    PlayerPhoneLabeledAction(
                                        icon = Icons.Default.Audiotrack,
                                        label = stringResource(R.string.player_audio),
                                        onClick = onOpenAudioTracks
                                    )
                                }
                                if (overlayState.showEpisodesAction) {
                                    PlayerPhoneLabeledAction(
                                        icon = Icons.Default.VideoLibrary,
                                        label = stringResource(R.string.player_episodes),
                                        onClick = onOpenEpisodes
                                    )
                                }
                                if (overlayState.showChapterAction) {
                                    PlayerPhoneLabeledAction(
                                        icon = Icons.Default.MenuBook,
                                        label = stringResource(R.string.player_chapters),
                                        onClick = onOpenChapters
                                    )
                                }
                            }
                            PlayerPhoneIconButton(
                                icon = Icons.Default.Lock,
                                contentDescription = stringResource(R.string.player_phone_lock),
                                onClick = { state.locked = true }
                            )
                            if (state.canRotate) {
                                PlayerPhoneIconButton(
                                    icon = Icons.Default.ScreenRotation,
                                    contentDescription = stringResource(R.string.player_phone_rotate),
                                    onClick = state.toggleOrientation
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A time beside the timeline, on its own black so it reads over any frame. */
@Composable
private fun PhoneTimeLabel(text: String, emphasised: Boolean = false) {
    val spacing = LocalAppSpacing.current
    Text(
        text = text,
        modifier = Modifier
            .padding(horizontal = spacing.xxs)
            .clip(RoundedCornerShape(spacing.xs))
            .background(Color.Black.copy(alpha = TextScrimAlpha))
            .padding(horizontal = spacing.xs, vertical = spacing.xxs),
        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
        color = Color.White,
        fontWeight = if (emphasised) FontWeight.Bold else null,
        maxLines = 1,
        overflow = TextOverflow.Clip
    )
}
