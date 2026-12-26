package com.streamvault.feature.playback.player

import com.streamvault.domain.repository.DownloadManager
import com.streamvault.player.PlaybackState
import javax.inject.Inject

/**
 * Tells the download queue when the in-app player plays, for "Pause downloads while playing"
 * (the download manager checks the setting). Playing starts the hold; a pause or a rebuffer keeps
 * it, so downloads do not restart on every stall; stopping, ending, an error, or leaving the
 * player ([release]) always lets the downloads resume.
 */
class PlayerDownloadPlaybackGate @Inject constructor(
    private val downloadManager: DownloadManager
) {
    private var holding = false

    /** [isLocalFile]: a file on the device uses no provider connection, so it holds nothing. */
    fun onPlayerState(isPlaying: Boolean, state: PlaybackState, isLocalFile: Boolean = false) {
        val next = !isLocalFile &&
            playbackHoldsDownloads(isPlaying = isPlaying, state = state, currentlyHolding = holding)
        if (next == holding) return
        holding = next
        if (next) downloadManager.onPlaybackStarted() else downloadManager.onPlaybackStopped()
    }

    fun release() {
        if (!holding) return
        holding = false
        downloadManager.onPlaybackStopped()
    }
}

internal fun playbackHoldsDownloads(isPlaying: Boolean, state: PlaybackState, currentlyHolding: Boolean): Boolean = when {
    isPlaying -> true
    state == PlaybackState.IDLE || state == PlaybackState.ENDED || state == PlaybackState.ERROR -> false
    else -> currentlyHolding
}
