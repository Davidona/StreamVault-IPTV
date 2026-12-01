package com.streamvault.player.playback

import com.streamvault.domain.settings.PlaybackConnectionType

/**
 * True when a network callback moved playback to a different connection class. Bandwidth or signal-strength
 * updates on the same transport must not revoke the user's "continue once" quality consent.
 */
internal fun isQualityConnectionTypeChange(
    previous: PlaybackConnectionType?,
    current: PlaybackConnectionType
): Boolean = previous != current
