package com.streamvault.feature.playback.player.phone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.playback.R
import com.streamvault.feature.playback.api.PlaybackPictureInPictureAction
import com.streamvault.feature.playback.api.PlaybackPictureInPictureControl
import com.streamvault.feature.playback.player.PlayerViewModel
import com.streamvault.feature.playback.player.pause
import com.streamvault.feature.playback.player.play
import com.streamvault.feature.playback.player.playNextInListOrder
import com.streamvault.feature.playback.player.playPreviousInListOrder
import com.streamvault.feature.playback.player.seekBackward
import com.streamvault.feature.playback.player.seekForward

/**
 * The buttons of the picture-in-picture window: previous channel, play or pause, next channel for a live channel;
 * rewind, play or pause, forward for everything that can seek. A television has no such window and ignores them.
 */
@Composable
internal fun rememberPlayerPictureInPictureControls(
    contentType: String,
    isCatchUpPlayback: Boolean,
    isSingleStream: Boolean,
    isPlaying: Boolean,
): List<PlaybackPictureInPictureControl> {
    val live = contentType == "LIVE" && !isCatchUpPlayback
    val playLabel = stringResource(R.string.player_play)
    val pauseLabel = stringResource(R.string.player_pause)
    val backLabel = stringResource(
        if (live) R.string.player_phone_previous_channel else R.string.player_rewind_10_seconds
    )
    val forwardLabel = stringResource(
        if (live) R.string.player_phone_next_channel else R.string.player_forward_10_seconds
    )
    return remember(live, isSingleStream, isPlaying, playLabel, pauseLabel, backLabel, forwardLabel) {
        pictureInPictureActions(live, isSingleStream, isPlaying).map { action ->
            PlaybackPictureInPictureControl(
                action = action,
                label = when (action) {
                    PlaybackPictureInPictureAction.PLAY -> playLabel
                    PlaybackPictureInPictureAction.PAUSE -> pauseLabel
                    PlaybackPictureInPictureAction.PREVIOUS, PlaybackPictureInPictureAction.REWIND -> backLabel
                    PlaybackPictureInPictureAction.NEXT, PlaybackPictureInPictureAction.FORWARD -> forwardLabel
                },
            )
        }
    }
}

/** A single live stream has no other channel to step to, so it keeps only play or pause. */
internal fun pictureInPictureActions(
    live: Boolean,
    isSingleStream: Boolean,
    isPlaying: Boolean,
): List<PlaybackPictureInPictureAction> {
    val playPause = if (isPlaying) PlaybackPictureInPictureAction.PAUSE else PlaybackPictureInPictureAction.PLAY
    return when {
        !live -> listOf(PlaybackPictureInPictureAction.REWIND, playPause, PlaybackPictureInPictureAction.FORWARD)
        isSingleStream -> listOf(playPause)
        else -> listOf(PlaybackPictureInPictureAction.PREVIOUS, playPause, PlaybackPictureInPictureAction.NEXT)
    }
}

/** Runs a button of the picture-in-picture window through the same calls the on-screen controls use. */
internal fun PlayerViewModel.runPictureInPictureAction(action: PlaybackPictureInPictureAction) {
    when (action) {
        PlaybackPictureInPictureAction.REWIND -> seekBackward()
        PlaybackPictureInPictureAction.PLAY -> play()
        PlaybackPictureInPictureAction.PAUSE -> pause()
        PlaybackPictureInPictureAction.FORWARD -> seekForward()
        PlaybackPictureInPictureAction.PREVIOUS -> playPreviousInListOrder()
        PlaybackPictureInPictureAction.NEXT -> playNextInListOrder()
    }
}
