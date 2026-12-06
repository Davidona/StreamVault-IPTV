package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ExternalPlaybackMode

/** A resolved stream the screen should hand to an external player app. */
internal data class ExternalPlayerLaunchRequest(
    val url: String,
    val showChooser: Boolean,
    val requestVersion: Long
)

/** Only plain http(s) streams are handed to other apps from the player. */
internal fun isExternalPlayerLaunchableUrl(url: String?): Boolean {
    val trimmed = url?.trim().orEmpty()
    return trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
}

/** Starting playback is delegated to an external app for both explicit modes. */
internal fun ExternalPlaybackMode.defersPlaybackToExternalPlayer(): Boolean =
    this != ExternalPlaybackMode.INTERNAL_PLAYER

/** ASK_EVERY_TIME shows the system app chooser; EXTERNAL_PLAYER uses the default handler. */
internal fun ExternalPlaybackMode.showsExternalPlayerChooser(): Boolean =
    this == ExternalPlaybackMode.ASK_EVERY_TIME
