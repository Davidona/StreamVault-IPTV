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
    return remember(live, isPlaying, playLabel, pauseLabel, backLabel, forwardLabel) {
        listOf(
            PlaybackPictureInPictureControl(
                action = if (live) PlaybackPictureInPictureAction.PREVIOUS else PlaybackPictureInPictureAction.REWIND,
                label = backLabel,
            ),
            if (isPlaying) {
                PlaybackPictureInPictureControl(PlaybackPictureInPictureAction.PAUSE, pauseLabel)
            } else {
                PlaybackPictureInPictureControl(PlaybackPictureInPictureAction.PLAY, playLabel)
            },
            PlaybackPictureInPictureControl(
                action = if (live) PlaybackPictureInPictureAction.NEXT else PlaybackPictureInPictureAction.FORWARD,
                label = forwardLabel,
            ),
        )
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
