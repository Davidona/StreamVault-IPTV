package com.streamvault.feature.playback.player

import androidx.lifecycle.viewModelScope
import com.streamvault.domain.settings.VideoQualityIssue
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.LiveChannelObservedQuality
import com.streamvault.domain.model.VodVariantObservation
import com.streamvault.domain.model.VideoFormat
import com.streamvault.domain.settings.VodTrackPreference
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferenceScope
import com.streamvault.domain.settings.QualityLimitOverride
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.feature.playback.cast.CastPlaybackReportMode
import com.streamvault.feature.playback.cast.castAudioMenuTracks
import com.streamvault.player.AUDIO_VIDEO_OFFSET_MAX_MS
import com.streamvault.player.AUDIO_VIDEO_OFFSET_MIN_MS
import com.streamvault.player.PLAYER_TRACK_AUTO_ID
import com.streamvault.player.SUBTITLE_OFFSET_MAX_MS
import com.streamvault.player.SUBTITLE_OFFSET_MIN_MS
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerTrack
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.player.SoundFallback
import com.streamvault.player.castbridge.CastBridgeAudioTrack
import com.streamvault.player.SubtitleTrackSource
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

fun PlayerViewModel.selectAudioTrack(trackId: String) {
    // During a converted cast the menu lists the conversion's tracks, and the phone's player is stopped.
    if (castingFromThisPlayer && playerCastCoordinator.audioTracks.value.isNotEmpty()) {
        selectCastAudioTrack(trackId)
        return
    }
    val selectedTrack = playerEngine.availableAudioTracks.value.firstOrNull { it.id == trackId }
    playerEngine.selectAudioTrack(trackId)
    selectedTrack?.let { track ->
        persistVodTrackPreferences(
            updated = (activeVodTrackPreferences ?: VodTrackPreferences()).copy(
                audio = track.toVodTrackPreference()
            )
        )
    }
}

/** The "No sound?" choice for the selected one of [tracks]; none while the sound plays on a cast device. */
internal fun PlayerViewModel.soundFallback(tracks: List<PlayerTrack>): SoundFallback? =
    if (castControlsState.value == CastConnectionState.CONNECTED) {
        null
    } else {
        playerEngine.soundFallback(tracks.firstOrNull { it.isSelected }?.mimeType)
    }

internal fun PlayerViewModel.toggleSoundFallback(fallback: SoundFallback) {
    playerEngine.setSoundFallback(fallback.format, enabled = !fallback.isSaved)
}

/** Restarts the conversion with [trackId] and remembers it as a choice on the phone is remembered. */
private fun PlayerViewModel.selectCastAudioTrack(trackId: String) {
    val tracks = playerCastCoordinator.audioTracks.value
    val index = tracks.indexOfFirst { it.id == trackId }
    if (index < 0) return
    if (!playerCastCoordinator.selectAudioTrack(trackId, currentCastItemKey(), ::releaseLocalPlaybackForCast)) return
    // Its load is reported like the first one, and a failure brings playback back here.
    castPlaybackReportMode = CastPlaybackReportMode.SUCCESS_AND_FAILURE
    val track = tracks[index]
    persistVodTrackPreferences(
        updated = (activeVodTrackPreferences ?: VodTrackPreferences()).copy(
            audio = VodTrackPreference(
                trackId = track.formatId ?: track.id,
                language = track.language,
                label = castAudioMenu(tracks)[index].name
            )
        )
    )
}

/** [tracks] of a converted cast as the audio menu shows them. */
internal fun PlayerViewModel.castAudioMenu(tracks: List<CastBridgeAudioTrack>): List<PlayerTrack> =
    castAudioMenuTracks(tracks, Locale.getDefault()) { number ->
        appContext.getString(com.streamvault.player.R.string.player_track_audio_numbered, number)
    }

fun PlayerViewModel.selectSubtitleTrack(trackId: String?) {
    // Capture the track before changing the engine selection. Some engines emit a
    // new track list synchronously, which can make a valid selection look unavailable.
    val selectedTrack = trackId?.let { id ->
        playerEngine.availableSubtitleTracks.value.firstOrNull { it.id == id }
    }
    playerEngine.selectSubtitleTrack(trackId)

    val current = activeVodTrackPreferences ?: VodTrackPreferences()
    val previousDownloadId = current.subtitle?.externalSubtitleDownloadId
    val rememberedDownloadId = previousDownloadId
        ?.takeIf { selectedTrack?.subtitleSource == SubtitleTrackSource.ONLINE }
    val subtitlePreference = when {
        trackId == null -> VodTrackPreference(disabled = true)
        selectedTrack != null -> selectedTrack.toVodTrackPreference().copy(
            externalSubtitleDownloadId = rememberedDownloadId
        )
        else -> VodTrackPreference(
            trackId = trackId,
            externalSubtitleDownloadId = rememberedDownloadId
        )
    }
    persistVodTrackPreferences(
        updated = current.copy(
            subtitle = subtitlePreference
        )
    )
    if (previousDownloadId != null && rememberedDownloadId == null) {
        viewModelScope.launch {
            try {
                downloadExternalSubtitleUseCase.deleteCachedSubtitle(previousDownloadId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
    }
}

private fun com.streamvault.player.PlayerTrack.toVodTrackPreference() = VodTrackPreference(
    trackId = id,
    language = language,
    label = name
)

internal fun PlayerViewModel.persistVodTrackPreferences(
    updated: VodTrackPreferences,
    persistGlobal: Boolean = true
) {
    val scope = buildVodTrackPreferenceScope(
        contentType = currentContentType,
        providerId = currentProviderId,
        contentId = currentContentId,
        seriesId = currentSeriesId
    ) ?: return
    activeVodTrackPreferences = updated
    viewModelScope.launch {
        vodTrackPreferenceSaveMutex.withLock {
            playerPreferencesCoordinator.setVodTrackPreferences(scope, updated)
            if (persistGlobal) {
                playerPreferencesCoordinator.setGlobalVodTrackPreferences(
                    updated.copy(
                        subtitle = updated.subtitle?.copy(externalSubtitleDownloadId = null)
                    )
                )
            }
        }
    }
}

internal fun PlayerViewModel.clearRememberedOpenSubtitleForCurrentContent() {
    val current = activeVodTrackPreferences ?: return
    val downloadId = current.subtitle?.externalSubtitleDownloadId ?: return
    val updated = current.copy(subtitle = null)
    persistVodTrackPreferences(
        updated = updated,
        persistGlobal = false
    )
    playerEngine.setVodTrackPreferences(updated)
    viewModelScope.launch {
        try {
            downloadExternalSubtitleUseCase.deleteCachedSubtitle(downloadId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }
}

fun PlayerViewModel.selectVideoQuality(trackId: String): Boolean {
    if (trackId == PLAYER_TRACK_AUTO_ID && temporaryPlaybackQualityPreferenceFlow.value != null) {
        episodeSourceState.onVideoSelection()
        temporaryPlaybackQualityPreferenceFlow.value = null
        playerEngine.selectVideoTrack(PLAYER_TRACK_AUTO_ID)
        return true
    }
    val selected = playerEngine.trySelectVideoTrack(trackId)
    if (selected) episodeSourceState.onVideoSelection()
    return selected
}

/** Applies one limit row of the video quality menu. The engine follows the saved values. */
fun PlayerViewModel.applyQualityLimitAction(action: PlayerQualityLimitAction) {
    when (action) {
        is PlayerQualityLimitAction.SetHeight -> updateQualityLimit(action.target) {
            it.copy(maxVideoHeight = QualityLimitOverride.Maximum(action.height))
        }
        is PlayerQualityLimitAction.SetBitrate -> updateQualityLimit(action.target) {
            it.copy(maxVideoBitrateBps = QualityLimitOverride.Maximum(action.bitrateBps))
        }
        is PlayerQualityLimitAction.Remove -> updateQualityLimit(action.target) { ScopedPlaybackQualityPreference() }
        PlayerQualityLimitAction.LiftForContent ->
            updateQualityLimit(PlayerQualityLimitTarget.CONTENT) { NO_QUALITY_LIMIT }
    }
}

/** Removes the one limit the notice on screen names; the other value saved with it stays. */
internal fun PlayerViewModel.removeNoticedQualityLimit() {
    val notice = playerEngine.playbackQualityNotice.value ?: return
    val target = removableQualityLimitTarget(notice.source) ?: return
    updateQualityLimit(target) { current ->
        when (notice.exceeded) {
            VideoQualityIssue.EXCEEDS_HEIGHT_LIMIT -> current.copy(maxVideoHeight = QualityLimitOverride.Inherit)
            VideoQualityIssue.EXCEEDS_BITRATE_LIMIT -> current.copy(maxVideoBitrateBps = QualityLimitOverride.Inherit)
        }
    }
}

private fun PlayerViewModel.updateQualityLimit(
    target: PlayerQualityLimitTarget,
    update: (ScopedPlaybackQualityPreference) -> ScopedPlaybackQualityPreference
) {
    val empty = ScopedPlaybackQualityPreference()
    val content = when (target) {
        PlayerQualityLimitTarget.PLAYBACK -> {
            temporaryPlaybackQualityPreferenceFlow.value =
                update(temporaryPlaybackQualityPreferenceFlow.value ?: empty).takeIf { it != empty }
            playerEngine.selectVideoTrack(PLAYER_TRACK_AUTO_ID)
            return
        }
        PlayerQualityLimitTarget.CONTENT -> contentQualityScope.value ?: return
        PlayerQualityLimitTarget.PROVIDER -> ContentQualityScope(
            PlaybackQualityPreferenceScope.providerDefault(currentProviderId.takeIf { it > 0L } ?: return)
        )
    }
    fun isPlaying() = when (target) {
        PlayerQualityLimitTarget.PROVIDER -> currentProviderId == content.scope.providerId
        else -> contentQualityScope.value == content
    }
    viewModelScope.launch {
        playbackQualityPreferenceSaveMutex.withLock {
            if (!isPlaying()) return@withLock
            val current = playerPreferencesCoordinator.getPlaybackQualityPreference(content).first() ?: empty
            val updated = update(current)
            if (updated != current) {
                // Nothing left to save: the older limit shared by all versions must not come back either.
                if (updated == empty) {
                    content.sharedLiveScope?.let { playerPreferencesCoordinator.clearPlaybackQualityPreference(it) }
                }
                playerPreferencesCoordinator.setPlaybackQualityPreference(content.scope, updated)
            }
            if (isPlaying()) playerEngine.selectVideoTrack(PLAYER_TRACK_AUTO_ID)
        }
    }
}

fun PlayerViewModel.selectLiveVariant(rawChannelId: Long) {
    // A later choice replaces one that is still being resolved.
    liveStreamSwitchJob?.cancel()
    val currentChannel = currentChannelFlow.value?.sanitizedForPlayer() ?: return
    val updatedChannel = currentChannel.withSelectedVariant(rawChannelId)?.sanitizedForPlayer() ?: return
    if (updatedChannel.selectedVariantId == currentChannel.selectedVariantId) return

    // Nothing changes until the new link is known: if it fails, what plays stays as it is shown.
    val versionAtChoice = prepareRequestVersion
    liveStreamSwitchJob = viewModelScope.launch {
        val streamInfo = resolvePlaybackStreamInfo(
            logicalUrl = updatedChannel.streamUrl,
            internalContentId = updatedChannel.id,
            providerId = updatedChannel.providerId,
            contentType = ContentType.LIVE
        )
        if (prepareRequestVersion != versionAtChoice) return@launch
        if (streamInfo == null) {
            reportLiveZapResolutionFailure(updatedChannel)
            return@launch
        }
        switchToLiveVariant(updatedChannel, rawChannelId, streamInfo)
    }
}

private fun PlayerViewModel.switchToLiveVariant(updatedChannel: Channel, rawChannelId: Long, streamInfo: StreamInfo) {
    val requestVersion = beginPlaybackSession()
    playerRecoveryCoordinator.clearStreamAttempts()
    currentContentId = updatedChannel.id
    currentStreamUrl = updatedChannel.streamUrl
    currentTitle = updatedChannel.currentVariant?.originalName ?: updatedChannel.name
    playbackTitleFlow.value = currentTitle
    currentChannelFlow.value = updatedChannel
    if (currentChannelIndex in channelList.indices) {
        channelList = channelList.mapIndexed { index, existing ->
            if (index == currentChannelIndex || existing.logicalGroupId == updatedChannel.logicalGroupId) {
                updatedChannel
            } else {
                existing
            }
        }
        currentChannelFlowList.value = channelList
    }
    if (currentChannelIndex >= 0) {
        displayChannelNumberFlow.value = resolveChannelNumber(updatedChannel, currentChannelIndex)
    }
    refreshCurrentChannelRecording()
    updateChannelDiagnostics(updatedChannel)
    updateStreamClass("Variant")
    playbackSessionScope(requestVersion)?.launch {
        requestEpg(
            providerId = updatedChannel.providerId,
            epgChannelId = updatedChannel.epgChannelId,
            streamId = updatedChannel.streamId,
            internalChannelId = updatedChannel.id
        )
        if (receiverHasPlayback) {
            // Another stream of the channel: the receiver switches to it.
            castInsteadOfPlaying(streamInfo, com.streamvault.core.navigation.PlaybackStartMode.START_OVER, requestVersion)
        } else {
            if (!preparePlayer(streamInfo.copy(title = streamInfo.title ?: currentTitle), requestVersion)) return@launch
            playIfForeground()
        }
        playerPreferencesCoordinator.setPreferredLiveVariant(
            providerId = updatedChannel.providerId,
            logicalGroupId = updatedChannel.logicalGroupId,
            rawChannelId = rawChannelId
        )
    }
}

/**
 * Switches to a different stream format (e.g. HLS vs MPEG-TS) for the current live channel.
 * The [formatUrl] is one of the [com.streamvault.domain.model.ChannelQualityOption.url] values
 * from the channel's [com.streamvault.domain.model.Channel.qualityOptions].
 */
fun PlayerViewModel.selectStreamFormat(formatUrl: String) {
    liveStreamSwitchJob?.cancel()
    val channel = currentChannelFlow.value?.sanitizedForPlayer() ?: return
    if (formatUrl == currentStreamUrl) return

    val versionAtChoice = prepareRequestVersion
    liveStreamSwitchJob = viewModelScope.launch {
        val streamInfo = resolvePlaybackStreamInfo(
            logicalUrl = formatUrl,
            internalContentId = channel.id,
            providerId = channel.providerId,
            contentType = ContentType.LIVE
        )
        if (prepareRequestVersion != versionAtChoice) return@launch
        if (streamInfo == null) {
            reportLiveZapResolutionFailure(channel.copy(streamUrl = formatUrl))
            return@launch
        }
        val requestVersion = beginPlaybackSession()
        playerRecoveryCoordinator.markStreamAttempt(formatUrl)
        currentStreamUrl = formatUrl
        updateStreamClass("Format")
        playbackSessionScope(requestVersion)?.launch {
            if (receiverHasPlayback) {
                // Another stream of the channel: the receiver switches to it.
                castInsteadOfPlaying(streamInfo, com.streamvault.core.navigation.PlaybackStartMode.START_OVER, requestVersion)
                return@launch
            }
            if (!preparePlayer(streamInfo.copy(title = streamInfo.title ?: currentTitle), requestVersion)) return@launch
            playIfForeground()
        }
    }
}

fun PlayerViewModel.recordLiveVariantObservation(playbackState: PlaybackState, videoFormat: VideoFormat) {
    if (currentContentType != ContentType.LIVE || playbackState != PlaybackState.READY || videoFormat.isEmpty) {
        return
    }
    val channel = currentChannelFlow.value?.sanitizedForPlayer() ?: return
    val rawChannelId = channel.selectedVariantId.takeIf { it > 0 } ?: channel.id
    if (rawChannelId <= 0L) return
    val signature = buildString {
        append(rawChannelId)
        append('|')
        append(videoFormat.width)
        append('|')
        append(videoFormat.height)
        append('|')
        append(videoFormat.bitrate)
        append('|')
        append(videoFormat.frameRate)
    }
    if (signature == lastRecordedVariantObservationSignature) return
    lastRecordedVariantObservationSignature = signature

    viewModelScope.launch {
        val existing = playerPreferencesCoordinator.liveVariantObservations.first()[rawChannelId]
        playerPreferencesCoordinator.recordLiveVariantObservation(
            rawChannelId = rawChannelId,
            observedQuality = LiveChannelObservedQuality(
                lastObservedWidth = videoFormat.width,
                lastObservedHeight = videoFormat.height,
                lastObservedBitrate = videoFormat.bitrate,
                lastObservedFrameRate = videoFormat.frameRate,
                successCount = (existing?.successCount ?: 0) + 1,
                lastSuccessfulAt = System.currentTimeMillis()
            )
        )
    }
}

fun PlayerViewModel.recordMovieVariantSuccessObservation() {
    if (currentContentType != ContentType.MOVIE) return
    val rawMovieId = currentContentId.takeIf { it > 0L } ?: return
    val signature = "success|$prepareRequestVersion|$rawMovieId"
    if (signature == lastRecordedVodVariantObservationSignature) return
    lastRecordedVodVariantObservationSignature = signature

    viewModelScope.launch {
        val existing = playerPreferencesCoordinator.vodVariantObservations.first()[rawMovieId]
        playerPreferencesCoordinator.recordVodVariantObservation(
            rawItemId = rawMovieId,
            observation = VodVariantObservation(
                successCount = (existing?.successCount ?: 0) + 1,
                failureCount = existing?.failureCount ?: 0,
                lastSuccessfulAt = System.currentTimeMillis(),
                lastFailedAt = existing?.lastFailedAt ?: 0L
            )
        )
    }
}

fun PlayerViewModel.recordMovieVariantFailureObservation(error: PlayerError) {
    if (currentContentType != ContentType.MOVIE) return
    val rawMovieId = currentContentId.takeIf { it > 0L } ?: return
    val signature = buildString {
        append("failure|")
        append(prepareRequestVersion)
        append('|')
        append(rawMovieId)
        append('|')
        append(error::class.java.simpleName)
        append('|')
        append(error.message)
    }
    if (signature == lastRecordedVodVariantObservationSignature) return
    lastRecordedVodVariantObservationSignature = signature

    viewModelScope.launch {
        val existing = playerPreferencesCoordinator.vodVariantObservations.first()[rawMovieId]
        playerPreferencesCoordinator.recordVodVariantObservation(
            rawItemId = rawMovieId,
            observation = VodVariantObservation(
                successCount = existing?.successCount ?: 0,
                failureCount = (existing?.failureCount ?: 0) + 1,
                lastSuccessfulAt = existing?.lastSuccessfulAt ?: 0L,
                lastFailedAt = System.currentTimeMillis()
            )
        )
    }
}

fun PlayerViewModel.setPlaybackSpeed(speed: Float) {
    val normalizedSpeed = speed.coerceIn(0.5f, 2f)
    playerEngine.setPlaybackSpeed(normalizedSpeed)
    if (currentContentType != ContentType.LIVE) {
        playerPreparationCoordinator.sessionPlaybackSpeed = normalizedSpeed
    }
}

fun PlayerViewModel.previewAudioVideoOffset(offsetMs: Int) {
    audioVideoOffsetPreviewMs.value = offsetMs.coerceIn(AUDIO_VIDEO_OFFSET_MIN_MS, AUDIO_VIDEO_OFFSET_MAX_MS)
}

fun PlayerViewModel.adjustAudioVideoOffset(deltaMs: Int) {
    val current = audioVideoOffsetPreviewMs.value ?: _audioVideoOffsetUiState.value.effectiveOffsetMs
    previewAudioVideoOffset(current + deltaMs)
}

fun PlayerViewModel.resetAudioVideoOffsetPreview() {
    previewAudioVideoOffset(0)
}

fun PlayerViewModel.adjustSubtitleOffset(deltaMs: Int) {
    val current = subtitleOffsetMs.value
    playerEngine.setSubtitleOffsetMs((current + deltaMs).coerceIn(SUBTITLE_OFFSET_MIN_MS, SUBTITLE_OFFSET_MAX_MS))
}

fun PlayerViewModel.resetSubtitleOffset() {
    playerEngine.setSubtitleOffsetMs(0)
}

internal fun PlayerViewModel.setSubtitleTextScale(scale: Float) {
    viewModelScope.launch { playerPreferencesCoordinator.setSubtitleTextScale(scale) }
}

internal fun PlayerViewModel.setSubtitleBackgroundOpacity(opacity: Int) {
    viewModelScope.launch { playerPreferencesCoordinator.setSubtitleBackgroundOpacity(opacity) }
}

fun PlayerViewModel.dismissAudioVideoOffsetPreview() {
    audioVideoOffsetPreviewMs.value = null
}

fun PlayerViewModel.saveAudioVideoOffsetForChannel() {
    val channelId = currentChannelFlow.value?.id?.takeIf { it > 0L } ?: return
    val offsetMs = _audioVideoOffsetUiState.value.effectiveOffsetMs
    viewModelScope.launch {
        playerPreferencesCoordinator.setAudioVideoOffsetForChannel(channelId, offsetMs)
        audioVideoOffsetPreviewMs.value = null
    }
}

fun PlayerViewModel.saveAudioVideoOffsetAsGlobal() {
    val offsetMs = _audioVideoOffsetUiState.value.effectiveOffsetMs
    val channelId = currentChannelFlow.value?.id?.takeIf { it > 0L }
    viewModelScope.launch {
        playerPreferencesCoordinator.setPlayerAudioVideoOffsetMs(offsetMs)
        if (channelId != null) {
            playerPreferencesCoordinator.clearAudioVideoOffsetForChannel(channelId)
        }
        audioVideoOffsetPreviewMs.value = null
    }
}

fun PlayerViewModel.useGlobalAudioVideoOffset() {
    val channelId = currentChannelFlow.value?.id?.takeIf { it > 0L } ?: return
    viewModelScope.launch {
        playerPreferencesCoordinator.clearAudioVideoOffsetForChannel(channelId)
        audioVideoOffsetPreviewMs.value = null
    }
}

fun PlayerViewModel.seekTo(positionMs: Long) {
    if (positionMs < transportPositionMs) cancelAutoPlay()
    webhookState.discontinuity = true
    notifyUserActivity()
    when {
        !castingFromThisPlayer -> playerEngine.seekTo(positionMs)
        // A live bar counts in the phone's rewind buffer, which means nothing to the receiver.
        transportDurationMs > 0L -> playerCastCoordinator.seekTo(positionMs)
    }
    clearSeekPreview()
}

fun PlayerViewModel.setScrubbingMode(enabled: Boolean) {
    playerEngine.setScrubbingMode(enabled)
    // The controls must not leave from under a finger that is still dragging the timeline.
    controlsHeldForScrub = enabled
    if (enabled) {
        cancelControlsAutoHide()
    } else {
        clearSeekPreview()
        refreshControlsAutoHide()
    }
}

fun PlayerViewModel.updateSeekPreview(positionMs: Long?) {
    if (positionMs == null || currentContentType == ContentType.LIVE) {
        clearSeekPreview()
        return
    }

    val previewPositionMs = positionMs.coerceAtLeast(0L)
    val previewUrl = currentResolvedPlaybackUrl.ifBlank { currentStreamUrl }
    val previewStreamInfo = currentResolvedStreamInfo
    val isLive = currentContentType == ContentType.LIVE
    val canExtractFrame = previewUrl.isNotBlank() && playerThumbnailCoordinator.supportsFrameExtraction(
        streamUrl = previewUrl,
        streamInfo = previewStreamInfo,
        isLive = isLive
    )

    _seekPreview.update { current ->
        current.copy(
            visible = true,
            positionMs = previewPositionMs,
            artworkUrl = currentArtworkUrl,
            title = currentTitle,
            isLoading = canExtractFrame,
            frameBitmap = if (canExtractFrame) current.frameBitmap else null
        )
    }

    seekPreviewJob?.cancel()
    if (!canExtractFrame) {
        return
    }

    val requestVersion = ++seekPreviewRequestVersion
    seekPreviewJob = viewModelScope.launch {
        delay(120)
        val bitmap = playerThumbnailCoordinator.loadFrame(
            streamUrl = previewUrl,
            streamInfo = previewStreamInfo,
            isLive = isLive,
            positionMs = previewPositionMs
        )
        if (requestVersion != seekPreviewRequestVersion) return@launch

        _seekPreview.update { current ->
            if (!current.visible || current.positionMs != previewPositionMs) {
                current
            } else {
                current.copy(
                    frameBitmap = bitmap,
                    artworkUrl = currentArtworkUrl,
                    title = currentTitle,
                    isLoading = false
                )
            }
        }
    }
}

internal fun PlayerViewModel.clearSeekPreview() {
    seekPreviewJob?.cancel()
    seekPreviewRequestVersion++
    _seekPreview.value = SeekPreviewState()
}
