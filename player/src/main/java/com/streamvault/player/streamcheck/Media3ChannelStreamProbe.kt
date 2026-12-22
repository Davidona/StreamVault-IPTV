package com.streamvault.player.streamcheck

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.streamcheck.ChannelStreamProbe
import com.streamvault.domain.streamcheck.StreamFailure
import com.streamvault.domain.streamcheck.StreamProbeOutcome
import com.streamvault.domain.streamcheck.StreamQuality
import com.streamvault.player.playback.PlaybackErrorCategory
import com.streamvault.player.playback.PlayerDataSourceFactoryProvider
import com.streamvault.player.playback.PlayerErrorClassifier
import com.streamvault.player.playback.PlayerMediaSourceFactory
import com.streamvault.player.playback.buildPlaybackPreparationPlan
import com.streamvault.player.playback.shouldRetryUnrecognizedSourceAsHls
import com.streamvault.player.stats.PlayerTransferByteCounter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Opens a channel with the same network, format and retry handling as real playback, but in a separate player with
 * no sound, no screen output and none of the app player's learning (decoder memory, heavy-channel history), so a
 * check never changes how a channel plays later.
 */
@Singleton
@OptIn(UnstableApi::class)
class Media3ChannelStreamProbe @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) : ChannelStreamProbe {
    private val preferences by lazy { context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }

    override suspend fun probe(streamInfo: StreamInfo): StreamProbeOutcome {
        // Its own thread: starting and releasing a decoder takes long enough to drop frames of the list being browsed.
        val thread = HandlerThread("stream-check").apply { start() }
        return try {
            withContext(Handler(thread.looper).asCoroutineDispatcher()) { probeOnPlayerThread(streamInfo) }
        } finally {
            thread.quitSafely()
        }
    }

    private suspend fun probeOnPlayerThread(streamInfo: StreamInfo): StreamProbeOutcome {
        if (isOffline()) return StreamProbeOutcome.Failed(StreamFailure.OFFLINE)
        // Without an identity the stream is not taken for the channel now playing or recording.
        val live = streamInfo.copy(playbackContentKind = PlaybackContentKind.LIVE, livePlaybackIdentity = null)
        val first = watch(live, mayBeHls = true)
        val result = if (first.retryAsHls) watch(live.copy(streamType = StreamType.HLS), mayBeHls = false) else first
        val outcome = result.outcome
        return if (outcome is StreamProbeOutcome.Failed && isOffline()) StreamProbeOutcome.Failed(StreamFailure.OFFLINE) else outcome
    }

    private class Watched(val outcome: StreamProbeOutcome, val retryAsHls: Boolean = false)

    private suspend fun watch(streamInfo: StreamInfo, mayBeHls: Boolean): Watched {
        val frames = BlackFrameDetector()
        val sampler = OffscreenFrameSampler(frames::onFrame)
        var player: ExoPlayer? = null
        try {
            val surface = sampler.open()
            val bytes = PlayerTransferByteCounter()
            val events = ProbeEvents()
            val frameRate = StreamFrameRateEstimator()
            val plan = buildPlaybackPreparationPlan(
                streamInfo = streamInfo,
                preload = false,
                playbackStarted = { frames.visibleSamples + frames.blackSamples > 0 }
            )
            val source = PlayerMediaSourceFactory(PlayerDataSourceFactoryProvider(context, okHttpClient, bytes))
                .create(streamInfo, plan.resolvedStreamType, plan.retryPolicy)
                .second
            val opened = buildPlayer().also { player = it }
            opened.addListener(events)
            opened.addAnalyticsListener(events)
            opened.setVideoFrameMetadataListener { presentationTimeUs, _, _, _ -> frameRate.onFrame(presentationTimeUs) }
            opened.setVideoSurface(surface)
            opened.setMediaSource(source)
            opened.playWhenReady = true
            opened.prepare()

            val startedAt = SystemClock.elapsedRealtime()
            var visibleSinceMs: Long? = null
            while (true) {
                delay(POLL_MS)
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                events.bitrate.onBuffered(bytes.totalNetworkBytes, opened.bufferedPosition)
                if (frames.visibleSamples > 0) {
                    if (visibleSinceMs == null) visibleSinceMs = elapsed
                    events.pictureClass?.let(::rememberFramesReadable)
                }
                val error = events.error
                val outcome = decideStreamProbe(
                    StreamProbeSnapshot(
                        elapsedMs = elapsed,
                        hasVideoTrack = events.hasVideo,
                        hasAudioTrack = events.hasAudio,
                        videoSupported = events.videoSupported,
                        quality = StreamQuality(
                            events.width, events.height, events.bitrate.bitrateBps, frameRate.framesPerSecond,
                            events.efficientCodec
                        ),
                        bitrateMediaMs = events.bitrate.measuredMs,
                        visibleSamples = frames.visibleSamples,
                        blackSamples = frames.blackSamples,
                        blackSpanMs = frames.blackSpanMs,
                        visibleSinceMs = visibleSinceMs,
                        framesDecoded = (opened.videoDecoderCounters?.renderedOutputBufferCount ?: 0) > 0,
                        // Protected video may come out blank on purpose, and a device that never returned a
                        // readable frame of this kind of video may be returning blank ones for every channel.
                        pictureTrusted = surface != null && streamInfo.drmInfo == null &&
                            events.pictureClass?.let(::framesReadable) == true,
                        error = error?.let(::failureOf),
                        pendingFailure = events.lastLoadError?.let(::failureOf),
                        failedLoads = events.failedLoads,
                        ended = opened.playbackState == Player.STATE_ENDED
                    )
                ) ?: continue
                val retryAsHls = mayBeHls && error != null && shouldRetryUnrecognizedSourceAsHls(
                    error = error,
                    resolvedStreamType = plan.resolvedStreamType,
                    declaredStreamType = streamInfo.streamType,
                    playbackStarted = false,
                    alreadyRetriedAsHls = false
                )
                // No URL or channel name: links carry credentials.
                Log.i(TAG, "result=$outcome type=${plan.resolvedStreamType} elapsedMs=$elapsed mediaMs=${events.bitrate.measuredMs}")
                return Watched(outcome, retryAsHls)
            }
        } finally {
            // Closes the provider connection, also when the check is cancelled.
            player?.release()
            sampler.close()
        }
    }

    private fun buildPlayer(): ExoPlayer {
        val trackSelector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                // The best quality the channel offers, not what an adaptive start would pick.
                .setForceHighestSupportedBitrate(true)
                .clearViewportSizeConstraints()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(BUFFER_MS, BUFFER_MS, START_BUFFER_MS, START_BUFFER_MS)
            .setTargetBufferBytes(BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        return ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .build()
    }

    private class ProbeEvents : Player.Listener, AnalyticsListener {
        val bitrate = StreamBitrateEstimator()
        var hasVideo = false
        var hasAudio = false
        var videoSupported = true
        var error: PlaybackException? = null
        var lastLoadError: IOException? = null
        var failedLoads = 0
        private var formatWidth = 0
        private var formatHeight = 0
        private var decodedWidth = 0
        private var decodedHeight = 0

        /** Codec and size range: a device can read frames of one kind of video and return blanks for another. */
        var pictureClass: String? = null
            private set
        var efficientCodec = false
            private set

        /** The decoder's own output size; the stream header is only used when nothing was decoded. */
        val width get() = if (decodedWidth > 0) decodedWidth else formatWidth
        val height get() = if (decodedHeight > 0) decodedHeight else formatHeight

        override fun onTracksChanged(tracks: Tracks) {
            hasVideo = tracks.containsType(C.TRACK_TYPE_VIDEO)
            hasAudio = tracks.containsType(C.TRACK_TYPE_AUDIO)
            videoSupported = tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, /* allowExceedsCapabilities= */ true)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width <= 0 || videoSize.height <= 0) return
            decodedWidth = videoSize.width
            decodedHeight = videoSize.height
        }

        override fun onPlayerError(error: PlaybackException) {
            this.error = error
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            pictureClass = "readable:${format.sampleMimeType}:${if (format.height > FULL_HD_LINES) "uhd" else "hd"}"
            efficientCodec = isEfficientVideoCodec(format.sampleMimeType)
            if (format.width <= 0 || format.height <= 0) return
            formatWidth = format.width
            formatHeight = format.height
        }

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData
        ) {
            lastLoadError = null
            failedLoads = 0
            val carriesVideo = mediaLoadData.trackType == C.TRACK_TYPE_DEFAULT || mediaLoadData.trackType == C.TRACK_TYPE_VIDEO
            if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA || !carriesVideo) return
            if (mediaLoadData.mediaStartTimeMs == C.TIME_UNSET || mediaLoadData.mediaEndTimeMs == C.TIME_UNSET) return
            bitrate.onSegment(loadEventInfo.bytesLoaded, mediaLoadData.mediaEndTimeMs - mediaLoadData.mediaStartTimeMs)
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean
        ) {
            if (wasCanceled) return
            lastLoadError = error
            failedLoads++
        }
    }

    private fun framesReadable(pictureClass: String): Boolean = preferences.getBoolean(pictureClass, false)

    private fun rememberFramesReadable(pictureClass: String) {
        if (!framesReadable(pictureClass)) preferences.edit { putBoolean(pictureClass, true) }
    }

    private fun isOffline(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.let { it.activeNetwork == null } ?: false

    private companion object {
        const val TAG = "StreamCheck"
        const val PREFERENCES = "stream_check"
        const val FULL_HD_LINES = 1_088
        const val POLL_MS = 250L
        const val BUFFER_MS = 20_000
        const val START_BUFFER_MS = 500
        const val BUFFER_BYTES = 24 * 1024 * 1024
    }
}

/** Codecs that need clearly less bitrate than H.264 for the same picture. Dolby Vision is carried by HEVC or AV1. */
@OptIn(UnstableApi::class)
internal fun isEfficientVideoCodec(sampleMimeType: String?): Boolean = when (sampleMimeType) {
    MimeTypes.VIDEO_H265, MimeTypes.VIDEO_AV1, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_DOLBY_VISION -> true
    else -> false
}

internal fun failureOf(error: Throwable): StreamFailure = when (PlayerErrorClassifier.classify(error)) {
    PlaybackErrorCategory.HTTP_NOT_FOUND -> StreamFailure.NOT_FOUND
    PlaybackErrorCategory.HTTP_AUTH -> StreamFailure.REFUSED
    PlaybackErrorCategory.HTTP_SERVER -> StreamFailure.SERVER_ERROR
    PlaybackErrorCategory.PROVIDER_LIMIT -> StreamFailure.PROVIDER_BUSY
    PlaybackErrorCategory.EMPTY_RESPONSE -> StreamFailure.NO_DATA
    PlaybackErrorCategory.NETWORK,
    PlaybackErrorCategory.SSL,
    PlaybackErrorCategory.LIVE_WINDOW -> StreamFailure.UNREACHABLE
    PlaybackErrorCategory.SOURCE_MALFORMED -> StreamFailure.BAD_DATA
    PlaybackErrorCategory.FORMAT_UNSUPPORTED,
    PlaybackErrorCategory.DECODER,
    PlaybackErrorCategory.DRM,
    PlaybackErrorCategory.CLEAR_TEXT_BLOCKED,
    // Not understood, so not the channel's fault.
    PlaybackErrorCategory.UNKNOWN -> StreamFailure.DEVICE_UNSUPPORTED
}
