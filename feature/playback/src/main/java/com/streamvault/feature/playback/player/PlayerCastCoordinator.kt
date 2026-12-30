package com.streamvault.feature.playback.player

import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.StreamInfo
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.feature.playback.cast.CastAudioBridgeSource
import com.streamvault.feature.playback.cast.CastConnectionState
import com.streamvault.feature.playback.cast.CastLoadJobHolder
import com.streamvault.feature.playback.cast.CastManager
import com.streamvault.feature.playback.cast.CastMediaRequestBuildResult
import com.streamvault.feature.playback.cast.CastMediaRequestFactory
import com.streamvault.feature.playback.cast.CastPlaybackCoordinator
import com.streamvault.feature.playback.cast.CastPlaybackEvent
import com.streamvault.feature.playback.cast.CastReceiverMedia
import com.streamvault.feature.playback.cast.CastRemotePlayback
import com.streamvault.feature.playback.cast.CastRemoteProgress
import com.streamvault.feature.playback.cast.CastStartResult
import com.streamvault.player.castbridge.CastBridgeAudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Bundles cast route lifecycle, request construction, and playback events for the player. */
class PlayerCastCoordinator @Inject constructor(
    private val castManager: CastManager,
    private val requestFactory: CastMediaRequestFactory,
    private val playbackCoordinator: CastPlaybackCoordinator
) {
    val connectionState: StateFlow<CastConnectionState> = castManager.connectionState
    val playbackEvents: Flow<CastPlaybackEvent> = playbackCoordinator.playbackEvents

    internal suspend fun startCasting(
        request: CastMediaRequest,
        bridge: CastAudioBridgeSource? = null,
        progressItem: PlaybackHistory? = null,
        itemKey: String? = null
    ): CastStartResult =
        playbackCoordinator.startCasting(request, bridge, progressItem, itemKey)

    /** See [CastManager.receiverMedia]. */
    internal fun receiverMedia(): CastReceiverMedia? = castManager.receiverMedia()

    val remotePlayback: StateFlow<CastRemotePlayback?> = castManager.remotePlayback

    internal val isConverting: Boolean get() = castManager.isConverting

    /** See [CastManager.audioTracks]. */
    internal val audioTracks: StateFlow<List<CastBridgeAudioTrack>> get() = castManager.audioTracks

    /** See [CastManager.selectAudioTrack]. */
    internal fun selectAudioTrack(trackId: String, itemKey: String?, releaseLocalPlayback: () -> Unit): Boolean =
        castManager.selectAudioTrack(trackId, itemKey, releaseLocalPlayback)

    internal fun play() = castManager.play()

    internal fun pause() = castManager.pause()

    internal fun seekTo(positionMs: Long) = castManager.seekTo(positionMs)

    internal fun seekBy(deltaMs: Long) = castManager.seekBy(deltaMs)

    internal fun seekToLiveEdge() = castManager.seekToLiveEdge()

    internal fun peekRemoteProgress(): CastRemoteProgress? = castManager.peekRemoteProgress()

    private val loadJobs = CastLoadJobHolder()

    /** Starts a cast load, cancelling any earlier one that is still running. */
    internal fun launchLoad(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Job =
        loadJobs.launch(scope, block)

    /** True while the latest cast load is still on its way to the receiver. */
    internal val isLoading: Boolean get() = loadJobs.isActive

    /** Ends what the receiver plays, without ending the cast session. */
    internal fun stopReceiverMedia() = castManager.stopMedia()

    /** Position the receiver reached for the VOD item it was given, once; null for live or unknown. */
    internal fun consumeRemoteProgress(): CastRemoteProgress? = castManager.consumeRemoteProgress()

    internal fun stopCasting() {
        loadJobs.cancel()
        castManager.stopCasting()
    }

    internal fun buildFromStreamInfo(
        streamInfo: StreamInfo,
        title: String,
        subtitle: String?,
        artworkUrl: String?,
        isLive: Boolean,
        startPositionMs: Long
    ): CastMediaRequestBuildResult = requestFactory.buildFromStreamInfo(
        streamInfo = streamInfo,
        title = title,
        subtitle = subtitle,
        artworkUrl = artworkUrl,
        isLive = isLive,
        startPositionMs = startPositionMs
    )
}
