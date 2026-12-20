package com.streamvault.player

import com.streamvault.domain.model.Channel
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.SettingsPreferences
import com.streamvault.domain.settings.getLivePlaybackQualityPreference
import kotlinx.coroutines.flow.first

/** Gives an engine outside the full player (previews, Multiview) the same limits the player would use. */
suspend fun PlayerEngine.applyLivePlaybackQualityLimits(preferences: SettingsPreferences, channel: Channel) {
    setPlaybackQualityPreferences(preferences.playbackQualityPreferences.first())
    setScopedPlaybackQualityPreferences(
        providerDefault = channel.providerId.takeIf { it > 0L }?.let {
            preferences.getPlaybackQualityPreference(PlaybackQualityPreferenceScope.providerDefault(it)).first()
        },
        contentPreference = preferences.getLivePlaybackQualityPreference(channel).first(),
        temporarySelection = null
    )
}
