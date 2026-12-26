package com.streamvault.feature.playback.cast

import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.settings.SettingsPreferences
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * The audio conversion for a movie or episode cast from outside the player. The phone never played
 * it, so its audio format is only known once the bridge has opened it.
 */
class CastVodBridgeSourceFactory @Inject constructor(
    private val preferences: SettingsPreferences
) {
    /** Null when conversion is off, or the duration it needs is unknown. */
    suspend fun create(streamInfo: StreamInfo, durationMs: Long): CastAudioBridgeSource? {
        val preference = preferences.castAudioConversionPreference.first()
        if (preference == CastAudioConversionPreference.OFF || durationMs <= 0L) return null
        return CastAudioBridgeSource(
            streamInfo = streamInfo,
            durationMs = durationMs,
            audioLanguage = null,
            needsConversion = { audioMimeType, videoMimeType ->
                shouldConvertCastAudio(
                    preference = preference,
                    audioMimeType = audioMimeType,
                    videoMimeType = videoMimeType,
                    isLive = false,
                    vodDurationMs = durationMs,
                    previousCastConverted = false
                )
            },
            // Nothing plays on the phone outside the player.
            releaseLocalPlayback = {}
        )
    }
}
