package com.streamvault.feature.playback.api

import kotlinx.coroutines.flow.StateFlow

data class PlaybackPictureInPictureState(
    val enabled: Boolean,
    val isPlaying: Boolean,
    val videoWidth: Int,
    val videoHeight: Int,
    val pixelWidthHeightRatio: Float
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

    fun enterPictureInPicture(): Boolean

    fun openCastRouteChooser()

    fun setKeepScreenOn(enabled: Boolean)

    /**
     * Opens [url] in an external player app. When [chooserTitle] is non-null the Android app
     * chooser is shown with that title instead of launching the default handler directly.
     */
    fun launchExternalPlayer(url: String, chooserTitle: String?): ExternalPlayerLaunchOutcome
}
