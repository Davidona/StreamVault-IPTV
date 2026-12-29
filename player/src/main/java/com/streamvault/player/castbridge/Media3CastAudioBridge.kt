@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.castbridge

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.BehindLiveWindowException
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.streamvault.player.playback.PlaybackLogSanitizer
import com.streamvault.player.playback.PlaybackRetryContext
import com.streamvault.player.playback.PlayerDataSourceFactoryProvider
import com.streamvault.player.playback.PlayerMediaSourceFactory
import com.streamvault.player.playback.PlayerRetryPolicy
import com.streamvault.player.playback.PlayerTimeoutProfile
import com.streamvault.player.playback.StreamTypeResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

@Singleton
class Media3CastAudioBridge @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) : CastAudioBridge {
    override fun start(request: CastBridgeRequest): CastBridgeSession =
        Media3CastBridgeSession(context, okHttpClient, request).also { it.start() }
}

/** What the bridge does when its source stops delivering, at its end or with an error. */
internal enum class BridgeSourceEndAction { FINISH, RECONNECT, FAIL }

/**
 * A VOD that ends is complete. A live stream never is: panels close the connection cleanly, so it
 * is reopened like after an error, within the same retry budget.
 */
internal fun bridgeSourceEndAction(isLive: Boolean, isError: Boolean, retries: Int, maxRetries: Int): BridgeSourceEndAction =
    when {
        isLive && retries < maxRetries -> BridgeSourceEndAction.RECONNECT
        isLive || isError -> BridgeSourceEndAction.FAIL
        else -> BridgeSourceEndAction.FINISH
    }

/**
 * One conversion: a player with no screen and no speaker on its own thread. Its video renderer
 * passes samples through, its audio sink encodes AAC, and the pipeline cuts both into segments.
 */
private class Media3CastBridgeSession(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val request: CastBridgeRequest
) : CastBridgeSession {
    private val _state = MutableStateFlow<CastBridgeState>(CastBridgeState.Starting)
    override val state: StateFlow<CastBridgeState> = _state.asStateFlow()
    override val isLive: Boolean = request.isLive
    private val _audioTracks = MutableStateFlow<List<CastBridgeAudioTrack>>(emptyList())
    override val audioTracks: StateFlow<List<CastBridgeAudioTrack>> = _audioTracks.asStateFlow()

    private val vodDurationUs = (request.durationMs ?: 0L).coerceAtLeast(0L) * 1_000L
    private val startVodIndex: Int = if (isLive) 0 else {
        val count = vodSegmentCount(vodDurationUs.coerceAtLeast(1L), VOD_SEGMENT_DURATION_US)
        ((request.startPositionMs * 1_000L) / VOD_SEGMENT_DURATION_US).toInt().coerceIn(0, count - 1)
    }
    private val store = CastBridgeSegmentStore(
        if (isLive) CastBridgeSegmentStore.Mode.Live()
        else CastBridgeSegmentStore.Mode.Vod(vodDurationUs.coerceAtLeast(1L), VOD_SEGMENT_DURATION_US)
    )
    private val thread = HandlerThread("CastAudioBridge").apply { start() }
    private val handler = Handler(thread.looper)
    private var player: ExoPlayer? = null
    private var retries = 0
    private var released = false

    private val pipeline = CastBridgeMuxPipeline(
        store = store,
        policy = if (isLive) SegmentationPolicy.Live() else SegmentationPolicy.Vod(VOD_SEGMENT_DURATION_US, startVodIndex),
        onFailure = { reason -> handler.post { fail(reason) } },
        onSegmentStored = { handler.post { onSegmentStored() } }
    )

    private val videoOutput = object : VideoSampleOutput {
        override fun onVideoFormat(format: Format) = pipeline.onVideoFormat(format)
        override fun onVideoSample(mediaTimeUs: Long, isKeyFrame: Boolean, data: ByteArray) =
            pipeline.onVideoSample(mediaTimeUs, isKeyFrame, data)
        override fun onVideoEnded() = Unit
        override fun onVideoPositionReset() = pipeline.onPositionReset()
    }

    private val audioOutput = object : AacFrameOutput {
        override fun onAudioFormat(format: Format) = pipeline.onAudioFormat(format)
        override fun onAudioFrame(ptsUs: Long, data: ByteArray) = pipeline.onAudioFrame(ptsUs, data)
        override fun onEncoderFailure() {
            handler.post { fail(CastBridgeFailure.AUDIO_ENCODER) }
        }
    }

    fun start() {
        handler.post { createAndPrepare() }
        handler.postDelayed({
            if (_state.value == CastBridgeState.Starting) fail(CastBridgeFailure.TIMEOUT)
        }, STARTUP_TIMEOUT_MS)
        if (!isLive) {
            store.anchorVod(startVodIndex)
            store.startVodProductionAt(startVodIndex)
            store.onVodSegmentRequested = { index -> handler.post { onVodSegmentRequested(index) } }
        }
    }

    override fun read(name: String): CastBridgeResource? = store.read(name)

    override fun stop() {
        if (_state.value !is CastBridgeState.Failed) _state.value = CastBridgeState.Stopped
        store.close()
        handler.post {
            released = true
            player?.release()
            player = null
            thread.quitSafely()
        }
    }

    private fun createAndPrepare() {
        val streamInfo = request.streamInfo
        val resolvedStreamType = StreamTypeResolver.resolve(streamInfo)
        val timeoutProfile = PlayerTimeoutProfile.resolve(streamInfo, resolvedStreamType, preload = false)
        val retryPolicy = PlayerRetryPolicy(
            streamContext = PlaybackRetryContext(resolvedStreamType, timeoutProfile, streamInfo.playbackContentKind),
            playbackStarted = { _state.value == CastBridgeState.Ready }
        )
        val mediaSource = try {
            PlayerMediaSourceFactory(PlayerDataSourceFactoryProvider(context, okHttpClient))
                .create(streamInfo, resolvedStreamType, retryPolicy)
                .second
        } catch (error: Exception) {
            Log.w(TAG, "bridge source failed: ${error.javaClass.simpleName}")
            fail(CastBridgeFailure.SOURCE_ERROR)
            return
        }
        val trackSelector = CastBridgeTrackSelector(context, request.audioTrack).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguage(request.audioLanguage)
                // Most Chromecasts decode at most 1080p, and one fixed variant avoids a new init
                // segment at every adaptive switch.
                .setMaxVideoSize(MAX_VIDEO_WIDTH, MAX_VIDEO_HEIGHT)
                .setForceHighestSupportedBitrate(true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_METADATA, true)
                .build()
        }
        val exoPlayer = ExoPlayer.Builder(context, BridgeRenderersFactory())
            .setTrackSelector(trackSelector)
            .setLooper(thread.looper)
            .build()
        exoPlayer.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
        exoPlayer.addListener(PlayerListener())
        exoPlayer.setMediaSource(mediaSource)
        if (!isLive && startVodIndex > 0) exoPlayer.seekTo(startVodIndex * VOD_SEGMENT_DURATION_US / 1_000L)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        player = exoPlayer
        Log.i(
            TAG,
            "bridge start live=$isLive type=$resolvedStreamType startSegment=$startVodIndex " +
                "target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
        )
    }

    private inner class BridgeRenderersFactory : DefaultRenderersFactory(context) {
        init {
            // FFmpeg first: it decodes MP2, AC-3, E-AC-3, DTS and TrueHD, which phones usually cannot.
            setExtensionRendererMode(EXTENSION_RENDERER_MODE_PREFER)
        }

        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean
        ): AudioSink = AacEncodingAudioSink(
            encoderFactory = ::MediaCodecAacFrameEncoder,
            output = audioOutput,
            clockRate = ::clockRate
        )

        override fun buildVideoRenderers(
            context: Context,
            extensionRendererMode: Int,
            mediaCodecSelector: MediaCodecSelector,
            enableDecoderFallback: Boolean,
            eventHandler: Handler,
            eventListener: VideoRendererEventListener,
            allowedVideoJoiningTimeMs: Long,
            out: ArrayList<Renderer>
        ) {
            out.add(PassthroughVideoRenderer(videoOutput))
        }

        override fun buildTextRenderers(
            context: Context,
            output: androidx.media3.exoplayer.text.TextOutput,
            outputLooper: android.os.Looper,
            extensionRendererMode: Int,
            out: ArrayList<Renderer>
        ) = Unit

        override fun buildMetadataRenderers(
            context: Context,
            output: androidx.media3.exoplayer.metadata.MetadataOutput,
            outputLooper: android.os.Looper,
            extensionRendererMode: Int,
            out: ArrayList<Renderer>
        ) = Unit

        override fun buildCameraMotionRenderers(context: Context, extensionRendererMode: Int, out: ArrayList<Renderer>) = Unit

        override fun buildImageRenderers(out: ArrayList<Renderer>) = Unit
    }

    /** Live runs in real time. VOD runs at 2x until a minute is ready ahead of the receiver. */
    private fun clockRate(): Float {
        if (isLive) return 1f
        return if (store.vodSegmentsReadyAhead() >= VOD_SEGMENTS_AHEAD) 0f else VOD_PRODUCTION_SPEED
    }

    private inner class PlayerListener : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.groups.isEmpty()) return
            val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            _audioTracks.value = castBridgeAudioTracks(audioGroups)
            // First: a stream the receiver plays itself need not be one the phone can convert.
            if (!request.needsConversion(playingMimeType(audioGroups), playingMimeType(videoGroups))) {
                fail(CastBridgeFailure.NOT_NEEDED)
                return
            }
            when {
                videoGroups.isEmpty() || videoGroups.none { it.isSupported } -> fail(CastBridgeFailure.UNSUPPORTED_VIDEO)
                audioGroups.isEmpty() || audioGroups.none { it.isSupported } -> fail(CastBridgeFailure.NO_AUDIO)
            }
        }

        /** The selected track's type, or the first track's when the phone selected none. */
        private fun playingMimeType(groups: List<Tracks.Group>): String? {
            val group = groups.firstOrNull { it.isSelected } ?: groups.firstOrNull() ?: return null
            val index = (0 until group.length).firstOrNull { group.isTrackSelected(it) } ?: 0
            return group.getTrackFormat(index).sampleMimeType
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            Log.i(TAG, "bridge player state=$playbackState segments=${store.liveSegmentCount}")
            if (playbackState == Player.STATE_ENDED) handleEnded()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            Log.i(TAG, "bridge position discontinuity reason=$reason ${oldPosition.positionMs}->${newPosition.positionMs}")
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError(error)
        }
    }

    private fun handlePlayerError(error: PlaybackException) {
        val exoPlayer = player ?: return
        Log.w(TAG, "bridge player error code=${error.errorCodeName} retry=$retries")
        if (bridgeSourceEndAction(isLive, isError = true, retries, MAX_LIVE_RETRIES) == BridgeSourceEndAction.FAIL) {
            fail(CastBridgeFailure.SOURCE_ERROR)
            return
        }
        reconnectLive(exoPlayer, seekToDefault = error.cause is BehindLiveWindowException)
    }

    private fun handleEnded() {
        val exoPlayer = player ?: return
        when (bridgeSourceEndAction(isLive, isError = false, retries, MAX_LIVE_RETRIES)) {
            BridgeSourceEndAction.FINISH -> pipeline.onEndOfStream()
            BridgeSourceEndAction.FAIL -> fail(CastBridgeFailure.SOURCE_ERROR)
            BridgeSourceEndAction.RECONNECT -> {
                Log.i(TAG, "bridge live source ended retry=$retries")
                reconnectLive(exoPlayer, seekToDefault = true)
            }
        }
    }

    /** Prepares the source again after a delay that grows until a segment is stored. */
    private fun reconnectLive(exoPlayer: ExoPlayer, seekToDefault: Boolean) {
        retries++
        val delayMs = RETRY_BASE_DELAY_MS shl (retries - 1)
        handler.postDelayed({
            if (released) return@postDelayed
            pipeline.requestRestart(discontinuity = true)
            // prepare() does nothing on an ended player until it is stopped.
            if (exoPlayer.playbackState == Player.STATE_ENDED) exoPlayer.stop()
            if (seekToDefault) exoPlayer.seekToDefaultPosition()
            exoPlayer.prepare()
        }, delayMs)
    }

    /** Runs on the bridge thread after each stored segment. */
    private fun onSegmentStored() {
        val ready = if (isLive) store.liveSegmentCount >= LIVE_SEGMENTS_BEFORE_READY else store.hasVodSegment(startVodIndex)
        if (ready && _state.value == CastBridgeState.Starting) {
            retries = 0
            _state.value = CastBridgeState.Ready
            Log.i(TAG, "bridge ready live=$isLive")
        }
        if (ready && isLive) retries = 0
    }

    /** VOD: the receiver asked for [index]; restart production there unless it is (about to be) made. */
    private fun onVodSegmentRequested(index: Int) {
        val exoPlayer = player ?: return
        // Read before the lookup: a segment stored in between must not look like an evicted one.
        val producing = store.vodProducingIndex
        if (store.hasVodSegment(index)) return
        if (!needsVodProductionRestart(index, producing, VOD_WAIT_AHEAD_SEGMENTS)) return
        Log.i(TAG, "bridge vod-seek segment=$index producing=$producing")
        store.startVodProductionAt(index)
        pipeline.requestRestart(discontinuity = false, newPolicy = SegmentationPolicy.Vod(VOD_SEGMENT_DURATION_US, index))
        exoPlayer.seekTo(index * VOD_SEGMENT_DURATION_US / 1_000L)
        // The seek's position reset applies the restart. This follows the seek on the playback thread,
        // in case the player found nothing to reset.
        exoPlayer.createMessage { _, _ -> pipeline.applyPendingRestart() }
            .setLooper(exoPlayer.playbackLooper)
            .send()
        if (exoPlayer.playbackState == Player.STATE_ENDED || exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
    }

    private fun fail(reason: CastBridgeFailure) {
        if (_state.value is CastBridgeState.Failed || _state.value == CastBridgeState.Stopped) return
        Log.w(TAG, "bridge failed reason=$reason")
        _state.value = CastBridgeState.Failed(reason)
        store.close()
        released = true
        player?.release()
        player = null
        thread.quitSafely()
    }

    companion object {
        private const val TAG = "CastAudioBridge"
        private const val VOD_SEGMENT_DURATION_US = 6_000_000L
        private const val VOD_SEGMENTS_AHEAD = 10
        private const val VOD_WAIT_AHEAD_SEGMENTS = 3
        private const val VOD_PRODUCTION_SPEED = 2f
        private const val LIVE_SEGMENTS_BEFORE_READY = 2
        private const val STARTUP_TIMEOUT_MS = 25_000L
        private const val MAX_LIVE_RETRIES = 5
        private const val RETRY_BASE_DELAY_MS = 2_000L
        private const val MAX_VIDEO_WIDTH = 1920
        private const val MAX_VIDEO_HEIGHT = 1080
    }
}
