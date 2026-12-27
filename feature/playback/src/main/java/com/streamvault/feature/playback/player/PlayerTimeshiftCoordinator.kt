package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ContentType
import com.streamvault.domain.model.StreamInfo
import com.streamvault.player.PlayerEngine
import com.streamvault.player.timeshift.LiveTimeshiftState
import com.streamvault.player.timeshift.LiveTimeshiftStatus
import com.streamvault.player.timeshift.TimeshiftConfig
import javax.inject.Inject

/** The buffer was given up while the player was behind live, so playback is back at the live edge. */
internal fun isRewindLostBehindLive(previous: LiveTimeshiftState, current: LiveTimeshiftState): Boolean =
    current.bufferReleased && !previous.bufferReleased && previous.status in setOf(
        LiveTimeshiftStatus.PAUSED_BEHIND_LIVE,
        LiveTimeshiftStatus.PLAYING_BEHIND_LIVE,
        LiveTimeshiftStatus.BUFFERING
    )

/** Owns the decision to attach or detach the local live-rewind source. */
class PlayerTimeshiftCoordinator @Inject constructor(
    private val playerEngineCoordinator: PlayerEngineCoordinator
) {
    internal data class Request(
        val contentType: ContentType,
        val enabled: Boolean,
        val streamClassLabel: String,
        val config: TimeshiftConfig,
        val streamInfoOverride: StreamInfo?,
        val currentResolvedStreamInfo: StreamInfo?,
        val currentResolvedPlaybackUrl: String,
        val currentStreamUrl: String?,
        val playbackTitle: String,
        val currentTitle: String,
        val channelKey: String?
    )

    /**
     * Rewind is being switched off for the channel that is still on screen. Stopping rewind never
     * re-prepares live by itself, so a player watching behind live would otherwise be left stopped.
     */
    private fun returnToLiveIfBehind(engine: PlayerEngine) {
        if (engine.timeshiftState.value.canSeekToLive) engine.seekToLiveEdge()
    }

    internal fun startOrStop(
        request: Request,
        onUnavailable: () -> Unit,
        onPreparing: () -> Unit
    ) {
        val engine = playerEngineCoordinator.currentEngine
        if (request.contentType != ContentType.LIVE || !request.enabled) {
            if (request.contentType == ContentType.LIVE) returnToLiveIfBehind(engine)
            engine.stopLiveTimeshift()
            return
        }
        if (!shouldStartLiveTimeshiftForStreamClass(request.streamClassLabel)) {
            returnToLiveIfBehind(engine)
            engine.stopLiveTimeshift()
            return
        }

        // The saved setting arrives before a stream is ready. A capture started then runs on the main
        // engine with its own provider connection, and nothing stops it when a preview engine takes over.
        // Preparing or adopting a stream starts rewind itself.
        if (request.streamInfoOverride == null && request.currentResolvedStreamInfo == null) return

        val streamInfo = resolveTimeshiftStreamInfo(
            streamInfoOverride = request.streamInfoOverride,
            currentResolvedStreamInfo = request.currentResolvedStreamInfo,
            currentResolvedPlaybackUrl = request.currentResolvedPlaybackUrl,
            currentStreamUrl = request.currentStreamUrl,
            playbackTitle = request.playbackTitle,
            currentTitle = request.currentTitle
        ) ?: run {
            engine.stopLiveTimeshift()
            onUnavailable()
            return
        }

        onPreparing()
        engine.startLiveTimeshift(
            streamInfo = streamInfo,
            channelKey = request.channelKey ?: streamInfo.url,
            config = request.config
        )
    }
}
