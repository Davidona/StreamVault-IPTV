package com.streamvault.feature.playback.player

import com.streamvault.core.ui.platform.RecordingAction
import com.streamvault.core.ui.platform.RecordingConfirmGate
import com.streamvault.domain.model.RecordingStatus
import androidx.lifecycle.viewModelScope
import com.streamvault.feature.playback.R
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.ExactRecordingAlarmAccessException
import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.RecordingConflictException
import com.streamvault.domain.model.RecordingRecurrence
import com.streamvault.domain.model.RecordingRequest
import com.streamvault.domain.model.RecordingWifiRequiredException
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.usecase.ScheduleRecordingCommand
import com.streamvault.domain.usecase.ScheduleRecordingWindowCommand
import com.streamvault.feature.playback.R as PlaybackFeatureR
import com.streamvault.feature.playback.api.CastHlsSegmentFormat
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.feature.playback.api.CastSubtitleTrack
import com.streamvault.feature.playback.api.CastTrackPreferences
import com.streamvault.player.HlsSegmentContainer
import com.streamvault.player.PlaybackState
import com.streamvault.player.PlayerExternalSubtitle
import com.streamvault.player.PlayerTrack
import com.streamvault.player.SubtitleTrackSource
import com.streamvault.feature.playback.cast.CastAudioBridgeSource
import com.streamvault.feature.playback.cast.CastAudioConversion
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.cast.CastMediaRequestBuildResult
import com.streamvault.feature.playback.cast.CastMediaRequestUnsupportedReason
import com.streamvault.feature.playback.cast.CastPlaybackEvent
import com.streamvault.feature.playback.cast.CastPlaybackReportMode
import com.streamvault.feature.playback.cast.CastStartResult
import com.streamvault.feature.playback.cast.castUnsupportedAudioFormatName
import com.streamvault.feature.playback.cast.shouldConvertCastAudio
import com.streamvault.feature.playback.cast.toCastBuildFailureMessageRes
import com.streamvault.feature.playback.cast.toCastBridgeAudioTrack
import com.streamvault.feature.playback.cast.toCastPlaybackMessageRes
import com.streamvault.feature.playback.cast.toCastUnsupportedMessageRes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A converted cast keeps running when its player screen is left. A screen that opens something
 * meanwhile takes the cast over, so the item goes to the TV and the phone opens no second stream.
 */
internal fun PlayerViewModel.adoptRunningConversion() {
    // A title the viewer put on this device stays here, whatever the TV converts.
    if (castingFromThisPlayer || playsBesideCast.value || !playerCastCoordinator.isConverting) return
    castingFromThisPlayer = true
    lastCastConvertedAudio = true
}

/**
 * The one rule for whether the phone must not start its own stream: the receiver plays this
 * screen's cast, or a cast is on its way to a connected receiver. While the user is still picking
 * a receiver, the phone keeps playing.
 */
internal fun receiverOwnsPlayback(
    castingFromThisPlayer: Boolean,
    castLoadPending: Boolean,
    connectionState: CastConnectionState
): Boolean = castingFromThisPlayer || (castLoadPending && connectionState == CastConnectionState.CONNECTED)

internal val PlayerViewModel.receiverHasPlayback: Boolean
    get() = receiverOwnsPlayback(castingFromThisPlayer, castLoadPending, castConnectionState.value)

fun PlayerViewModel.castCurrentMedia(onRouteSelectionRequired: () -> Unit) =
    launchCast(onRouteSelectionRequired, switched = null)

/** Casts what is on screen, or [switched]: an item chosen while casting, which the phone never loaded. */
internal fun PlayerViewModel.launchCast(onRouteSelectionRequired: () -> Unit, switched: CastSwitchedContent?) {
    // Only the latest zap's load may run: older ones are cancelled so they cannot finish later.
    val requested = castContentIdentity()
    // Read now, while the phone still plays this item: after a zap its stats belong to the old one.
    val phonePlaysItem = switched == null && playerEngine.playbackState.value == PlaybackState.READY
    val stats = playerEngine.playerStats.value
    val playingAudioMimeType = stats.audioCodec.takeIf { phonePlaysItem }
    val playingVideoMimeType = stats.videoCodec.takeIf { phonePlaysItem }
    val unsupportedAudioFormat = castUnsupportedAudioFormatName(playingAudioMimeType)
    val vodDurationMs = if (switched != null) switched.durationMs else playerEngine.duration.value.takeIf { it > 0L }
    val audioLanguage = playerEngine.availableAudioTracks.value.firstOrNull { it.isSelected }
        ?.language?.takeIf { it.isNotBlank() }
    // Read before the conversion stops the phone's player, which forgets them.
    val phoneAudioTracks = if (switched != null) {
        emptyList()
    } else {
        playerEngine.availableAudioTracks.value.map { it.toCastBridgeAudioTrack() }
    }
    castLoadPending = true
    playerCastCoordinator.launchLoad(viewModelScope) {
        castPlaybackReportMode = CastPlaybackReportMode.NONE
        castAudioConversion = CastAudioConversion.NONE
        val result = switched?.let { switchedCastRequestResult(it) } ?: buildCastRequestResult()
        if (isCastRequestSuperseded(requested, switched)) {
            castLoadPending = false
            return@launchLoad
        }
        val request = when (result) {
            is PlayerCastRequestResult.Success -> result.request
            is PlayerCastRequestResult.Failure -> {
                castLoadPending = false
                resumeAfterReleasedCast()
                showPlayerNotice(
                    message = result.message,
                    recoveryType = PlayerRecoveryType.SOURCE
                )
                return@launchLoad
            }
        }

        val streamInfo = (result as PlayerCastRequestResult.Success).streamInfo
        val convertAudio = streamInfo != null && shouldConvertCastAudio(
            preference = playerPreferencesCoordinator.castAudioConversionPreference.first(),
            audioMimeType = playingAudioMimeType,
            videoMimeType = playingVideoMimeType,
            isLive = request.isLive,
            vodDurationMs = vodDurationMs,
            previousCastConverted = lastCastConvertedAudio
        )
        val bridgeSource = streamInfo?.takeIf { convertAudio }?.let {
            CastAudioBridgeSource(
                streamInfo = it,
                durationMs = vodDurationMs.takeIf { !request.isLive },
                audioLanguage = audioLanguage,
                liveIdentity = LivePlaybackIdentity(requested.providerId, requested.contentId)
                    .takeIf { request.isLive && requested.providerId > 0L && requested.contentId > 0L },
                audioTrack = phoneAudioTracks.firstOrNull { it.isSelected },
                phoneAudioTracks = phoneAudioTracks,
                releaseLocalPlayback = ::releaseLocalPlaybackForCast
            )
        }
        // Warn about audio the TV may not play only when the phone does not convert it.
        castUnsupportedAudioFormat = unsupportedAudioFormat.takeIf { bridgeSource == null }

        val startResult = playerCastCoordinator.startCasting(
            request,
            bridgeSource,
            castProgressItem(vodDurationMs),
            currentCastItemKey()
        )
        if (!shouldTrackCastAfterContentChange(startResult)) {
            castLoadPending = false
            // A newer choice brings its own cast; this one must not take the TV away from it.
            if (!castSwitchPending || !isCastRequestSuperseded(requested, switched)) resumeAfterReleasedCast()
        }
        if (isCastRequestSuperseded(requested, switched)) {
            // The receiver already took the old media: keep tracking the session so its load
            // events still set castingFromThisPlayer and the cast state is not lost.
            if (shouldTrackCastAfterContentChange(startResult)) {
                castPlaybackReportMode = CastPlaybackReportMode.SUCCESS_AND_FAILURE
            }
            return@launchLoad
        }
        when (startResult) {
            CastStartResult.STARTED -> {
                castPlaybackReportMode = CastPlaybackReportMode.SUCCESS_AND_FAILURE
                showPlayerNotice(
                    message = castStartedMessage(),
                    recoveryType = PlayerRecoveryType.NETWORK
                )
            }

            CastStartResult.ROUTE_SELECTION_REQUIRED -> {
                castPlaybackReportMode = CastPlaybackReportMode.SUCCESS_AND_FAILURE
                onRouteSelectionRequired()
            }

            CastStartResult.UNAVAILABLE -> {
                castPlaybackReportMode = CastPlaybackReportMode.NONE
                showPlayerNotice(
                    message = appContext.getString(PlaybackFeatureR.string.cast_unavailable),
                    recoveryType = PlayerRecoveryType.SOURCE
                )
            }

            CastStartResult.UNSUPPORTED -> {
                castPlaybackReportMode = CastPlaybackReportMode.NONE
                showPlayerNotice(
                    message = toPlayerCastUnsupportedMessage(request),
                    recoveryType = PlayerRecoveryType.SOURCE
                )
            }
        }
    }
}

/** A switched live channel's metadata can arrive during the load, so its channel id does not count. */
private fun PlayerViewModel.isCastRequestSuperseded(
    requested: CastContentIdentity,
    switched: CastSwitchedContent?
): Boolean {
    val current = castContentIdentity()
    return requested != if (switched != null) current.copy(channelId = requested.channelId) else current
}

private suspend fun PlayerViewModel.switchedCastRequestResult(switched: CastSwitchedContent): PlayerCastRequestResult {
    val isLive = isCastSwitchLive(currentContentType, switched.streamInfo.playbackContentKind)
    val channel = currentChannelFlow.value?.takeIf { isLive && it.id == currentContentId }
    // As for a first cast: the stable portal URL does not expire on the receiver.
    val streamInfo = channel?.let { playerChannelCoordinator.getStreamInfo(it, preferStableUrl = true).getOrNull() }
        ?: switched.streamInfo
    return toPlayerCastRequestResult(
        playerCastCoordinator.buildFromStreamInfo(
            streamInfo = streamInfo,
            title = currentTitle,
            subtitle = null,
            artworkUrl = currentArtworkUrl ?: channel?.logoUrl,
            isLive = isLive,
            startPositionMs = switched.startPositionMs
        ),
        streamInfo = streamInfo
    )
}

/** Stops the phone's own playback so the audio bridge is the only connection to the provider. */
internal fun PlayerViewModel.releaseLocalPlaybackForCast() {
    // Stopping resets position and duration, so save them first. A 0 would overwrite a saved position.
    if (playerEngine.currentPosition.value > 0L) queueForcedProgressFlush()
    castReleasedLocalPlayback = true
    // Converting anew ends the conversion the receiver was playing.
    if (castingFromThisPlayer) castSwitchPending = true
    playerEngine.stop()
}

/** The cast that stopped the phone's playback did not reach the TV: play here again. */
private fun PlayerViewModel.resumeAfterReleasedCast() {
    if (!shouldResumeAfterFailedCast(castReleasedLocalPlayback, castingFromThisPlayer, castSwitchPending)) return
    var remotePositionMs: Long? = null
    if (castSwitchPending) {
        // First end what the TV still plays, so the provider never sees two connections.
        remotePositionMs = playerCastCoordinator.peekRemoteProgress()
            ?.takeIf { isCurrentCastItem(it.item) }?.positionMs
        playerCastCoordinator.stopReceiverMedia()
        castSwitchPending = false
        castingFromThisPlayer = false
        lastCastConvertedAudio = false
    }
    castReleasedLocalPlayback = false
    resumeLocalPlaybackAfterCast(remotePositionMs)
}

/** True when a cast start already reached the receiver (or is waiting on a route), so it must stay tracked. */
internal fun shouldTrackCastAfterContentChange(result: CastStartResult): Boolean =
    result == CastStartResult.STARTED || result == CastStartResult.ROUTE_SELECTION_REQUIRED

/** Identifies what is being cast, to detect a zap or content switch during a suspended load. */
private fun PlayerViewModel.castContentIdentity(): CastContentIdentity = CastContentIdentity(
    contentType = currentContentType,
    contentId = currentContentId,
    channelId = currentChannelFlow.value?.id,
    streamUrl = currentStreamUrl,
    providerId = currentProviderId
)

internal data class CastContentIdentity(
    val contentType: ContentType,
    val contentId: Long,
    val channelId: Long?,
    val streamUrl: String,
    val providerId: Long
)

internal fun PlayerViewModel.observeCastPlaybackEvents() {
    viewModelScope.launch {
        playerCastCoordinator.playbackEvents.collect { event ->
            handleCastPlaybackEvent(event)
        }
    }
}

/**
 * Local playback is paused (or never started, for a zap) while a receiver plays. When the
 * session ends, from the TV or the Cast notification, resume here instead of sitting paused.
 */
internal fun PlayerViewModel.observeCastConnectionForLocalPlayback() {
    viewModelScope.launch {
        var castSessionWasActive = false
        playerCastCoordinator.connectionState.collect { state ->
            if (state == CastConnectionState.CONNECTED) {
                castSessionWasActive = true
            } else if (state == CastConnectionState.DISCONNECTED || state == CastConnectionState.UNAVAILABLE) {
                // CONNECTING (suspended or resuming) is still the same session, so it is ignored.
                // Also when the cast had only stopped the phone's playback and not reached the TV.
                val resumeHere = castSessionWasActive && (castingFromThisPlayer || castReleasedLocalPlayback)
                if (castSessionWasActive) {
                    castLoadPending = false
                    // Nothing left to ask about, or to stay beside.
                    playsBesideCast.value = false
                    playOpenedTitleHere()
                }
                // Always consume so a stale position cannot leak into a later session.
                val remoteProgress = playerCastCoordinator.consumeRemoteProgress()
                val remotePositionMs = remoteProgress?.takeIf { isCurrentCastItem(it.item) }?.positionMs
                castSessionWasActive = false
                castingFromThisPlayer = false
                lastCastConvertedAudio = false
                castReleasedLocalPlayback = false
                castSwitchPending = false
                if (resumeHere) resumeLocalPlaybackAfterCast(remotePositionMs)
            }
        }
    }
}

/**
 * Whether a cast that ended in the background must reload the item when the app returns. A paused
 * engine stays paused and playable; a screen that was left restarts its item on re-entry.
 */
internal fun shouldRestartAfterCastOnForeground(isScreenActive: Boolean, engineHasMedia: Boolean): Boolean =
    isScreenActive && !engineHasMedia

/** [remotePositionMs] is where the receiver got to with the item this player is on, if it had it. */
internal fun PlayerViewModel.resumeLocalPlaybackAfterCast(remotePositionMs: Long? = null) {
    if (currentStreamUrl.isBlank()) return
    val engineHasMedia = currentResolvedPlaybackUrl.isNotBlank() &&
        playerEngine.playbackState.value != com.streamvault.player.PlaybackState.IDLE &&
        playerEngine.playbackState.value != com.streamvault.player.PlaybackState.ERROR
    // Never start audio for a player screen that is not on screen.
    if (!isLiveUsageScreenActive || !isAppInForeground) {
        // A stopped engine has nothing for Play to resume: load the item again when the user is back.
        restartAfterCastOnForeground = shouldRestartAfterCastOnForeground(
            isScreenActive = isLiveUsageScreenActive,
            engineHasMedia = engineHasMedia
        )
        return
    }
    // This player took over a cast it never loaded here: open the title as the screen asked for it.
    val takenOver = takenOverCast?.takeIf { it.requestVersion == prepareRequestVersion }
    if (takenOver != null) {
        takenOverCast = null
        pendingProcessRestorePosition = remotePositionMs?.let { currentContentId to it }
        takenOver.open()
        return
    }
    if (engineHasMedia) {
        if (remotePositionMs != null && currentContentType != ContentType.LIVE) {
            // Progress made on the receiver: continue from it.
            playerEngine.seekTo(remotePositionMs)
        }
        playerEngine.play()
    } else {
        // Zaps made while casting only updated the receiver: start the current channel here.
        retryStream(currentStreamUrl, currentChannelFlow.value?.epgChannelId)
    }
}

private fun PlayerViewModel.handleCastPlaybackEvent(event: CastPlaybackEvent) {
    if (event is CastPlaybackEvent.MediaLoadSucceeded) {
        finishWebhookPlayback()
        webhookState.handedOff = true
        lastCastConvertedAudio = event.audioConversion == CastAudioConversion.CONVERTED
        castAudioConversion = event.audioConversion
    }
    if (event is CastPlaybackEvent.AudioConversionStopped) {
        if (castingFromThisPlayer) {
            showPlayerNotice(message = toPlayerCastPlaybackMessage(event), recoveryType = PlayerRecoveryType.NETWORK)
        }
        return
    }
    if (event is CastPlaybackEvent.ReceiverPlaybackFailed) {
        if (castingFromThisPlayer) returnToPhoneAfterReceiverFailure(event)
        return
    }
    // Every other event ends the wait for the receiver.
    castLoadPending = false
    // While a newer load is still being prepared, its own result decides.
    if (event is CastPlaybackEvent.MediaLoadFailed && !playerCastCoordinator.isLoading) resumeAfterReleasedCast()
    val reportMode = castPlaybackReportMode
    if (reportMode == CastPlaybackReportMode.NONE) return
    if (event is CastPlaybackEvent.RouteSelectionCancelled) {
        castPlaybackReportMode = CastPlaybackReportMode.NONE
        return
    }
    if (event is CastPlaybackEvent.MediaLoadSucceeded) {
        // Only casts this player requested set a report mode; another screen's cast does not.
        castingFromThisPlayer = true
        castSwitchPending = false
    }
    val isSuccess = event is CastPlaybackEvent.MediaLoadSucceeded
    if (isSuccess && reportMode == CastPlaybackReportMode.FAILURES_ONLY) {
        castPlaybackReportMode = CastPlaybackReportMode.NONE
        return
    }
    castPlaybackReportMode = CastPlaybackReportMode.NONE
    if (isSuccess) {
        playerEngine.pause()
    }
    showPlayerNotice(
        message = if (isSuccess) castStartedMessage() else toPlayerCastPlaybackMessage(event),
        recoveryType = if (isSuccess) PlayerRecoveryType.NETWORK else PlayerRecoveryType.SOURCE
    )
    castUnsupportedAudioFormat = null
}

/** The TV cannot play what the phone made for it: play on the phone again and say so. */
private fun PlayerViewModel.returnToPhoneAfterReceiverFailure(event: CastPlaybackEvent) {
    val remote = playerCastCoordinator.peekRemoteProgress()
    castingFromThisPlayer = false
    lastCastConvertedAudio = false
    castReleasedLocalPlayback = false
    castSwitchPending = false
    resumeLocalPlaybackAfterCast(remote?.takeIf { isCurrentCastItem(it.item) }?.positionMs)
    showPlayerNotice(message = toPlayerCastPlaybackMessage(event), recoveryType = PlayerRecoveryType.SOURCE)
}

/**
 * "Casting", saying when the phone converts the audio, or warning when the TV probably cannot
 * decode the audio the phone was playing.
 */
private fun PlayerViewModel.castStartedMessage(): String = when {
    castAudioConversion == CastAudioConversion.CONVERTED ->
        appContext.getString(PlaybackFeatureR.string.cast_started_audio_converted)
    castAudioConversion == CastAudioConversion.FAILED ->
        appContext.getString(PlaybackFeatureR.string.cast_audio_conversion_failed)
    else -> castUnsupportedAudioFormat?.let { format ->
        appContext.getString(PlaybackFeatureR.string.cast_audio_codec_warning, format)
    } ?: appContext.getString(PlaybackFeatureR.string.cast_started)
}

fun PlayerViewModel.stopCasting() {
    castLoadPending = false
    playerCastCoordinator.stopCasting()
    showPlayerNotice(
        message = appContext.getString(R.string.cast_disconnected),
        recoveryType = PlayerRecoveryType.NETWORK
    )
}

/**
 * Recordings always capture the live channel. During a catch-up replay [currentStreamUrl] is
 * the archive URL, so use the channel's own live URL; otherwise keep the playing (possibly
 * alternate) live URL.
 */
internal fun PlayerViewModel.liveRecordingStreamUrl(channel: com.streamvault.domain.model.Channel): String =
    selectLiveRecordingStreamUrl(
        isCatchUpPlayback = isCatchUpPlayback(),
        playingStreamUrl = currentStreamUrl,
        channelStreamUrl = channel.streamUrl
    )

internal fun selectLiveRecordingStreamUrl(
    isCatchUpPlayback: Boolean,
    playingStreamUrl: String,
    channelStreamUrl: String
): String = if (isCatchUpPlayback && channelStreamUrl.isNotBlank()) channelStreamUrl else playingStreamUrl

internal fun recordingFailureMessageRes(error: Result.Error): Int = when (error.exception) {
    is ExactRecordingAlarmAccessException -> R.string.player_recording_exact_alarm_required
    is RecordingWifiRequiredException -> R.string.player_recording_wifi_only
    else -> R.string.player_recording_failed_notice
}

/** A conflict says what is in the way, in a message the recording manager already localized. */
internal fun recordingFailureMessage(error: Result.Error, text: (Int) -> String): String =
    if (error.exception is RecordingConflictException && error.message.isNotBlank()) {
        error.message
    } else {
        text(recordingFailureMessageRes(error))
    }

fun PlayerViewModel.startManualRecording() {
    val channel = currentChannel.value
    if (currentContentType != ContentType.LIVE || channel == null || currentProviderId <= 0) {
        showPlayerNotice(message = appContext.getString(R.string.player_recording_needs_live_channel))
        return
    }
    viewModelScope.launch {
        val now = System.currentTimeMillis()
        val result = playerRecordingCoordinator.startManualRecording(
            RecordingRequest(
                providerId = currentProviderId,
                channelId = channel.id,
                channelName = channel.name,
                streamUrl = liveRecordingStreamUrl(channel),
                scheduledStartMs = now,
                scheduledEndMs = currentProgram.value?.endTime?.takeIf { it > now } ?: (now + 30 * 60_000L),
                programTitle = currentProgram.value?.title
            )
        )
        // Playback of another channel holds the only connection: offer to switch to this one and record.
        if (promptSwitchAndRecordIfBlocked(result, channel)) return@launch
        val mayStopEarly = playerRecordingCoordinator.mayExceedBackgroundTimeAllowance(result)
        showPlayerNotice(
            message = if (result is Result.Error) {
                recordingFailureMessage(result, appContext::getString)
            } else if (mayStopEarly) {
                appContext.getString(R.string.player_recording_started_time_limit_notice, channel.name)
            } else {
                appContext.getString(R.string.player_recording_started_notice, channel.name)
            },
            recoveryType = if (result is Result.Error) PlayerRecoveryType.SOURCE else PlayerRecoveryType.UNKNOWN
        )
    }
}

fun PlayerViewModel.scheduleRecording() {
    scheduleRecordingInternal(RecordingRecurrence.NONE)
}

fun PlayerViewModel.scheduleDailyRecording() {
    scheduleRecordingInternal(RecordingRecurrence.DAILY)
}

fun PlayerViewModel.scheduleWeeklyRecording() {
    scheduleRecordingInternal(RecordingRecurrence.WEEKLY)
}

/** Schedules a live recording for an explicit time window, for channels without guide data. */
fun PlayerViewModel.scheduleRecordingByTime(
    startMs: Long,
    endMs: Long,
    recurrence: RecordingRecurrence
) {
    val channel = currentChannel.value
    if (currentContentType != ContentType.LIVE || channel == null || currentProviderId <= 0) {
        showPlayerNotice(message = appContext.getString(R.string.player_recording_needs_live_channel))
        return
    }
    viewModelScope.launch {
        val result = playerRecordingCoordinator.scheduleRecordingWindow(
            ScheduleRecordingWindowCommand(
                contentType = currentContentType,
                providerId = currentProviderId,
                channel = channel,
                streamUrl = liveRecordingStreamUrl(channel),
                startMs = startMs,
                endMs = endMs,
                recurrence = recurrence,
                title = channel.name
            )
        )
        val title = (result as? Result.Success)?.data?.programTitle ?: channel.name
        val mayStopEarly = playerRecordingCoordinator.mayExceedBackgroundTimeAllowance(result)
        val inexactAlarm = result is Result.Success && !playerRecordingCoordinator.canScheduleExactAlarms()
        showPlayerNotice(
            message = if (result is Result.Error) {
                recordingFailureMessage(result, appContext::getString)
            } else if (inexactAlarm) {
                appContext.getString(R.string.player_recording_scheduled_inexact_notice, title)
            } else if (mayStopEarly) {
                appContext.getString(R.string.player_recording_scheduled_time_limit_notice, title)
            } else {
                recordingScheduledNotice(recurrence, title)
            },
            recoveryType = if (result is Result.Error) PlayerRecoveryType.SOURCE else PlayerRecoveryType.UNKNOWN,
            actions = if (inexactAlarm) listOf(PlayerNoticeAction.ALLOW_EXACT_ALARMS) else emptyList(),
            durationMs = if (inexactAlarm) maxOf(playerNoticeTimeoutMs, 10_000L) else playerNoticeTimeoutMs
        )
    }
}

private fun PlayerViewModel.scheduleRecordingInternal(recurrence: RecordingRecurrence) {
    viewModelScope.launch {
        val result = playerRecordingCoordinator.scheduleRecording(
            ScheduleRecordingCommand(
                contentType = currentContentType,
                providerId = currentProviderId,
                channel = currentChannel.value,
                streamUrl = currentChannel.value?.let(::liveRecordingStreamUrl) ?: currentStreamUrl,
                currentProgram = currentProgram.value,
                nextProgram = nextProgram.value,
                recurrence = recurrence
            )
        )
        val scheduledItem = (result as? Result.Success)?.data
        val title = scheduledItem?.programTitle ?: currentTitle
        val mayStopEarly = playerRecordingCoordinator.mayExceedBackgroundTimeAllowance(result)
        val inexactAlarm = result is Result.Success && !playerRecordingCoordinator.canScheduleExactAlarms()
        showPlayerNotice(
            message = if (result is Result.Error) {
                recordingFailureMessage(result, appContext::getString)
            } else if (inexactAlarm) {
                appContext.getString(R.string.player_recording_scheduled_inexact_notice, title)
            } else if (mayStopEarly) {
                appContext.getString(R.string.player_recording_scheduled_time_limit_notice, title)
            } else {
                recordingScheduledNotice(recurrence, title)
            },
            recoveryType = if (result is Result.Error) PlayerRecoveryType.SOURCE else PlayerRecoveryType.UNKNOWN,
            actions = if (inexactAlarm) listOf(PlayerNoticeAction.ALLOW_EXACT_ALARMS) else emptyList(),
            durationMs = if (inexactAlarm) maxOf(playerNoticeTimeoutMs, 10_000L) else playerNoticeTimeoutMs
        )
    }
}

private fun PlayerViewModel.recordingScheduledNotice(
    recurrence: RecordingRecurrence,
    title: String
): String = appContext.getString(
    when (recurrence) {
        RecordingRecurrence.NONE -> R.string.player_recording_scheduled_notice
        RecordingRecurrence.DAILY -> R.string.player_recording_scheduled_daily_notice
        RecordingRecurrence.WEEKLY -> R.string.player_recording_scheduled_weekly_notice
    },
    title
)

/** Stops the channel's running recording, or cancels its scheduled one, asking first where that loses something. */
fun PlayerViewModel.stopCurrentRecording(confirmGate: RecordingConfirmGate) {
    val recording = currentChannelRecording.value ?: return
    val running = recording.status == RecordingStatus.RECORDING
    val repeats = recording.recurringRuleId != null
    fun end(command: suspend (String) -> Result<Unit>) {
        endRecording { command(recording.id) }
    }
    confirmGate.request(
        action = if (running) RecordingAction.STOP else RecordingAction.CANCEL_SCHEDULE,
        name = recording.programTitle ?: recording.channelName,
        repeats = repeats,
        onConfirm = {
            // Stopping a scheduled run alone would leave a series without its next run.
            if (!running && repeats) end(playerRecordingCoordinator::cancelRecording)
            else end(playerRecordingCoordinator::stopRecording)
        },
        onThisTimeOnly = { end(playerRecordingCoordinator::skipOccurrence) }
    )
}

private fun PlayerViewModel.endRecording(command: suspend () -> Result<Unit>) {
    viewModelScope.launch {
        val result = command()
        showPlayerNotice(
            message = if (result is Result.Error) {
                appContext.getString(R.string.player_recording_failed_notice)
            } else {
                appContext.getString(R.string.player_recording_stopped_notice)
            }
        )
    }
}

internal suspend fun PlayerViewModel.buildCastRequest(): CastMediaRequest? {
    return (buildCastRequestResult() as? PlayerCastRequestResult.Success)?.request
}

internal suspend fun PlayerViewModel.buildCastRequestResult(): PlayerCastRequestResult {
    return when (currentContentType) {
        ContentType.LIVE -> {
            val channel = currentChannel.value
                ?: return PlayerCastRequestResult.Failure(
                    toPlayerCastMessage(CastMediaRequestUnsupportedReason.STREAM_UNAVAILABLE)
                )
            // Use preferStableUrl = true for Cast: the credential-based portal URL
            // does not expire, unlike the tokenized direct-source CDN URL.
            val streamInfo = playerChannelCoordinator.getStreamInfo(channel, preferStableUrl = true)
                .getOrNull()
                ?: return PlayerCastRequestResult.Failure(
                    toPlayerCastMessage(CastMediaRequestUnsupportedReason.STREAM_UNAVAILABLE)
                )
            toPlayerCastRequestResult(
                playerCastCoordinator.buildFromStreamInfo(
                    streamInfo = streamInfo,
                    // The engine's media title can still be the previous channel's right after a zap.
                    title = channel.name.ifBlank { mediaTitle.value.orEmpty() },
                    subtitle = currentProgram.value?.title,
                    artworkUrl = channel.logoUrl ?: currentArtworkUrl,
                    isLive = true,
                    startPositionMs = 0L
                ),
                streamInfo = streamInfo
            )
        }

        ContentType.MOVIE,
        ContentType.VOD -> {
            val movie = playerContentResolver.getMovie(currentContentId)
            val repositoryStreamInfo = movie?.let { playerContentResolver.getMovieStreamInfo(it).getOrNull() }
            val streamInfo = selectPreferredVodCastStreamInfo(
                activeStreamInfo = currentResolvedStreamInfo.takeIf { currentContentType == ContentType.MOVIE },
                activePlaybackUrl = currentResolvedPlaybackUrl,
                fallbackStreamInfo = repositoryStreamInfo
            )
                ?: return directCastRequest()
            toPlayerCastRequestResult(
                playerCastCoordinator.buildFromStreamInfo(
                    streamInfo = streamInfo,
                    title = currentTitle.ifBlank { movie?.name.orEmpty() },
                    subtitle = movie?.genre,
                    artworkUrl = currentArtworkUrl ?: movie?.posterUrl ?: movie?.backdropUrl,
                    isLive = false,
                    startPositionMs = playerEngine.currentPosition.value
                ),
                streamInfo = streamInfo
            )
        }

        ContentType.SERIES,
        ContentType.SERIES_EPISODE -> buildSeriesCastRequestResult()
    }
}

private suspend fun PlayerViewModel.buildSeriesCastRequestResult(): PlayerCastRequestResult {
    val resolution = resolvePlaybackStreamResolution(
        logicalUrl = currentStreamUrl,
        internalContentId = currentStableEpisodeId?.takeIf { it > 0L } ?: currentContentId,
        providerId = currentProviderId,
        contentType = currentContentType,
    )
    resolution.credentialFailureMessage?.let { message ->
        return PlayerCastRequestResult.Failure(message)
    }
    resolution.resolutionFailureMessage?.let { message ->
        return PlayerCastRequestResult.Failure(message)
    }
    val streamInfo = selectPreferredVodCastStreamInfo(
        activeStreamInfo = currentResolvedStreamInfo.takeIf {
            currentContentType == ContentType.SERIES || currentContentType == ContentType.SERIES_EPISODE
        },
        activePlaybackUrl = currentResolvedPlaybackUrl,
        fallbackStreamInfo = resolution.streamInfo
    )
        ?: return PlayerCastRequestResult.Failure(
            toPlayerCastMessage(CastMediaRequestUnsupportedReason.STREAM_UNAVAILABLE)
        )
    val episode = currentEpisode.value
    val series = currentSeries.value
    val castTitle = if (series != null && episode != null) {
        appContext.getString(
            R.string.player_episode_title_format,
            series.name,
            episode.seasonNumber,
            episode.episodeNumber
        )
    } else {
        currentTitle.ifBlank { episode?.let { buildEpisodePlaybackTitle(appContext, it) }.orEmpty() }
    }
    return toPlayerCastRequestResult(
        playerCastCoordinator.buildFromStreamInfo(
            streamInfo = streamInfo,
            title = castTitle,
            subtitle = episode?.title?.takeIf { it.isNotBlank() },
            artworkUrl = currentArtworkUrl ?: episode?.coverUrl ?: series?.posterUrl ?: series?.backdropUrl,
            isLive = false,
            startPositionMs = playerEngine.currentPosition.value
        ),
        streamInfo = streamInfo
    )
}

internal fun PlayerViewModel.directCastRequest(): PlayerCastRequestResult {
    val url = currentStreamUrl.takeIf { it.isNotBlank() }
        ?: return PlayerCastRequestResult.Failure(
            toPlayerCastMessage(CastMediaRequestUnsupportedReason.EMPTY_URL)
        )
    return toPlayerCastRequestResult(
        playerCastCoordinator.buildFromStreamInfo(
            streamInfo = StreamInfo(url = url),
            title = currentTitle,
            subtitle = null,
            artworkUrl = currentArtworkUrl,
            isLive = false,
            startPositionMs = playerEngine.currentPosition.value
        ),
        streamInfo = StreamInfo(url = url)
    )
}

private fun PlayerViewModel.toPlayerCastRequestResult(
    result: CastMediaRequestBuildResult,
    streamInfo: StreamInfo? = null
): PlayerCastRequestResult = when (result) {
    is CastMediaRequestBuildResult.Success ->
        PlayerCastRequestResult.Success(withPhoneTrackState(result.request), streamInfo)
    is CastMediaRequestBuildResult.Unsupported -> PlayerCastRequestResult.Failure(toPlayerCastMessage(result.reason))
}

/** Hands the receiver what the phone plays now: its audio and subtitle choice and HLS segment type. */
private fun PlayerViewModel.withPhoneTrackState(request: CastMediaRequest): CastMediaRequest =
    applyPhoneTrackState(
        request = request,
        audioTracks = playerEngine.availableAudioTracks.value,
        subtitleTracks = playerEngine.availableSubtitleTracks.value,
        externalSubtitle = playerEngine.currentExternalSubtitle(),
        hlsSegmentContainer = playerEngine.currentHlsSegmentContainer()
    )

internal fun applyPhoneTrackState(
    request: CastMediaRequest,
    audioTracks: List<PlayerTrack>,
    subtitleTracks: List<PlayerTrack>,
    externalSubtitle: PlayerExternalSubtitle?,
    hlsSegmentContainer: HlsSegmentContainer?
): CastMediaRequest {
    val selectedAudio = audioTracks.firstOrNull { it.isSelected }
    val selectedSubtitle = subtitleTracks.firstOrNull { it.isSelected }
    // Only the added file the phone shows right now; a file the user switched away from stays behind.
    val shownExternalSubtitle = externalSubtitle
        ?.takeIf { selectedSubtitle != null && selectedSubtitle.subtitleSource == it.source }
    val subtitleLanguage = selectedSubtitle?.language?.takeIf { it.isNotBlank() }
        ?: shownExternalSubtitle?.language
    val castExternalSubtitle = shownExternalSubtitle?.let {
        CastSubtitleTrack(
            url = it.uri,
            mimeType = "",
            language = it.language,
            label = it.label,
            selected = true
        )
    }
    return request.copy(
        trackPreferences = CastTrackPreferences(
            audioLanguage = selectedAudio?.language?.takeIf { it.isNotBlank() },
            subtitlesEnabled = selectedSubtitle != null,
            subtitleLanguage = subtitleLanguage
        ),
        subtitleTracks = listOfNotNull(castExternalSubtitle) + request.subtitleTracks,
        hlsSegmentFormat = request.hlsSegmentFormat ?: when (hlsSegmentContainer) {
            HlsSegmentContainer.TS -> CastHlsSegmentFormat.TS
            HlsSegmentContainer.FMP4 -> CastHlsSegmentFormat.FMP4
            null -> null
        }
    )
}

sealed interface PlayerCastRequestResult {
    /** [streamInfo] is what the phone would play for a converted-audio cast, when known. */
    data class Success(val request: CastMediaRequest, val streamInfo: StreamInfo? = null) : PlayerCastRequestResult
    data class Failure(val message: String) : PlayerCastRequestResult
}

private fun PlayerViewModel.toPlayerCastMessage(
    reason: CastMediaRequestUnsupportedReason
): String = appContext.getString(reason.toCastBuildFailureMessageRes())

private fun PlayerViewModel.toPlayerCastUnsupportedMessage(request: CastMediaRequest): String =
    appContext.getString(request.toCastUnsupportedMessageRes())

private fun PlayerViewModel.toPlayerCastPlaybackMessage(event: CastPlaybackEvent): String =
    appContext.getString(event.toCastPlaybackMessageRes())
