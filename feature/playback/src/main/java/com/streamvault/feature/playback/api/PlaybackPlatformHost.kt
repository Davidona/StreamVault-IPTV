package com.streamvault.feature.playback.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

enum class PlaybackPictureInPictureAction { REWIND, PLAY, PAUSE, FORWARD, PREVIOUS, NEXT }

data class PlaybackPictureInPictureControl(
    val action: PlaybackPictureInPictureAction,
    val label: String
)

data class PlaybackPictureInPictureState(
    val enabled: Boolean,
    val isPlaying: Boolean,
    val videoWidth: Int,
    val videoHeight: Int,
    val pixelWidthHeightRatio: Float,
    val controls: List<PlaybackPictureInPictureControl> = emptyList()
)

/** Result of asking the platform to open a stream in another app. */
enum class ExternalPlayerLaunchOutcome {
    LAUNCHED,
    INVALID_URL,
    NO_HANDLER,
    FAILED
}

interface PlaybackPlatformHost {
    val pictureInPictureMode: StateFlow<Boolean>

    fun updatePictureInPictureState(state: PlaybackPictureInPictureState)

    fun clearPictureInPictureState()

    /** Receives taps on the picture-in-picture window's controls. Pass null to stop listening. */
    fun setPictureInPictureActionHandler(handler: ((PlaybackPictureInPictureAction) -> Unit)?) {}

    fun enterPictureInPicture(): Boolean

    /**
     * Receives a Stop key sent to the app's window that no focused view took. Without a handler
     * Android passes it to the media session. Pass null to stop listening.
     */
    fun setStopKeyHandler(handler: (() -> Unit)?) {}

    fun openCastRouteChooser()

    fun setKeepScreenOn(enabled: Boolean)

    /**
     * Keeps the process alive (foreground service with a notification) while audio plays with the
     * screen off or the app in the background. Pass false to release it.
     */
    fun setBackgroundPlaybackActive(active: Boolean) {}

    /** Emits when the user taps Stop on the background-playback notification. */
    val backgroundPlaybackStopRequests: Flow<Unit>
        get() = emptyFlow()

    /**
     * Opens [url] in an external player app. When [chooserTitle] is non-null the Android app
     * chooser is shown with that title instead of launching the default handler directly.
     * [headers] and [title] are passed on for players that read them. Headers can hold
     * credentials, so they must not be logged.
     *
     * With a [playback] subject the player is asked to report where the viewer stopped, and that
     * position is saved. Pass null when no position is kept for the item.
     */
    fun launchExternalPlayer(
        url: String,
        chooserTitle: String?,
        headers: Map<String, String> = emptyMap(),
        title: String? = null,
        playback: ExternalPlaybackSubject? = null
    ): ExternalPlayerLaunchOutcome

    /** The position the last external player reported, handed out once. */
    fun takeExternalPlaybackReturn(): ExternalPlaybackReturn? = null
}
