package com.streamvault.feature.playback.player

import android.util.Log
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.R
import com.streamvault.player.PlayerEngine
import com.streamvault.player.PlayerError
import com.streamvault.player.PlayerErrorReason
import com.streamvault.player.playback.ResolvedStreamType
import com.streamvault.player.playback.StreamTypeResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val PROVIDER_AUTH_RETRY_GRACE_MS = 1_200L

internal data class PlayerRecoveryRequest(
    val error: PlayerError,
    val requestVersion: Long,
    val playbackUrl: String,
    val contentType: ContentType,
    val currentStreamUrl: String,
    val resolvedStreamInfo: StreamInfo?,
    val channel: Channel?,
    val isCatchUp: Boolean,
    val currentProgramHasArchive: Boolean,
    val livePlaybackReady: Boolean,
    val requestedAudioDecoderMode: DecoderMode = DecoderMode.AUTO,
    val requestedVideoDecoderMode: DecoderMode = DecoderMode.AUTO,
)

internal enum class PlaybackAuthRefreshResult {
    NOT_HANDLED,
    RETRIED,
    PLAYLIST_EXPIRED
}

internal interface PlayerRecoveryExecutionPort {
    fun onRecoveryExhausted() = Unit
    val appPackageName: String
    val playerEngine: PlayerEngine
    val recoveryState: PlayerRecoveryCoordinator

    fun isActivePlaybackSession(requestVersion: Long, playbackUrl: String): Boolean
    fun tryAlternateStream(
        channel: Channel,
        preferXtreamTsFallback: Boolean = false,
        allowXtreamTsFallback: Boolean = true,
    ): Boolean
    fun tryNextCatchUpVariant(): Boolean
    suspend fun tryFallbackToAvcMovieVariant(requestVersion: Long, playbackUrl: String): Boolean
    suspend fun tryFallbackToAvcEpisodeVariant(requestVersion: Long, playbackUrl: String): EpisodeFallbackResult =
        EpisodeFallbackResult.NotEligible
    fun handleEpisodeReplacementError(error: PlayerError): Boolean = false
    suspend fun tryRefreshPlaybackAfterAuthError(
        error: PlayerError,
        requestVersion: Long,
        playbackUrl: String,
    ): PlaybackAuthRefreshResult
    fun recordMovieVariantFailureObservation(error: PlayerError)
    fun updateDecoderModes(audioMode: DecoderMode, videoMode: DecoderMode)
    fun setLastFailureReason(message: String?)
    fun appendRecoveryAction(action: String)
    /** Resolves a message to the current UI language. */
    fun localize(message: UiMessage): String
    fun buildRecoveryActions(recoveryType: PlayerRecoveryType): List<PlayerNoticeAction>
    fun showPlayerNotice(
        message: String,
        recoveryType: PlayerRecoveryType,
        actions: List<PlayerNoticeAction> = emptyList(),
        isRetryNotice: Boolean = false,
    )
    /**
     * Live playback failed with nothing left to try: shows the error panel, which stays until the
     * viewer retries, changes channel or leaves. Replaces the timed notice.
     */
    fun showPlaybackFailure(message: String)
    fun markStreamFailure(streamUrl: String)
    suspend fun incrementChannelErrorCount(channelId: Long): Result<Unit>
    fun logRepositoryFailure(operation: String, result: Result<Unit>)
    fun fallbackToPreviousChannel(reason: String): Boolean
    fun hasLastChannel(): Boolean
}

/** Owns the playback-error decision tree and its session-scoped recovery job. */
class PlayerRecoveryExecutionCoordinator @Inject constructor() {
    private var recoveryJob: Job? = null

    internal fun cancel() {
        recoveryJob?.cancel()
        recoveryJob = null
    }

    internal fun handlePlaybackError(
        request: PlayerRecoveryRequest,
        sessionScope: CoroutineScope?,
        port: PlayerRecoveryExecutionPort,
    ): Job? {
        val error = request.error
        logInfo(
            "handle-playback-error type=${error::class.java.simpleName} contentType=${request.contentType} " +
                "hasChannel=${request.channel != null} requestVersion=${request.requestVersion} " +
                "active=${port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)}"
        )
        cancel()
        if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return null
        if (request.contentType == ContentType.SERIES_EPISODE && port.handleEpisodeReplacementError(error)) return null

        // The engine deliberately keeps deferred live stalls on the current source.
        // Calling play() here would undo that decision and reopen a provider connection.
        if (error is PlayerError.DecoderError && error.isDeferredLiveStall &&
            request.contentType == ContentType.LIVE && !request.isCatchUp &&
            request.resolvedStreamInfo?.playbackContentKind != PlaybackContentKind.CATCH_UP
        ) return null

        if (error is PlayerError.DecoderError && !port.recoveryState.retriedWithSoftwareDecoder) {
            if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return null
            if (request.contentType == ContentType.LIVE) {
                val currentLiveHlsSession = request.isLiveHlsSession()
                if (currentLiveHlsSession) {
                    val channel = request.channel
                    if (channel != null && port.tryAlternateStream(channel, allowXtreamTsFallback = false)) {
                        return null
                    }
                    logWarning(
                        "Decoder error on live HLS. Keeping hardware path to match Sparkle-like playback on ${port.appPackageName}."
                    )
                    if (!error.isDeferredLiveStall) {
                        port.setLastFailureReason(error.message)
                        showFinalFailure(
                            request = request,
                            port = port,
                            message = port.localize(resolvePlaybackErrorMessage(error)),
                            recoveryType = PlayerRecoveryType.DECODER
                        )
                    }
                    return null
                }
            }
            if (request.requestedAudioDecoderMode == DecoderMode.AUTO ||
                request.requestedVideoDecoderMode == DecoderMode.AUTO
            ) {
                val audioMode = request.requestedAudioDecoderMode.softwareRecoveryMode()
                val videoMode = request.requestedVideoDecoderMode.softwareRecoveryMode()
                port.recoveryState.retriedWithSoftwareDecoder = true
                port.recoveryState.softwareDecoderOverrideActive = true
                logWarning("Decoder error detected. Retrying with software decoder mode.")
                port.playerEngine.setDecoderModes(
                    audioMode = audioMode,
                    videoMode = videoMode
                )
                port.updateDecoderModes(
                    audioMode = audioMode,
                    videoMode = videoMode
                )
                port.setLastFailureReason(error.message)
                port.appendRecoveryAction("Switched to software decoder")
                port.playerEngine.play()
                port.showPlayerNotice(
                    message = port.localize(UiMessage.of(R.string.player_recovery_software_decoding)),
                    recoveryType = PlayerRecoveryType.DECODER,
                    actions = port.buildRecoveryActions(PlayerRecoveryType.DECODER)
                )
                return null
            }
        }

        port.recordMovieVariantFailureObservation(error)
        if (
            error is PlayerError.DecoderError &&
            port.recoveryState.retriedWithSoftwareDecoder &&
            request.contentType == ContentType.LIVE
        ) {
            if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return null
            val channel = request.channel ?: return null
            if (port.tryAlternateStream(channel)) {
                port.appendRecoveryAction("Trying alternate stream format after decoder error")
                port.showPlayerNotice(
                    message = port.localize(UiMessage.of(R.string.player_recovery_alternate_format, channel.name)),
                    recoveryType = PlayerRecoveryType.DECODER,
                    actions = port.buildRecoveryActions(PlayerRecoveryType.DECODER),
                    isRetryNotice = true
                )
                return null
            }
        }

        recoveryJob = sessionScope?.launch {
            if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return@launch
            if (error is PlayerError.DecoderError && request.contentType == ContentType.SERIES_EPISODE) {
                when (port.tryFallbackToAvcEpisodeVariant(request.requestVersion, request.playbackUrl)) {
                    EpisodeFallbackResult.Recovered, EpisodeFallbackResult.HandledFailure -> return@launch
                    EpisodeFallbackResult.NotEligible -> Unit
                }
            }
            if (
                error is PlayerError.DecoderError &&
                request.contentType == ContentType.MOVIE &&
                !port.recoveryState.retriedWithAvcMovieVariant &&
                port.tryFallbackToAvcMovieVariant(request.requestVersion, request.playbackUrl)
            ) {
                return@launch
            }
            when (port.tryRefreshPlaybackAfterAuthError(error, request.requestVersion, request.playbackUrl)) {
                PlaybackAuthRefreshResult.RETRIED -> return@launch
                PlaybackAuthRefreshResult.PLAYLIST_EXPIRED -> {
                    if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return@launch
                    port.setLastFailureReason(error.message)
                    port.onRecoveryExhausted()
                    showFinalFailure(
                        request = request,
                        port = port,
                        message = port.localize(UiMessage.of(R.string.player_recovery_m3u_playlist_expired)),
                        recoveryType = PlayerRecoveryType.SOURCE
                    )
                    return@launch
                }
                PlaybackAuthRefreshResult.NOT_HANDLED -> Unit
            }

            val recoveryType = classifyPlaybackError(error)
            val channel = request.channel
            logInfo(
                "recovery-dispatch type=$recoveryType live=${request.contentType == ContentType.LIVE} " +
                    "hasChannel=${channel != null}"
            )

            if (recoveryType == PlayerRecoveryType.DRM) {
                if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return@launch
                port.onRecoveryExhausted()
                showFinalFailure(
                    request = request,
                    port = port,
                    message = port.localize(UiMessage.of(R.string.player_recovery_drm_unavailable)),
                    recoveryType = PlayerRecoveryType.DRM
                )
                return@launch
            }

            if (request.contentType != ContentType.LIVE || channel == null) {
                if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return@launch
                port.onRecoveryExhausted()
                showFinalFailure(
                    request = request,
                    port = port,
                    message = port.localize(resolvePlaybackErrorMessage(error)),
                    recoveryType = recoveryType
                )
                return@launch
            }

            if (request.isCatchUp) {
                port.markStreamFailure(request.currentStreamUrl)
                port.setLastFailureReason(error.message)

                val switched = when (recoveryType) {
                    PlayerRecoveryType.NETWORK,
                    PlayerRecoveryType.SOURCE,
                    PlayerRecoveryType.BUFFER_TIMEOUT -> port.tryNextCatchUpVariant()
                    else -> false
                }

                if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return@launch
                if (switched) {
                    port.appendRecoveryAction("Trying alternate catch-up URL")
                    port.showPlayerNotice(
                        message = port.localize(UiMessage.of(R.string.player_recovery_alternate_replay, channel.name)),
                        recoveryType = PlayerRecoveryType.CATCH_UP,
                        actions = port.buildRecoveryActions(PlayerRecoveryType.CATCH_UP),
                        isRetryNotice = true
                    )
                    return@launch
                }

                port.showPlayerNotice(
                    message = port.localize(
                        resolveCatchUpFailureMessage(
                            channel = channel,
                            archiveRequested = true,
                            programHasArchive = request.currentProgramHasArchive
                        )
                    ),
                    recoveryType = PlayerRecoveryType.CATCH_UP,
                    actions = port.buildRecoveryActions(PlayerRecoveryType.CATCH_UP)
                )
                return@launch
            }

            port.markStreamFailure(request.currentStreamUrl)
            port.setLastFailureReason(error.message)
            port.logRepositoryFailure(
                operation = "Increment channel error count",
                result = port.incrementChannelErrorCount(channel.id)
            )

            val switched = when (recoveryType) {
                PlayerRecoveryType.NETWORK,
                PlayerRecoveryType.SOURCE,
                PlayerRecoveryType.BUFFER_TIMEOUT -> port.tryAlternateStream(
                    channel = channel,
                    preferXtreamTsFallback = recoveryType == PlayerRecoveryType.SOURCE,
                    allowXtreamTsFallback = !request.livePlaybackReady
                )
                else -> false
            }

            if (!port.isActivePlaybackSession(request.requestVersion, request.playbackUrl)) return@launch
            if (switched) {
                port.appendRecoveryAction("Trying alternate stream")
                port.showPlayerNotice(
                    message = port.localize(UiMessage.of(R.string.player_recovery_alternate_stream, channel.name)),
                    recoveryType = recoveryType,
                    actions = port.buildRecoveryActions(recoveryType),
                    isRetryNotice = true
                )
                return@launch
            }
            logWarning(
                "recovery-no-switch type=$recoveryType hasLastChannel=${port.hasLastChannel()}"
            )

            // Only revert right after a zap; once live playback was ready, show the normal error state.
            if (!request.livePlaybackReady && port.fallbackToPreviousChannel("Recovery path exhausted for ${recoveryType.name.lowercase()}")) {
                port.appendRecoveryAction("Returned to last channel")
                port.showPlayerNotice(
                    message = port.localize(UiMessage.of(R.string.player_recovery_returned_last_channel)),
                    recoveryType = recoveryType,
                    actions = port.buildRecoveryActions(recoveryType)
                )
            } else {
                port.onRecoveryExhausted()
                showFinalFailure(
                    request = request,
                    port = port,
                    message = port.localize(resolvePlaybackErrorMessage(error)),
                    recoveryType = recoveryType
                )
            }
        }
        return recoveryJob
    }

    /**
     * The last word on a failed playback. A dead live channel gets the persistent error panel;
     * everything else keeps the timed notice. So do video stalls, which the engine resolves itself
     * (it re-prepares, or stays in ERROR, see [PlayerErrorReason.VIDEO_STALL]).
     */
    private fun showFinalFailure(
        request: PlayerRecoveryRequest,
        port: PlayerRecoveryExecutionPort,
        message: String,
        recoveryType: PlayerRecoveryType,
    ) {
        val deadLiveChannel = request.contentType == ContentType.LIVE &&
            !request.isCatchUp &&
            request.error.reason != PlayerErrorReason.VIDEO_STALL
        if (deadLiveChannel) {
            port.showPlaybackFailure(message)
        } else {
            port.showPlayerNotice(
                message = message,
                recoveryType = recoveryType,
                actions = port.buildRecoveryActions(recoveryType)
            )
        }
    }

    private fun logInfo(message: String) {
        runCatching { Log.i("PlayerVM", message) }
    }

    private fun logWarning(message: String) {
        runCatching { Log.w("PlayerVM", message) }
    }
}

private fun PlayerRecoveryRequest.isLiveHlsSession(): Boolean {
    val streamInfo = resolvedStreamInfo
    if (isCatchUp || streamInfo?.playbackContentKind == PlaybackContentKind.CATCH_UP) return false

    if (streamInfo != null) {
        val resolvedType = StreamTypeResolver.resolve(streamInfo)
        if (resolvedType != ResolvedStreamType.UNKNOWN) {
            return resolvedType == ResolvedStreamType.HLS
        }
    }

    return listOfNotNull(streamInfo?.url, currentStreamUrl, playbackUrl)
        .any { url -> StreamTypeResolver.resolve(url = url, isLive = true) == ResolvedStreamType.HLS }
}

private fun DecoderMode.softwareRecoveryMode(): DecoderMode =
    if (this == DecoderMode.AUTO) DecoderMode.SOFTWARE else this
