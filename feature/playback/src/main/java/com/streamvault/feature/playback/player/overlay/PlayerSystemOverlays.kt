package com.streamvault.feature.playback.player.overlay

import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.components.dialogs.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.feature.playback.R
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.focusRingButtonBorder
import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.core.ui.design.secondaryButtonColors
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.feature.playback.player.PlayerNoticeAction
import com.streamvault.feature.playback.player.PlayerNoticeState
import com.streamvault.feature.playback.player.PlayerAudioVideoOffsetUiState
import com.streamvault.feature.playback.player.PlayerRecoveryType
import com.streamvault.feature.playback.player.PlayerViewModel
import com.streamvault.feature.playback.player.SleepTimerUiState
import com.streamvault.core.ui.theme.AccentAmber
import com.streamvault.core.ui.theme.ErrorColor
import com.streamvault.core.ui.theme.OnBackground
import com.streamvault.core.ui.theme.OnSurface
import com.streamvault.core.ui.theme.OnSurfaceDim
import com.streamvault.core.ui.theme.Primary
import com.streamvault.core.ui.theme.SurfaceElevated
import com.streamvault.core.ui.theme.SurfaceHighlight
import com.streamvault.core.ui.theme.PrimaryLight
import com.streamvault.core.ui.theme.TextSecondary
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ChannelQualityOption
import com.streamvault.domain.model.Episode
import com.streamvault.domain.model.LiveChannelVariant
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerTrack
import com.streamvault.player.PLAYER_TRACK_AUTO_ID
import com.streamvault.player.TrackType
import com.streamvault.feature.playback.player.StremioPlayerSubtitleOption
import com.streamvault.feature.playback.player.StremioSubtitlePickerState
import com.streamvault.feature.playback.player.phone.LocalPlayerPhoneState
import com.streamvault.feature.playback.player.phone.NextEpisodeCountdownOverlayPhone
import com.streamvault.feature.playback.player.phone.PlayerClosePlaybackConfirmationPhone
import com.streamvault.feature.playback.player.phone.PlayerErrorOverlayPhone
import com.streamvault.feature.playback.player.phone.PlayerNoticeBannerPhone
import com.streamvault.feature.playback.player.phone.PlayerResumePromptPhone
import com.streamvault.player.AUDIO_VIDEO_OFFSET_MAX_MS
import com.streamvault.player.AUDIO_VIDEO_OFFSET_MIN_MS
import com.streamvault.player.SUBTITLE_OFFSET_MAX_MS
import com.streamvault.player.SUBTITLE_OFFSET_MIN_MS
import com.streamvault.player.SUBTITLE_OFFSET_STEP_MS
import java.util.Locale
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton

@Composable
fun PlayerNoticeBanner(
    notice: PlayerNoticeState?,
    onDismiss: () -> Unit,
    onAction: (PlayerNoticeAction) -> Unit,
    modifier: Modifier = Modifier
) {
    if (LocalPlayerPhoneState.current != null) {
        PlayerNoticeBannerPhone(notice, onDismiss, onAction, modifier)
        return
    }
    if (notice == null) return
    val spacing = LocalAppSpacing.current

    Box(
        modifier = modifier,
        contentAlignment = Alignment.TopCenter
    ) {
        // Opaque themed panel limited to the text region, so the notice never sits directly on video.
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .clip(BrowseShapes.Control)
                .background(AppColors.Surface)
                .padding(horizontal = spacing.lg, vertical = spacing.sm)
                .focusGroup()
        ) {
            Text(
                text = notice.message,
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextPrimary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            if (notice.actions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(spacing.sm))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    notice.actions.forEach { action ->
                        TvButton(
                            onClick = { onAction(action) },
                            shape = ButtonDefaults.shape(BrowseShapes.Control),
                            colors = secondaryButtonColors(),
                            border = focusRingButtonBorder(BrowseShapes.Control),
                            scale = ButtonDefaults.scale(focusedScale = 1.035f)
                        ) {
                            Text(
                                text = playerNoticeActionLabel(action),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlayerErrorOverlay(
    playerError: PlayerError?,
    contentType: String,
    hasAlternateStream: Boolean,
    hasLastChannel: Boolean,
    onAction: (PlayerNoticeAction) -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (LocalPlayerPhoneState.current != null) {
        PlayerErrorOverlayPhone(playerError, contentType, hasAlternateStream, hasLastChannel, onAction, onBack, modifier)
        return
    }
    val fallbackMessage = when (playerError) {
        is PlayerError.NetworkError -> stringResource(R.string.player_error_network)
        is PlayerError.SourceError -> stringResource(R.string.player_error_source)
        is PlayerError.DecoderError -> stringResource(R.string.player_error_decoder)
        is PlayerError.DrmError -> stringResource(R.string.player_error_drm)
        is PlayerError.UnknownError -> stringResource(R.string.player_error_unknown)
        null -> stringResource(R.string.player_error_unknown)
    }
    // Prefer the detailed engine message (e.g. "No decoder available for codec H.265/HEVC")
    // and fall back to the generic localised string when the message is absent or unhelpful.
    val errorMessage = playerError?.message?.takeIf { it.isNotBlank() } ?: fallbackMessage
    val recoveryActions = buildList {
        add(PlayerNoticeAction.RETRY)
        if (contentType == "LIVE" && hasAlternateStream) add(PlayerNoticeAction.ALTERNATE_STREAM)
        if (contentType == "LIVE" && hasLastChannel) add(PlayerNoticeAction.LAST_CHANNEL)
    }
    val spacing = LocalAppSpacing.current
    // The root player Box consumes D-pad keys for seeking, so the primary CTA takes focus on
    // entry (AGENTS.md rule 17); the screen lets navigation keys through while this is shown.
    val retryFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        retryFocusRequester.requestFocusSafely(tag = "PlayerErrorOverlay", target = "Retry")
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        // Opaque themed panel limited to the content region, so text never sits on video.
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .clip(BrowseShapes.Control)
                .background(AppColors.Surface)
                .padding(horizontal = spacing.lg, vertical = spacing.md)
                .focusGroup(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.player_error_title),
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextPrimary,
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(spacing.md))
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                recoveryActions.forEach { action ->
                    val isPrimary = action == PlayerNoticeAction.RETRY
                    TvButton(
                        onClick = { onAction(action) },
                        modifier = if (isPrimary) Modifier.focusRequester(retryFocusRequester) else Modifier,
                        shape = ButtonDefaults.shape(BrowseShapes.Control),
                        colors = if (isPrimary) browsePrimaryButtonColors() else secondaryButtonColors(),
                        border = focusRingButtonBorder(BrowseShapes.Control),
                        scale = ButtonDefaults.scale(focusedScale = 1.035f)
                    ) {
                        Text(
                            text = playerNoticeActionLabel(action),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                onBack?.let { back ->
                    TvButton(
                        onClick = back,
                        shape = ButtonDefaults.shape(BrowseShapes.Control),
                        colors = secondaryButtonColors(),
                        border = focusRingButtonBorder(BrowseShapes.Control),
                        scale = ButtonDefaults.scale(focusedScale = 1.035f)
                    ) {
                        Text(
                            text = stringResource(R.string.player_back_to_menu),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = if (contentType == "LIVE" && hasLastChannel) {
                    stringResource(R.string.player_error_live_hint)
                } else {
                    stringResource(R.string.player_error_back)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PlayerTrackSelectionDialog(
    trackType: TrackType?,
    audioTracks: List<PlayerTrack>,
    subtitleTracks: List<PlayerTrack>,
    videoTracks: List<PlayerTrack>,
    isCastConnected: Boolean = false,
    liveTranslationAvailable: Boolean = false,
    liveTranslationActive: Boolean = false,
    stremioSubtitlePicker: StremioSubtitlePickerState = StremioSubtitlePickerState(),
    onlineSubtitleSearchAvailable: Boolean = false,
    subtitleOffsetMs: Int = 0,
    onDismiss: () -> Unit,
    onSelectAudio: (String) -> Unit,
    onSelectVideo: (String) -> Unit,
    onSelectSubtitle: (String?) -> Unit,
    onTrySelectVideo: ((String) -> Boolean)? = null,
    onSelectLiveTranslation: () -> Unit = {},
    onSelectStremioSubtitle: (StremioPlayerSubtitleOption) -> Unit = {},
    onRetryStremioSubtitles: () -> Unit = {},
    onSearchOnlineSubtitles: () -> Unit = {},
    onOpenSubtitleOffset: () -> Unit = {},
    onLoadLocalSubtitle: () -> Unit = {},
    canSavePlaybackQuality: Boolean = false,
    canSaveProviderPlaybackQuality: Boolean = false,
    canSavePlaybackBitrate: Boolean = false,
    canSaveProviderPlaybackBitrate: Boolean = false,
    hasSavedPlaybackQuality: Boolean = false,
    hasSavedProviderPlaybackQuality: Boolean = false,
    canEditPlaybackQuality: Boolean = false,
    hasSavedPlaybackHeight: Boolean = false,
    hasSavedPlaybackBitrate: Boolean = false,
    hasSavedProviderHeight: Boolean = false,
    hasSavedProviderBitrate: Boolean = false,
    playbackHeightHasNoAdditionalLimit: Boolean = false,
    playbackBitrateHasNoAdditionalLimit: Boolean = false,
    canSetTemporaryPlaybackQuality: Boolean = false,
    hasTemporaryPlaybackQuality: Boolean = false,
    onSavePlaybackQuality: () -> Unit = {},
    onSavePlaybackBitrate: () -> Unit = {},
    onRemovePlaybackQuality: () -> Unit = {},
    onSaveProviderPlaybackQuality: () -> Unit = {},
    onSaveProviderPlaybackBitrate: () -> Unit = {},
    onRemoveProviderPlaybackQuality: () -> Unit = {},
    onInheritPlaybackHeight: () -> Unit = {},
    onInheritPlaybackBitrate: () -> Unit = {},
    onNoAdditionalPlaybackHeight: () -> Unit = {},
    onNoAdditionalPlaybackBitrate: () -> Unit = {},
    onInheritProviderHeight: () -> Unit = {},
    onInheritProviderBitrate: () -> Unit = {},
    onSetTemporaryPlaybackQuality: () -> Unit = {},
    onClearTemporaryPlaybackQuality: () -> Unit = {},
) {
    if (trackType == null) return

    val activeItemFocusRequester = remember(trackType) { FocusRequester() }

    val tracks = when (trackType) {
        TrackType.AUDIO -> audioTracks
        TrackType.VIDEO -> videoTracks
        TrackType.TEXT -> subtitleTracks
    }
    var videoSelectionRejected by remember(trackType) { mutableStateOf(false) }
    val title = when (trackType) {
        TrackType.AUDIO -> stringResource(R.string.player_track_audio)
        TrackType.VIDEO -> stringResource(R.string.player_video_quality)
        TrackType.TEXT -> stringResource(R.string.player_track_subs)
    }

    // Opens on the active option: the selected track, else Off or live translation for subtitles, else the first.
    val subtitlesOffSelected = trackType == TrackType.TEXT && tracks.none { it.isSelected } && !liveTranslationActive
    val translationFocused = trackType == TrackType.TEXT && liveTranslationAvailable && liveTranslationActive
    val selectedTrackIndex = tracks.indexOfFirst {
        it.isSelected && !(trackType == TrackType.TEXT && liveTranslationActive)
    }
    val initialTrackIndex = if (selectedTrackIndex >= 0) selectedTrackIndex else 0
    val trackListState = rememberLazyListState()

    LaunchedEffect(trackType, tracks.firstOrNull()?.id, isCastConnected, selectedTrackIndex, translationFocused) {
        if (trackType == TrackType.VIDEO && isCastConnected) return@LaunchedEffect
        // The active row must be composed before it can take focus; the subtitle list starts with an Off row.
        val offRows = if (trackType == TrackType.TEXT) 1 else 0
        val activeRow = when {
            translationFocused -> offRows + tracks.size
            subtitlesOffSelected -> 0
            else -> offRows + initialTrackIndex
        }
        trackListState.scrollToItem(activeRow)
        activeItemFocusRequester.requestFocusSafely(
            tag = "PlayerTrackSelectionDialog",
            target = "Active track option"
        )
    }

    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 300.dp, max = 400.dp)
                    .background(SurfaceElevated, RoundedCornerShape(12.dp))
                    .padding(24.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_BACK -> false
                            else -> true
                        }
                    }
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
                if (videoSelectionRejected) {
                    Text(
                        text = stringResource(R.string.player_video_quality_selection_blocked),
                        color = ErrorColor,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                FocusSafeLazyColumn(state = trackListState, fadeBackdropAt = rememberPlayerFadeBackdrop(SurfaceElevated), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (trackType == TrackType.TEXT) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_track_off),
                                isSelected = tracks.none { it.isSelected } && !liveTranslationActive,
                                onClick = {
                                    onSelectSubtitle(null)
                                    onDismiss()
                                },
                                modifier = if (subtitlesOffSelected) Modifier.focusRequester(activeItemFocusRequester) else Modifier
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && isCastConnected) {
                        item {
                            Text(
                                text = stringResource(R.string.player_diagnostics_quality_cast_unavailable),
                                color = Color.White.copy(alpha = 0.8f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    } else {
                        itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                            TrackSelectionItem(
                                name = if (track.id == PLAYER_TRACK_AUTO_ID) {
                                    stringResource(R.string.player_quality_mode_auto)
                                } else track.name,
                                isSelected = track.isSelected && !(trackType == TrackType.TEXT && liveTranslationActive),
                                onClick = {
                                    val selected = when (trackType) {
                                        TrackType.AUDIO -> { onSelectAudio(track.id); true }
                                        TrackType.VIDEO -> onTrySelectVideo?.invoke(track.id) ?: run {
                                            onSelectVideo(track.id)
                                            true
                                        }
                                        TrackType.TEXT -> { onSelectSubtitle(track.id); true }
                                    }
                                    if (selected) {
                                        videoSelectionRejected = false
                                        onDismiss()
                                    } else {
                                        videoSelectionRejected = trackType == TrackType.VIDEO
                                    }
                                },
                                modifier = if (!subtitlesOffSelected && !translationFocused && index == initialTrackIndex) {
                                    Modifier.focusRequester(activeItemFocusRequester)
                                } else {
                                    Modifier
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.TEXT && liveTranslationAvailable) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_track_live_translation),
                                isSelected = liveTranslationActive,
                                onClick = {
                                    onSelectLiveTranslation()
                                    onDismiss()
                                },
                                modifier = if (translationFocused) Modifier.focusRequester(activeItemFocusRequester) else Modifier
                            )
                        }
                    }

                    if (trackType == TrackType.TEXT) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_subtitle_delay_action, subtitleOffsetMs),
                                isSelected = false,
                                onClick = onOpenSubtitleOffset
                            )
                        }
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_subtitle_load_from_device),
                                isSelected = false,
                                onClick = onLoadLocalSubtitle
                            )
                        }
                    }

                    if (trackType == TrackType.TEXT && onlineSubtitleSearchAvailable) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_search_online_subtitles),
                                isSelected = false,
                                onClick = onSearchOnlineSubtitles
                            )
                        }
                    }

                    if (trackType == TrackType.TEXT && stremioSubtitlePicker.enabled) {
                        item {
                            Text(
                                text = stringResource(R.string.player_stremio_subtitles_heading),
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                            )
                        }
                        if (stremioSubtitlePicker.loading) {
                            item {
                                Text(
                                    text = stringResource(R.string.player_stremio_subtitles_loading),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.72f),
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                        }
                        if (stremioSubtitlePicker.failed) {
                            item {
                                TrackSelectionItem(
                                    name = stringResource(R.string.player_stremio_subtitles_retry),
                                    isSelected = false,
                                    onClick = onRetryStremioSubtitles
                                )
                            }
                        }
                        if (!stremioSubtitlePicker.loading &&
                            !stremioSubtitlePicker.failed &&
                            stremioSubtitlePicker.options.isEmpty()
                        ) {
                            item {
                                Text(
                                    text = stringResource(R.string.player_stremio_subtitles_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.72f),
                                    modifier = Modifier.padding(vertical = 8.dp)
                                )
                            }
                        }
                        items(stremioSubtitlePicker.options, key = { it.key }) { option ->
                            TrackSelectionItem(
                                name = option.label,
                                isSelected = false,
                                onClick = {
                                    onSelectStremioSubtitle(option)
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canSavePlaybackQuality) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_save_as_limit),
                                isSelected = false,
                                onClick = {
                                    onSavePlaybackQuality()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canSaveProviderPlaybackQuality) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_diagnostics_provider) + ": " +
                                    stringResource(R.string.player_quality_save_as_limit),
                                isSelected = false,
                                onClick = {
                                    onSaveProviderPlaybackQuality()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canSavePlaybackBitrate) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_save_bitrate_as_limit),
                                isSelected = false,
                                onClick = {
                                    onSavePlaybackBitrate()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canSaveProviderPlaybackBitrate) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_diagnostics_provider) + ": " +
                                    stringResource(R.string.player_quality_save_bitrate_as_limit),
                                isSelected = false,
                                onClick = {
                                    onSaveProviderPlaybackBitrate()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canEditPlaybackQuality && hasSavedPlaybackHeight) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_inherit_height_limit),
                                isSelected = false,
                                onClick = {
                                    onInheritPlaybackHeight()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canEditPlaybackQuality && hasSavedPlaybackBitrate) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_inherit_bitrate_limit),
                                isSelected = false,
                                onClick = {
                                    onInheritPlaybackBitrate()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canEditPlaybackQuality) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_no_additional_height_limit),
                                isSelected = playbackHeightHasNoAdditionalLimit,
                                onClick = {
                                    onNoAdditionalPlaybackHeight()
                                    onDismiss()
                                }
                            )
                        }
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_no_additional_bitrate_limit),
                                isSelected = playbackBitrateHasNoAdditionalLimit,
                                onClick = {
                                    onNoAdditionalPlaybackBitrate()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && hasSavedProviderHeight) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_diagnostics_provider) + ": " +
                                    stringResource(R.string.player_quality_inherit_height_limit),
                                isSelected = false,
                                onClick = {
                                    onInheritProviderHeight()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && hasSavedProviderBitrate) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_diagnostics_provider) + ": " +
                                    stringResource(R.string.player_quality_inherit_bitrate_limit),
                                isSelected = false,
                                onClick = {
                                    onInheritProviderBitrate()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && canSetTemporaryPlaybackQuality) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_use_session_limit),
                                isSelected = false,
                                onClick = {
                                    onSetTemporaryPlaybackQuality()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && hasSavedPlaybackQuality) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_remove_saved_limit),
                                isSelected = false,
                                onClick = {
                                    onRemovePlaybackQuality()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && hasSavedProviderPlaybackQuality) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_diagnostics_provider) + ": " +
                                    stringResource(R.string.player_quality_remove_saved_limit),
                                isSelected = false,
                                onClick = {
                                    onRemoveProviderPlaybackQuality()
                                    onDismiss()
                                }
                            )
                        }
                    }

                    if (trackType == TrackType.VIDEO && hasTemporaryPlaybackQuality) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_quality_clear_session_limit),
                                isSelected = false,
                                onClick = {
                                    onClearTemporaryPlaybackQuality()
                                    onDismiss()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ChannelVariantSelectionDialog(
    visible: Boolean,
    channel: Channel?,
    onDismiss: () -> Unit,
    onSelectVariant: (Long) -> Unit
) {
    val variants = channel?.variants.orEmpty()
    if (!visible || channel == null || variants.size <= 1) return

    val firstItemFocusRequester = remember(channel.logicalGroupId, channel.selectedVariantId) { FocusRequester() }

    LaunchedEffect(visible, channel.logicalGroupId, channel.selectedVariantId) {
        firstItemFocusRequester.requestFocusSafely(
            tag = "ChannelVariantSelectionDialog",
            target = "Selected channel variant"
        )
    }

    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 360.dp, max = 520.dp)
                    .background(SurfaceElevated, RoundedCornerShape(12.dp))
                    .padding(24.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_BACK -> false
                            else -> true
                        }
                    }
            ) {
                Text(
                    text = stringResource(R.string.player_channel_variants),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Text(
                    text = channel.canonicalName.ifBlank { channel.name },
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnSurfaceDim,
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
                )

                val initiallyFocusedVariantId = channel.variants
                    .firstOrNull { it.rawChannelId == channel.selectedVariantId }
                    ?.rawChannelId
                    ?: channel.variants.firstOrNull()?.rawChannelId

                FocusSafeLazyColumn(fadeBackdropAt = rememberPlayerFadeBackdrop(SurfaceElevated), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(variants, key = { _, variant -> variant.rawChannelId }) { index, variant ->
                        TrackSelectionItem(
                            name = buildVariantSelectionLabel(variant),
                            isSelected = variant.rawChannelId == channel.selectedVariantId,
                            onClick = {
                                onSelectVariant(variant.rawChannelId)
                                onDismiss()
                            },
                            modifier = if (variant.rawChannelId == initiallyFocusedVariantId) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Dialog for selecting the stream format (e.g. HLS vs MPEG-TS) for a live channel.
 * Shown when the channel has multiple [ChannelQualityOption]s with distinct stream URLs.
 */
@Composable
fun StreamFormatSelectionDialog(
    visible: Boolean,
    channel: Channel?,
    onDismiss: () -> Unit,
    onSelectFormat: (String) -> Unit
) {
    val qualityOptions = channel?.qualityOptions.orEmpty()
    // Only show options that have a distinct stream URL (meaning they are different formats)
    val formatOptions = qualityOptions.filter { !it.url.isNullOrBlank() }
    if (!visible || channel == null || formatOptions.size <= 1) return

    val firstItemFocusRequester = remember(channel.logicalGroupId) { FocusRequester() }

    LaunchedEffect(visible, channel.logicalGroupId) {
        firstItemFocusRequester.requestFocusSafely(
            tag = "StreamFormatSelectionDialog",
            target = "First format option"
        )
    }

    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 360.dp, max = 520.dp)
                    .background(SurfaceElevated, RoundedCornerShape(12.dp))
                    .padding(24.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_BACK -> false
                            else -> true
                        }
                    }
            ) {
                Text(
                    text = stringResource(R.string.player_stream_format),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Text(
                    text = channel.canonicalName.ifBlank { channel.name },
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnSurfaceDim,
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
                )

                FocusSafeLazyColumn(fadeBackdropAt = rememberPlayerFadeBackdrop(SurfaceElevated), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(formatOptions, key = { _, option -> option.url!! }) { index, option ->
                        TrackSelectionItem(
                            name = option.label,
                            isSelected = false,
                            onClick = {
                                onSelectFormat(option.url!!)
                                onDismiss()
                            },
                            modifier = if (index == 0) {
                                Modifier.focusRequester(firstItemFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PlayerSpeedSelectionDialog(
    visible: Boolean,
    selectedSpeed: Float,
    onDismiss: () -> Unit,
    onSelectSpeed: (Float) -> Unit
) {
    if (!visible) return

    val activeItemFocusRequester = remember { FocusRequester() }
    val speedOptions = remember { PlayerViewModel.PLAYBACK_SPEED_OPTIONS }
    // Opens on the current speed, else the first.
    val initialSpeed = speedOptions.firstOrNull { it == selectedSpeed } ?: speedOptions.first()

    LaunchedEffect(visible) {
        activeItemFocusRequester.requestFocusSafely(
            tag = "PlayerSpeedSelectionDialog",
            target = "Current speed option"
        )
    }

    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 300.dp, max = 400.dp)
                    .background(SurfaceElevated, RoundedCornerShape(12.dp))
                    .padding(24.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_BACK -> false
                            else -> true
                        }
                    }
            ) {
                Text(
                    text = stringResource(R.string.player_playback_speed_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                FocusSafeLazyColumn(fadeBackdropAt = rememberPlayerFadeBackdrop(SurfaceElevated), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(speedOptions, key = { it }) { speed ->
                        TrackSelectionItem(
                            name = formatPlaybackSpeedLabel(speed),
                            isSelected = speed == selectedSpeed,
                            onClick = {
                                onSelectSpeed(speed)
                                onDismiss()
                            },
                            modifier = if (speed == initialSpeed) {
                                Modifier.focusRequester(activeItemFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PlayerSleepTimerDialog(
    visible: Boolean,
    title: String,
    selectedMinutes: Int,
    onDismiss: () -> Unit,
    onSelectMinutes: (Int) -> Unit
) {
    if (!visible) return

    val activeItemFocusRequester = remember { FocusRequester() }
    val options = remember { PlayerViewModel.PLAYBACK_TIMER_PRESETS_MINUTES.sorted() }
    // Opens on the current preset, else the first.
    val initialMinutes = options.firstOrNull { it == selectedMinutes } ?: options.first()

    LaunchedEffect(visible) {
        activeItemFocusRequester.requestFocusSafely(
            tag = "PlayerSleepTimerDialog",
            target = "Current timer option"
        )
    }

    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 300.dp, max = 420.dp)
                    .background(SurfaceElevated, RoundedCornerShape(12.dp))
                    .padding(24.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_BACK -> false
                            else -> true
                        }
                    }
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                FocusSafeLazyColumn(fadeBackdropAt = rememberPlayerFadeBackdrop(SurfaceElevated), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(options, key = { it }) { minutes ->
                        TrackSelectionItem(
                            name = formatTimerPresetLabel(minutes),
                            isSelected = minutes == selectedMinutes,
                            onClick = { onSelectMinutes(minutes) },
                            modifier = if (minutes == initialMinutes) {
                                Modifier.focusRequester(activeItemFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PlayerSleepTimerWarningOverlay(
    state: SleepTimerUiState,
    modifier: Modifier = Modifier,
    onExtendStopTimer: () -> Unit,
    onDisableStopTimer: () -> Unit,
    onExtendIdleTimer: () -> Unit,
    onDisableIdleTimer: () -> Unit
) {
    val showStopWarning = state.stopTimerWarningVisible
    val showIdleWarning = !showStopWarning && state.idleTimerWarningVisible
    if (!showStopWarning && !showIdleWarning) return

    val message = if (showStopWarning) {
        stringResource(R.string.player_timer_warning_stop, formatTimerCountdown(state.stopRemainingMs))
    } else {
        stringResource(R.string.player_timer_warning_idle, formatTimerCountdown(state.idleRemainingMs))
    }
    val onExtend = if (showStopWarning) onExtendStopTimer else onExtendIdleTimer
    val onDisable = if (showStopWarning) onDisableStopTimer else onDisableIdleTimer

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = SurfaceDefaults.colors(containerColor = SurfaceElevated.copy(alpha = 0.94f)),
        border = Border(androidx.compose.foundation.BorderStroke(1.dp, Primary.copy(alpha = 0.35f)))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            TvButton(onClick = onExtend) {
                Text(text = stringResource(R.string.player_timer_extend_30))
            }
            TvButton(onClick = onDisable) {
                Text(text = stringResource(R.string.player_timer_disable))
            }
        }
    }
}

@Composable
fun PlayerAudioVideoOffsetDialog(
    visible: Boolean,
    state: PlayerAudioVideoOffsetUiState,
    canSaveChannel: Boolean,
    onDismiss: () -> Unit,
    onAdjust: (Int) -> Unit,
    onReset: () -> Unit,
    onSaveForChannel: () -> Unit,
    onSaveAsGlobal: () -> Unit,
    onUseGlobal: () -> Unit
) {
    if (!visible) return

    val firstItemFocusRequester = remember { FocusRequester() }
    val effectiveLabel = remember(state.effectiveOffsetMs) {
        formatAudioVideoOffsetLabel(state.effectiveOffsetMs)
    }
    val sourceLabel = when {
        state.previewOffsetMs != null -> stringResource(R.string.player_av_sync_preview)
        state.hasChannelOverride -> stringResource(R.string.player_av_sync_channel)
        else -> stringResource(R.string.player_av_sync_global)
    }

    LaunchedEffect(visible) {
        firstItemFocusRequester.requestFocusSafely(
            tag = "PlayerAudioVideoOffsetDialog",
            target = "First A/V sync option"
        )
    }

    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 340.dp, max = 460.dp)
                    .background(SurfaceElevated, RoundedCornerShape(12.dp))
                    .padding(24.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_BACK -> false
                            else -> true
                        }
                    }
            ) {
                Text(
                    text = stringResource(R.string.player_av_sync_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Text(
                    text = stringResource(R.string.player_av_sync_value, effectiveLabel, sourceLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim,
                    modifier = Modifier.padding(top = 6.dp, bottom = 16.dp)
                )

                FocusSafeLazyColumn(fadeBackdropAt = rememberPlayerFadeBackdrop(SurfaceElevated), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        TrackSelectionItem(
                            name = stringResource(R.string.player_av_sync_minus_50),
                            isSelected = false,
                            onClick = { onAdjust(-50) },
                            enabled = state.effectiveOffsetMs > AUDIO_VIDEO_OFFSET_MIN_MS,
                            modifier = Modifier.focusRequester(firstItemFocusRequester)
                        )
                    }
                    item {
                        TrackSelectionItem(
                            name = stringResource(R.string.player_av_sync_plus_50),
                            isSelected = false,
                            onClick = { onAdjust(50) },
                            enabled = state.effectiveOffsetMs < AUDIO_VIDEO_OFFSET_MAX_MS
                        )
                    }
                    item {
                        TrackSelectionItem(
                            name = stringResource(R.string.player_av_sync_reset),
                            isSelected = state.effectiveOffsetMs == 0,
                            onClick = onReset
                        )
                    }
                    if (canSaveChannel) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_av_sync_save_channel),
                                isSelected = state.hasChannelOverride && state.previewOffsetMs == null,
                                onClick = {
                                    onSaveForChannel()
                                    onDismiss()
                                }
                            )
                        }
                    }
                    item {
                        TrackSelectionItem(
                            name = stringResource(R.string.player_av_sync_save_global),
                            isSelected = false,
                            onClick = {
                                onSaveAsGlobal()
                                onDismiss()
                            }
                        )
                    }
                    if (canSaveChannel && state.hasChannelOverride) {
                        item {
                            TrackSelectionItem(
                                name = stringResource(R.string.player_av_sync_use_global),
                                isSelected = false,
                                onClick = {
                                    onUseGlobal()
                                    onDismiss()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlayerSubtitleOffsetDialog(
    visible: Boolean,
    offsetMs: Int,
    onDismiss: () -> Unit,
    onAdjust: (Int) -> Unit,
    onReset: () -> Unit
) {
    if (!visible) return

    val firstItemFocusRequester = remember { FocusRequester() }
    LaunchedEffect(visible) {
        firstItemFocusRequester.requestFocusSafely(
            tag = "PlayerSubtitleOffsetDialog",
            target = "Earlier subtitle timing option"
        )
    }

    Dialog(
        // The dialog draws its own full-screen scrim; the window dim would stack on it.
        dimAmount = 0f,
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.8f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 340.dp, max = 460.dp)
                    .background(SurfaceElevated, RoundedCornerShape(12.dp))
                    .padding(24.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN,
                            KeyEvent.KEYCODE_DPAD_LEFT,
                            KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_NUMPAD_ENTER,
                            KeyEvent.KEYCODE_BACK -> false
                            else -> true
                        }
                    }
            ) {
                Text(
                    text = stringResource(R.string.player_subtitle_delay_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Text(
                    text = stringResource(R.string.player_subtitle_delay_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = OnSurfaceDim,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Text(
                    text = stringResource(R.string.player_subtitle_delay_current, offsetMs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Primary,
                    modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)
                )

                FocusSafeLazyColumn(fadeBackdropAt = rememberPlayerFadeBackdrop(SurfaceElevated), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        TrackSelectionItem(
                            name = stringResource(R.string.player_subtitle_delay_earlier, SUBTITLE_OFFSET_STEP_MS),
                            isSelected = false,
                            onClick = { onAdjust(-SUBTITLE_OFFSET_STEP_MS) },
                            enabled = offsetMs > SUBTITLE_OFFSET_MIN_MS,
                            modifier = Modifier.focusRequester(firstItemFocusRequester)
                        )
                    }
                    item {
                        TrackSelectionItem(
                            name = stringResource(R.string.player_subtitle_delay_later, SUBTITLE_OFFSET_STEP_MS),
                            isSelected = false,
                            onClick = { onAdjust(SUBTITLE_OFFSET_STEP_MS) },
                            enabled = offsetMs < SUBTITLE_OFFSET_MAX_MS
                        )
                    }
                    item {
                        TrackSelectionItem(
                            name = stringResource(R.string.player_subtitle_delay_reset),
                            isSelected = offsetMs == 0,
                            onClick = onReset
                        )
                    }
                }
            }
        }
    }
}

internal fun formatPlaybackSpeedLabel(speed: Float): String {
    return if (speed % 1f == 0f) {
        "${speed.toInt()}x"
    } else {
        "${("%.2f".format(Locale.US, speed)).trimEnd('0').trimEnd('.')}x"
    }
}

@Composable
internal fun formatTimerPresetLabel(minutes: Int): String =
    if (minutes <= 0) {
        stringResource(R.string.player_timer_off)
    } else {
        androidx.compose.ui.platform.LocalContext.current.resources.getQuantityString(
            R.plurals.settings_timer_minutes,
            minutes,
            minutes
        )
    }

private fun formatTimerCountdown(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) + 999L) / 1000L
    if (totalSeconds < 60L) return "${totalSeconds}s"
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (seconds == 0L) "${minutes}m" else "${minutes}m ${seconds}s"
}

private fun formatAudioVideoOffsetLabel(offsetMs: Int): String = when {
    offsetMs > 0 -> "+$offsetMs ms"
    offsetMs < 0 -> "$offsetMs ms"
    else -> "0 ms"
}

private fun buildVariantSelectionLabel(variant: LiveChannelVariant): String {
    val metaParts = buildList {
        variant.attributes.resolutionLabel?.let(::add)
        variant.attributes.codecLabel?.let(::add)
        variant.attributes.frameRate?.takeIf { it > 0 }?.let { add("${it}fps") }
        if (variant.attributes.isHdr) {
            add("HDR")
        }
        variant.attributes.transportLabel?.let(::add)
        variant.attributes.sourceHint?.let(::add)
        variant.attributes.regionHint?.let(::add)
        variant.attributes.languageHint?.let(::add)
        addAll(variant.attributes.rawTags.take(2))
    }.distinct()

    return buildString {
        append(variant.originalName)
        if (metaParts.isNotEmpty()) {
            append(" • ")
            append(metaParts.joinToString(" • "))
        }
    }
}

@Composable
private fun TrackSelectionItem(
    name: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    TvClickableSurface(
        onClick = { if (enabled) onClick() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) Primary.copy(alpha = 0.2f) else Color.Transparent,
            focusedContainerColor = SurfaceHighlight
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    !enabled -> Color.White.copy(alpha = 0.38f)
                    isSelected -> Primary
                    else -> Color.White
                },
                modifier = Modifier.weight(1f)
            )
            if (isSelected) {
                Text(
                    text = stringResource(R.string.player_selected),
                    color = Primary,
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

private val resumePromptButtonShape = RoundedCornerShape(8.dp)

/**
 * One filled Brand primary. The label ink is derived from the brand fill (BrowseColors.OnPrimary): the
 * raw palette onPrimary is only 2.4:1 on classic_blue. Focus keeps the fill; the ring and scale carry it.
 */
@Composable
private fun resumePromptPrimaryColors() = ClickableSurfaceDefaults.colors(
    containerColor = AppColors.Brand,
    contentColor = BrowseColors.OnPrimary,
    focusedContainerColor = AppColors.Brand,
    focusedContentColor = BrowseColors.OnPrimary,
    pressedContainerColor = AppColors.Brand,
    pressedContentColor = BrowseColors.OnPrimary,
)

@Composable
private fun resumePromptSecondaryColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.ControlContainer,
    contentColor = AppColors.TextPrimary,
    focusedContainerColor = BrowseColors.ControlContainer,
    focusedContentColor = AppColors.TextPrimary,
    pressedContainerColor = BrowseColors.ControlContainer,
    pressedContentColor = AppColors.TextPrimary,
)

@Composable
fun PlayerResumePrompt(
    title: String,
    onStartOver: () -> Unit,
    onResume: () -> Unit
) {
    if (LocalPlayerPhoneState.current != null) {
        PlayerResumePromptPhone(title, onStartOver, onResume)
        return
    }
    val startOverFocusRequester = remember(title) { FocusRequester() }
    val resumeFocusRequester = remember(title) { FocusRequester() }

    LaunchedEffect(title) {
        resumeFocusRequester.requestFocusSafely(
            tag = "PlayerResumePrompt",
            target = "Resume button"
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 500.dp)
                .background(AppColors.CanvasElevated, RoundedCornerShape(12.dp))
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_DPAD_DOWN -> true
                        else -> false
                    }
                }
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.player_resume_title),
                style = MaterialTheme.typography.headlineMedium,
                color = AppColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.player_resume_desc, title),
                style = MaterialTheme.typography.bodyLarge,
                color = AppColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvClickableSurface(
                    onClick = onStartOver,
                    shape = ClickableSurfaceDefaults.shape(resumePromptButtonShape),
                    colors = resumePromptSecondaryColors(),
                    border = selectableFocusBorder(resumePromptButtonShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.035f),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(startOverFocusRequester)
                        .focusProperties {
                            right = resumeFocusRequester
                        }
                ) {
                    Text(
                        stringResource(R.string.player_resume_start_over),
                        modifier = Modifier
                            .padding(vertical = 12.dp)
                            .fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        color = AppColors.TextPrimary
                    )
                }

                TvClickableSurface(
                    onClick = onResume,
                    shape = ClickableSurfaceDefaults.shape(resumePromptButtonShape),
                    colors = resumePromptPrimaryColors(),
                    border = selectableFocusBorder(resumePromptButtonShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.035f),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(resumeFocusRequester)
                        .focusProperties {
                            left = startOverFocusRequester
                        }
                ) {
                    Text(
                        stringResource(R.string.player_resume),
                        modifier = Modifier
                            .padding(vertical = 12.dp)
                            .fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        color = BrowseColors.OnPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun PlayerClosePlaybackConfirmation(
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    if (LocalPlayerPhoneState.current != null) {
        PlayerClosePlaybackConfirmationPhone(onConfirm, onCancel)
        return
    }
    val confirmFocusRequester = remember { FocusRequester() }
    val cancelFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        cancelFocusRequester.requestFocusSafely(
            tag = "PlayerClosePlaybackConfirmation",
            target = "Cancel button"
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 500.dp)
                .background(SurfaceElevated, RoundedCornerShape(12.dp))
                .focusGroup()
                .onPreviewKeyEvent { event ->
                    if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP,
                        KeyEvent.KEYCODE_DPAD_DOWN -> true
                        else -> false
                    }
                }
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.player_close_playback_title),
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.player_close_playback_desc),
                style = MaterialTheme.typography.bodyLarge,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvClickableSurface(
                    onClick = onCancel,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Primary,
                        focusedContainerColor = PrimaryLight
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(cancelFocusRequester)
                        .focusProperties {
                            right = confirmFocusRequester
                        }
                ) {
                    Text(
                        stringResource(R.string.player_close_playback_cancel),
                        modifier = Modifier
                            .padding(vertical = 12.dp)
                            .fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                TvClickableSurface(
                    onClick = onConfirm,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = SurfaceElevated,
                        focusedContainerColor = SurfaceHighlight
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(confirmFocusRequester)
                        .focusProperties {
                            left = cancelFocusRequester
                        }
                ) {
                    Text(
                        stringResource(R.string.player_close_playback_confirm),
                        modifier = Modifier
                            .padding(vertical = 12.dp)
                            .fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
internal fun playerNoticeActionLabel(action: PlayerNoticeAction): String =
    when (action) {
        PlayerNoticeAction.RETRY -> stringResource(R.string.player_retry)
        PlayerNoticeAction.LAST_CHANNEL -> stringResource(R.string.player_last_channel_action)
        PlayerNoticeAction.ALTERNATE_STREAM -> stringResource(R.string.player_try_alternate_stream)
        PlayerNoticeAction.OPEN_GUIDE -> stringResource(R.string.player_open_guide_action)
        PlayerNoticeAction.ALLOW_EXACT_ALARMS -> stringResource(R.string.player_allow_exact_alarms_action)
    }

@Composable
fun NextEpisodeCountdownOverlay(
    nextEpisode: Episode,
    secondsRemaining: Int,
    totalSeconds: Int = 10,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (LocalPlayerPhoneState.current != null) {
        NextEpisodeCountdownOverlayPhone(nextEpisode, secondsRemaining, totalSeconds, onPlayNow, onCancel, modifier)
        return
    }
    val playNowFocusRequester = remember { FocusRequester() }
    val cancelFocusRequester = remember { FocusRequester() }
    val trackColor = BrowseColors.ControlContainer
    val progressColor = AppColors.Brand

    LaunchedEffect(Unit) {
        playNowFocusRequester.requestFocusSafely(
            tag = "NextEpisodeCountdown",
            target = "Play Now button"
        )
    }

    val progress = (secondsRemaining.toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)
    val animatedSweep by animateFloatAsState(
        targetValue = 360f * progress,
        animationSpec = tween(durationMillis = 900, easing = LinearEasing),
        label = "countdown_arc"
    )

    Box(
        modifier = modifier
            .widthIn(max = 360.dp)
            .background(AppColors.CanvasElevated, RoundedCornerShape(16.dp))
            .focusGroup()
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // "UP NEXT" label
            Text(
                text = stringResource(R.string.player_up_next),
                style = MaterialTheme.typography.labelMedium,
                color = AppColors.TextSecondary,
                fontWeight = FontWeight.Bold
            )

            // Episode info: arc timer + title + thumbnail
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Circular countdown arc
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(60.dp)) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = 4.dp.toPx())
                        )
                        drawArc(
                            color = progressColor,
                            startAngle = -90f,
                            sweepAngle = animatedSweep,
                            useCenter = false,
                            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                    Text(
                        text = secondsRemaining.toString(),
                        style = MaterialTheme.typography.titleLarge,
                        color = AppColors.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Title and subtitle
                Column(modifier = Modifier.weight(1f)) {
                    val episodeLabel = buildString {
                        append("S${nextEpisode.seasonNumber}E${nextEpisode.episodeNumber}")
                        if (nextEpisode.title.isNotBlank()) append(" · ${nextEpisode.title}")
                    }
                    Text(
                        text = episodeLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AppColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.player_auto_play_countdown, secondsRemaining),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.TextSecondary
                    )
                }

                // Episode thumbnail
                if (!nextEpisode.coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = nextEpisode.coverUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(80.dp)
                            .height(55.dp)
                            .clip(RoundedCornerShape(6.dp))
                    )
                }
            }

            // Action buttons
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvClickableSurface(
                    onClick = onPlayNow,
                    shape = ClickableSurfaceDefaults.shape(resumePromptButtonShape),
                    colors = resumePromptPrimaryColors(),
                    border = selectableFocusBorder(resumePromptButtonShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.035f),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(playNowFocusRequester)
                        .focusProperties { right = cancelFocusRequester }
                ) {
                    Text(
                        text = stringResource(R.string.player_auto_play_play_now),
                        color = BrowseColors.OnPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(vertical = 10.dp)
                            .fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
                TvClickableSurface(
                    onClick = onCancel,
                    shape = ClickableSurfaceDefaults.shape(resumePromptButtonShape),
                    colors = resumePromptSecondaryColors(),
                    border = selectableFocusBorder(resumePromptButtonShape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.035f),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(cancelFocusRequester)
                        .focusProperties { left = playNowFocusRequester }
                ) {
                    Text(
                        text = stringResource(R.string.player_auto_play_cancel),
                        color = AppColors.TextPrimary,
                        modifier = Modifier
                            .padding(vertical = 10.dp)
                            .fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
