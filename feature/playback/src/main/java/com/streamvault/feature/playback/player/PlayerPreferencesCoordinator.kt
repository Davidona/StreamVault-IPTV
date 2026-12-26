package com.streamvault.feature.playback.player

import com.streamvault.domain.settings.getPlaybackQualityPreference
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.LiveChannelObservedQuality
import com.streamvault.domain.model.PlayerBackButtonVisibility
import com.streamvault.domain.model.VodVariantObservation
import com.streamvault.domain.settings.PlayerPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.VodTrackPreferenceScope
import com.streamvault.domain.settings.VodTrackPreferences
import javax.inject.Inject

/**
 * Player-facing preferences boundary.
 *
 * The player should depend on the preferences it needs, not on the full
 * application preferences store. Keeping this adapter in the feature also
 * gives preference reads and writes one seam for future migration to a
 * player-specific settings source.
 */
class PlayerPreferencesCoordinator @Inject constructor(
    private val preferencesRepository: PlayerPreferences,
) {
    internal val appLanguage get() = preferencesRepository.appLanguage
    internal val appTimeFormat get() = preferencesRepository.appTimeFormat
    internal val autoPlayNextEpisode get() = preferencesRepository.autoPlayNextEpisode
    internal val defaultIdleStandbyTimerMinutes get() = preferencesRepository.defaultIdleStandbyTimerMinutes
    internal val defaultStopPlaybackTimerMinutes get() = preferencesRepository.defaultStopPlaybackTimerMinutes
    internal val liveChannelNumberingMode get() = preferencesRepository.liveChannelNumberingMode
    internal val liveVariantObservations get() = preferencesRepository.liveVariantObservations
    internal val parentalControlLevel get() = preferencesRepository.parentalControlLevel
    internal val hasParentalPin get() = preferencesRepository.hasParentalPin
    internal suspend fun verifyParentalPin(pin: String): Boolean = preferencesRepository.verifyParentalPin(pin)
    internal fun parentalPinLockoutRemainingMs(): Long = preferencesRepository.parentalPinLockoutRemainingMs()
    internal val playerAudioDecoderMode get() = preferencesRepository.playerAudioDecoderMode
    internal val playerAudioOutputPreference get() = preferencesRepository.playerAudioOutputPreference
    internal val playerForceStereoAudio get() = preferencesRepository.playerForceStereoAudio
    internal val castAudioConversionPreference get() = preferencesRepository.castAudioConversionPreference
    internal val castOpenBehavior get() = preferencesRepository.castOpenBehavior
    internal val playerAudioVideoOffsetMs get() = preferencesRepository.playerAudioVideoOffsetMs
    internal val playerAudioVideoSyncEnabled get() = preferencesRepository.playerAudioVideoSyncEnabled
    internal val playerBackButtonVisibility get() = preferencesRepository.playerBackButtonVisibility
    internal val playerConfirmClosePlayback get() = preferencesRepository.playerConfirmClosePlayback
    internal val playerCompatibilityMemoryEnabled get() = preferencesRepository.playerCompatibilityMemoryEnabled
    internal val playerControlsTimeoutSeconds get() = preferencesRepository.playerControlsTimeoutSeconds
    internal val playerDiagnosticsTimeoutSeconds get() = preferencesRepository.playerDiagnosticsTimeoutSeconds
    internal val playerEthernetMaxVideoHeight get() = preferencesRepository.playerEthernetMaxVideoHeight
    internal val playerExternalPlaybackMode get() = preferencesRepository.playerExternalPlaybackMode
    internal val playerFastRetryOnTransientFailures get() = preferencesRepository.playerFastRetryOnTransientFailures
    internal val playerLiveOverlayTimeoutSeconds get() = preferencesRepository.playerLiveOverlayTimeoutSeconds
    internal val playerLiveClockEnabled get() = preferencesRepository.playerLiveClockEnabled
    internal val playerMovieClockEnabled get() = preferencesRepository.playerMovieClockEnabled
    internal val playerSeriesClockEnabled get() = preferencesRepository.playerSeriesClockEnabled
    internal val playerLiveClockPosition get() = preferencesRepository.playerLiveClockPosition
    internal val playerLiveClockSize get() = preferencesRepository.playerLiveClockSize
    internal val playerLiveClockFont get() = preferencesRepository.playerLiveClockFont
    internal val playerLiveTranslationEnabled get() = preferencesRepository.playerLiveTranslationEnabled
    internal val playerLiveTranslationEndpoint get() = preferencesRepository.playerLiveTranslationEndpoint
    internal val playerMediaSessionEnabled get() = preferencesRepository.playerMediaSessionEnabled
    internal val playerMuted get() = preferencesRepository.playerMuted
    internal val playerNoticeTimeoutSeconds get() = preferencesRepository.playerNoticeTimeoutSeconds
    internal val playerPlaybackBufferMode get() = preferencesRepository.playerPlaybackBufferMode
    internal val playerPlaybackSpeed get() = preferencesRepository.playerPlaybackSpeed
    internal val playbackQualityPreferences get() = preferencesRepository.playbackQualityPreferences
    internal fun getPlaybackQualityPreference(scope: PlaybackQualityPreferenceScope) =
        preferencesRepository.getPlaybackQualityPreference(scope)
    internal fun getPlaybackQualityPreference(content: ContentQualityScope) =
        preferencesRepository.getPlaybackQualityPreference(content.scope, content.sharedLiveScope)
    internal val playerSubtitleBackgroundColor get() = preferencesRepository.playerSubtitleBackgroundColor
    internal val playerSubtitleTextColor get() = preferencesRepository.playerSubtitleTextColor
    internal val playerSubtitleTextScale get() = preferencesRepository.playerSubtitleTextScale
    internal val playerSurfaceMode get() = preferencesRepository.playerSurfaceMode
    internal val playerTimeshiftBackend get() = preferencesRepository.playerTimeshiftBackend
    internal val playerTimeshiftDepthMinutes get() = preferencesRepository.playerTimeshiftDepthMinutes
    internal val playerTimeshiftEnabled get() = preferencesRepository.playerTimeshiftEnabled
    internal val playerVideoDecoderMode get() = preferencesRepository.playerVideoDecoderMode
    internal val playerVodHttpProtocolMode get() = preferencesRepository.playerVodHttpProtocolMode
    internal val playerWifiMaxVideoHeight get() = preferencesRepository.playerWifiMaxVideoHeight
    internal val playerRefreshRateMatchingEnabled get() = preferencesRepository.playerRefreshRateMatchingEnabled
    internal val preventStandbyDuringPlayback get() = preferencesRepository.preventStandbyDuringPlayback
    internal val preferredAudioLanguage get() = preferencesRepository.preferredAudioLanguage
    internal val pinnedSubtitleLanguages get() = preferencesRepository.pinnedSubtitleLanguages
    internal val globalVodTrackPreferences get() = preferencesRepository.globalVodTrackPreferences
    internal val remoteShortcutPreferences get() = preferencesRepository.remoteShortcutPreferences
    internal val vodVariantObservations get() = preferencesRepository.vodVariantObservations
    internal val zapAutoRevert get() = preferencesRepository.zapAutoRevert
    internal val phoneRotateOnPlaybackStart get() = preferencesRepository.phoneRotateOnPlaybackStart
    internal val continuePlaybackInBackground get() = preferencesRepository.continuePlaybackInBackground
    internal val phonePlayerLevelGestures get() = preferencesRepository.phonePlayerLevelGestures
    internal val phoneDoubleTapSeekSeconds get() = preferencesRepository.phoneDoubleTapSeekSeconds
    internal val liveRemoteLayout get() = preferencesRepository.liveRemoteLayout

    internal fun getAspectRatioForChannel(channelId: Long) =
        preferencesRepository.getAspectRatioForChannel(channelId)

    internal fun getHiddenCategoryIds(providerId: Long, type: ContentType) =
        preferencesRepository.getHiddenCategoryIds(providerId, type)

    internal fun getLastLiveCategoryId(providerId: Long) =
        preferencesRepository.getLastLiveCategoryId(providerId)

    internal fun getVodTrackPreferences(scope: VodTrackPreferenceScope) =
        preferencesRepository.getVodTrackPreferences(scope)

    internal fun observeAudioVideoOffsetForChannel(channelId: Long) =
        preferencesRepository.observeAudioVideoOffsetForChannel(channelId)

    internal suspend fun clearAudioVideoOffsetForChannel(channelId: Long) {
        preferencesRepository.clearAudioVideoOffsetForChannel(channelId)
    }

    internal suspend fun recordLiveVariantObservation(
        rawChannelId: Long,
        observedQuality: LiveChannelObservedQuality,
    ) {
        preferencesRepository.recordLiveVariantObservation(rawChannelId, observedQuality)
    }

    internal suspend fun recordVodVariantObservation(
        rawItemId: Long,
        observation: VodVariantObservation,
    ) {
        preferencesRepository.recordVodVariantObservation(rawItemId, observation)
    }

    internal suspend fun setAspectRatioForChannel(channelId: Long, ratio: String) {
        preferencesRepository.setAspectRatioForChannel(channelId, ratio)
    }

    internal suspend fun setAudioVideoOffsetForChannel(channelId: Long, offsetMs: Int) {
        preferencesRepository.setAudioVideoOffsetForChannel(channelId, offsetMs)
    }

    internal suspend fun setPlayerAudioVideoOffsetMs(offsetMs: Int) {
        preferencesRepository.setPlayerAudioVideoOffsetMs(offsetMs)
    }

    internal suspend fun setPlayerMuted(muted: Boolean) {
        preferencesRepository.setPlayerMuted(muted)
    }

    internal suspend fun setSubtitleTextScale(scale: Float) {
        preferencesRepository.setPlayerSubtitleTextScale(scale.coerceIn(0.75f, 1.75f))
    }

    internal suspend fun setSubtitleBackgroundOpacity(opacity: Int) {
        preferencesRepository.setPlayerSubtitleBackgroundColor((opacity.coerceIn(0, 100) * 255 / 100) shl 24)
    }

    internal suspend fun setGlobalVodTrackPreferences(preferences: VodTrackPreferences) {
        preferencesRepository.setGlobalVodTrackPreferences(preferences)
    }

    internal suspend fun setPlaybackQualityPreference(
        scope: PlaybackQualityPreferenceScope,
        preference: ScopedPlaybackQualityPreference
    ) {
        preferencesRepository.setPlaybackQualityPreference(scope, preference)
    }

    internal suspend fun clearPlaybackQualityPreference(scope: PlaybackQualityPreferenceScope) {
        preferencesRepository.clearPlaybackQualityPreference(scope)
    }

    internal suspend fun setVodTrackPreferences(
        scope: VodTrackPreferenceScope,
        preferences: VodTrackPreferences,
    ) {
        preferencesRepository.setVodTrackPreferences(scope, preferences)
    }

    internal suspend fun setPreferredLiveVariant(
        providerId: Long,
        logicalGroupId: String,
        rawChannelId: Long,
    ) {
        preferencesRepository.setPreferredLiveVariant(providerId, logicalGroupId, rawChannelId)
    }
}
