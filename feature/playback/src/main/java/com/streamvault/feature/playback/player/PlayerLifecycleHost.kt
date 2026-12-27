package com.streamvault.feature.playback.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import com.streamvault.feature.playback.api.PlaybackPlatformHost
import com.streamvault.player.PlaybackState

/**
 * Owns player effects that coordinate the Android lifecycle and window state.
 *
 * This host intentionally contains no player rendering. Keeping lifecycle callbacks,
 * Picture-in-Picture state, cleanup, and the keep-screen-on flag together gives the
 * screen coordinator a smaller presentation responsibility without changing effect
 * keys or the existing ViewModel callbacks.
 */
@Composable
internal fun PlayerLifecycleHost(
    playbackPlatformHost: PlaybackPlatformHost?,
    playbackState: PlaybackState,
    isPlaying: Boolean,
    isInPictureInPictureMode: Boolean,
    showControls: Boolean,
    preventStandbyDuringPlayback: Boolean,
    viewModel: PlayerViewModel,
    onFinishedInExternalPlayer: () -> Unit = {}
) {
    val currentOnFinishedInExternalPlayer by rememberUpdatedState(onFinishedInExternalPlayer)
    val currentPictureInPictureMode by rememberUpdatedState(isInPictureInPictureMode)

    // Set while the small window was open and the activity has not been resumed since.
    val pictureInPictureSinceResume = remember { booleanArrayOf(false) }

    LaunchedEffect(isInPictureInPictureMode) {
        if (isInPictureInPictureMode) {
            viewModel.closeOverlays()
            if (showControls) {
                viewModel.toggleControls()
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.onAppForegrounded()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        pictureInPictureSinceResume[0] = false
        // Taken on every resume, so a position nobody waited for does not linger.
        val returned = playbackPlatformHost?.takeExternalPlaybackReturn()
        if (viewModel.wasFinishedInExternalPlayer(returned)) {
            currentOnFinishedInExternalPlayer()
        } else {
            viewModel.resumeAfterExternalPlayer(returned)
        }
    }

    // The keep-alive service follows the view model's decision to continue in the background. This
    // collects without a frame, so it also runs while the activity is stopped.
    LaunchedEffect(playbackPlatformHost, viewModel) {
        val host = playbackPlatformHost ?: return@LaunchedEffect
        launch { viewModel.backgroundPlaybackActive.collect { host.setBackgroundPlaybackActive(it) } }
        launch { host.backgroundPlaybackStopRequests.collect { viewModel.stopBackgroundPlayback() } }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        // Read the window state now: the Compose copy only refreshes on the next recomposition,
        // and a stopping activity may not draw another frame (swiping PiP away left audio on).
        val inPictureInPicture = playbackPlatformHost?.pictureInPictureMode?.value ?: currentPictureInPictureMode
        if (inPictureInPicture) {
            viewModel.closeOverlays()
        } else if (isStopAfterPictureInPicture(pictureInPictureSinceResume[0], inPictureInPicture)) {
            viewModel.onPictureInPictureDismissed()
        } else {
            viewModel.onAppBackgrounded()
        }
    }

    // Some Android versions deliver ON_STOP while the window is still in PiP and only then leave
    // PiP (dismissed window); others leave first. Pause when PiP ends while the activity is already stopped.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(playbackPlatformHost, lifecycleOwner) {
        val pipMode = playbackPlatformHost?.pictureInPictureMode ?: return@LaunchedEffect
        var wasInPictureInPicture = pipMode.value
        pipMode.collect { inPictureInPicture ->
            if (inPictureInPicture) pictureInPictureSinceResume[0] = true
            if (
                shouldPauseAfterPictureInPictureExit(
                    wasInPictureInPicture = wasInPictureInPicture,
                    inPictureInPicture = inPictureInPicture,
                    activityStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                )
            ) {
                viewModel.onPictureInPictureDismissed()
            }
            wasInPictureInPicture = inPictureInPicture
        }
    }

    DisposableEffect(playbackPlatformHost) {
        onDispose {
            playbackPlatformHost?.clearPictureInPictureState()
            playbackPlatformHost?.setBackgroundPlaybackActive(false)
            viewModel.onPlayerScreenDisposed()
        }
    }

    DisposableEffect(Unit) {
        onDispose { playbackPlatformHost?.setKeepScreenOn(false) }
    }

    LaunchedEffect(preventStandbyDuringPlayback, isPlaying, playbackState) {
        if (preventStandbyDuringPlayback) {
            // Keep screen always on while in player ג€” prevents TV OS standby nag
            playbackPlatformHost?.setKeepScreenOn(true)
        } else if (isPlaying || playbackState == PlaybackState.BUFFERING) {
            playbackPlatformHost?.setKeepScreenOn(true)
        } else {
            playbackPlatformHost?.setKeepScreenOn(false)
        }
    }
}

/** The window left PiP without being resumed and is now stopping: it was dismissed, not expanded. */
internal fun isStopAfterPictureInPicture(
    pictureInPictureSinceResume: Boolean,
    inPictureInPicture: Boolean
): Boolean = pictureInPictureSinceResume && !inPictureInPicture

/** PiP ended (window dismissed) after the activity stopped: nothing visible is playing any more. */
internal fun shouldPauseAfterPictureInPictureExit(
    wasInPictureInPicture: Boolean,
    inPictureInPicture: Boolean,
    activityStarted: Boolean
): Boolean = wasInPictureInPicture && !inPictureInPicture && !activityStarted
