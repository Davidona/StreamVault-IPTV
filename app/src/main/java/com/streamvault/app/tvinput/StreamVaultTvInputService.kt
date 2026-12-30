@file:androidx.media3.common.util.UnstableApi

package com.streamvault.app.tvinput

import android.content.Context
import android.media.PlaybackParams
import android.media.tv.TvContentRating
import android.media.tv.TvInputManager
import android.media.tv.TvInputService
import android.media.tv.TvTrackInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.ui.SubtitleView
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.smoothstreaming.SsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.streamvault.app.plugins.StreamVaultPluginManager
import com.streamvault.app.tv.TvSurfaceParentalGate
import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.BoundedExpiringCache
import com.streamvault.domain.util.runSuspendCatching
import com.streamvault.domain.model.StreamType
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.sync.AutomaticSyncActivity
import com.streamvault.player.playback.LiveStartupWatchdog
import com.streamvault.player.playback.PlaybackTransferTracker
import com.streamvault.player.playback.StartupRefreshGate
import com.streamvault.player.playback.LiveMpegTsEndRecovery
import com.streamvault.domain.repository.ChannelRepository
import com.streamvault.player.playback.applyUnsafeTlsBypass
import com.streamvault.player.playback.applyPlaybackTransportPolicy
import com.streamvault.player.playback.applyPlaybackAccessUnitDetectionPolicy
import com.streamvault.player.playback.applyPlaybackTimestampInitializationPolicy
import com.streamvault.player.playback.applyPlaybackRenditionLoadingPolicy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.OkHttpClient
import javax.inject.Inject
import java.io.IOException

/**
 * Buffering after the picture has appeared, or an audio-only channel has started, is not a new tune,
 * so the TV app must not show one.
 */
internal fun tvInputBufferingReason(
    firstVideoFrameRendered: Boolean,
    audioOnlyStarted: Boolean = false
): Int =
    if (firstVideoFrameRendered || audioOnlyStarted) {
        TvInputManager.VIDEO_UNAVAILABLE_REASON_BUFFERING
    } else {
        TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING
    }

@AndroidEntryPoint
class StreamVaultTvInputService : TvInputService() {

    @Inject
    lateinit var channelRepository: ChannelRepository

    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var parentalGate: TvSurfaceParentalGate

    @Inject
    lateinit var pluginManager: StreamVaultPluginManager

    // TV input sessions can observe many proxy/transport combinations over the service
    // lifetime. Keep only a small, expiring set of derived clients; eviction drops the cache
    // reference and never closes a client that may still be serving an active tune.
    private val playbackClients = BoundedExpiringCache<PlaybackClientKey, OkHttpClient>(
        maxEntries = 8,
        ttlMillis = 15L * 60L * 1_000L
    )

    override fun onCreateSession(inputId: String): Session = StreamVaultSession(this)

    private inner class StreamVaultSession(context: Context) : Session(context) {
        private val playbackOwner = Any()
        // The same plugin and torrent preparation the app player does before playing a channel.
        private val preparedStream = TvPreparedStream(
            resolve = { pluginManager.preparePlayerStreamInfo(it) },
            stop = { pluginManager.stopPreparedPlayback(it) }
        )
        private var tunedProviderId: Long? = null
        // A TIF session runs inside the app process: an escaped exception here would kill it
        // (and any running recording or download), so surface it as an unavailable video instead.
        private val scope = CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate +
                CoroutineExceptionHandler { _, error ->
                    Log.e(TAG, "Unhandled TV input session error (${error.javaClass.simpleName})")
                    runCatching { notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN) }
                }
        )
        private val startupWatchdog = LiveStartupWatchdog()
        private val startupTransfers = PlaybackTransferTracker()
        private val startupRefreshGate = StartupRefreshGate()
        private val endRecovery = LiveMpegTsEndRecovery()
        private val surfaceRecovery = LiveMpegTsEndRecovery()
        private val recoveryBudget = TvInputRecoveryBudget(endRecovery, surfaceRecovery)
        private var networkRetryJob: Job? = null
        private var tunedChannel: Channel? = null
        private var surfaceRecoveryGeneration: Long? = null
        private var endRecoveryGeneration: Long? = null
        private val pendingLoadRetries = mutableSetOf<Long>()
        private var startupStream: StreamInfo? = null
        private var firstVideoFrame = false
        private var audioOnlyStarted = false
        private var outputSurface: Surface? = null
        private var startupTerminal = false
        private var tuneGeneration = 0L
        private var subtitleView: SubtitleView? = null
        private var lastTimeShiftAvailable: Boolean? = null
        private val player: ExoPlayer = ExoPlayer.Builder(context).build().apply {
            // Subtitles stay off until the system enables captions or the user selects a subtitle track.
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() { firstVideoFrame = true }

                override fun onTracksChanged(tracks: Tracks) = guarded { publishTracks(tracks) }

                override fun onTimelineChanged(timeline: Timeline, reason: Int) = guarded { updateTimeShiftStatus() }

                override fun onCues(cueGroup: CueGroup) {
                    subtitleView?.setCues(cueGroup.cues)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && startupStream != null && !startupTerminal) {
                        // Paused (time-shift) beyond the live window: rejoin the live edge.
                        guarded {
                            player.seekToDefaultPosition()
                            player.prepare()
                        }
                        return
                    }
                    if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG,
                        "lifecycle event=player-error code=${error.errorCode} surfaceValid=${outputSurface?.isValid} stream=${startupStream != null} terminal=$startupTerminal")
                    val info = startupStream ?: return
                    if (startupTerminal || startupRefreshGate.isPending || endRecovery.isPending || surfaceRecovery.isPending ||
                        networkRetryJob?.isActive == true
                    ) return
                    val eligible = canRecoverTvInputSurfaceError(info, inferStreamType(info), firstVideoFrame,
                        player.playWhenReady, pendingLoadRetries.isNotEmpty(), outputSurface != null, error.errorCode)
                    if (surfaceRecovery.onEnded(android.os.SystemClock.elapsedRealtime(), eligible)) {
                        surfaceRecoveryGeneration = tuneGeneration
                        AutomaticSyncActivity.stopped(playbackOwner)
                        notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING)
                        Log.i(TAG, "surface-recovery awaiting-surface attempt=1")
                        player.stop()
                        return
                    }
                    if (retryAfterNetworkError(info, error.errorCode)) return
                    startupTerminal = true
                    AutomaticSyncActivity.stopped(playbackOwner)
                    notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_READY -> {
                            if (!currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) audioOnlyStarted = true
                            notifyVideoAvailable()
                            guarded { updateTimeShiftStatus() }
                        }
                        Player.STATE_BUFFERING -> notifyVideoUnavailable(
                            tvInputBufferingReason(firstVideoFrame, audioOnlyStarted)
                        )
                        Player.STATE_ENDED -> handleStreamEnded()
                        Player.STATE_IDLE -> Unit
                    }
                }
            })
            addAnalyticsListener(object : AnalyticsListener {
                override fun onLoadError(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                    mediaLoadData: MediaLoadData, error: IOException, wasCanceled: Boolean) {
                    if (wasCanceled) pendingLoadRetries.remove(loadEventInfo.loadTaskId)
                    else pendingLoadRetries.add(loadEventInfo.loadTaskId)
                }

                override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime,
                    loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
                    pendingLoadRetries.remove(loadEventInfo.loadTaskId)
                }

                override fun onLoadCanceled(eventTime: AnalyticsListener.EventTime,
                    loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
                    pendingLoadRetries.remove(loadEventInfo.loadTaskId)
                }
            })
        }

        private val mainHandler = Handler(Looper.getMainLooper())

        init {
            scope.launch {
                while (isActive) {
                    delay(1_000L)
                    val info = startupStream
                    // Opt-in diagnostics for the separate Android TV input player. Avoid
                    // URLs, provider identifiers and credentials in playback health logs.
                    if (info != null && Log.isLoggable(TAG, Log.DEBUG)) {
                        val counters = player.videoDecoderCounters
                        Log.d(TAG, "health generation=$tuneGeneration state=${player.playbackState}" +
                            " playing=${player.isPlaying} positionMs=${player.currentPosition}" +
                            " bufferedMs=${player.totalBufferedDuration} firstFrame=$firstVideoFrame" +
                            " rendered=${counters?.renderedOutputBufferCount ?: 0}" +
                            " dropped=${counters?.droppedBufferCount ?: 0}" +
                            " error=${player.playerError?.errorCode}" +
                            " owned=${tunedProviderId?.let { AutomaticSyncActivity.isProviderPlaybackActive(it) } ?: false}" +
                            " globalOwned=${AutomaticSyncActivity.hasPlayback}")
                    }
                    recoveryBudget.onTick(
                        android.os.SystemClock.elapsedRealtime(),
                        healthy = info != null && !startupTerminal && player.isPlaying &&
                            player.playbackState == Player.STATE_READY
                    )
                    if (surfaceRecovery.isPending) {
                        when (surfaceRecovery.evaluate(
                            android.os.SystemClock.elapsedRealtime(),
                            canResume = info != null && !startupTerminal &&
                                surfaceRecoveryGeneration == tuneGeneration && player.playWhenReady &&
                                outputSurface?.isValid == true,
                            hasActiveTransfers = startupTransfers.hasActiveTransfers
                        )) {
                            StartupRefreshGate.Action.READY -> info?.let {
                                Log.i(TAG, "surface-recovery transfers-drained refresh=1")
                                safePrepareStream(it, preserveEpisode = true)
                            }
                            StartupRefreshGate.Action.GIVE_UP -> {
                                Log.w(TAG, "surface-recovery abandoned reason=transfers-not-drained")
                                failStartup()
                            }
                            StartupRefreshGate.Action.WAIT -> Unit
                        }
                        continue
                    }
                    if (endRecovery.isPending) {
                        when (endRecovery.evaluate(
                            android.os.SystemClock.elapsedRealtime(),
                            canResume = info != null && !startupTerminal &&
                                endRecoveryGeneration == tuneGeneration && player.playWhenReady &&
                                outputSurface?.isValid == true,
                            hasActiveTransfers = startupTransfers.hasActiveTransfers
                        )) {
                            StartupRefreshGate.Action.READY -> info?.let {
                                Log.i(TAG, "live-ts-end transfers-drained refresh=1")
                                prepareWithFreshLink(it, tuneGeneration)
                            }
                            StartupRefreshGate.Action.GIVE_UP -> {
                                Log.w(TAG, "live-ts-end refresh-abandoned reason=transfers-not-drained")
                                failStartup()
                            }
                            StartupRefreshGate.Action.WAIT -> Unit
                        }
                        continue
                    }
                    if (startupRefreshGate.isPending) {
                        when (startupRefreshGate.evaluate(
                            android.os.SystemClock.elapsedRealtime(),
                            canResume = info != null && !startupTerminal && player.playWhenReady && outputSurface?.isValid == true,
                            hasActiveTransfers = startupTransfers.hasActiveTransfers
                        )) {
                            StartupRefreshGate.Action.READY -> info?.let { safePrepareStream(it, true) }
                            StartupRefreshGate.Action.GIVE_UP -> failStartup()
                            StartupRefreshGate.Action.WAIT -> Unit
                        }
                        continue
                    }
                    val action = startupWatchdog.evaluate(
                        nowMs = android.os.SystemClock.elapsedRealtime(),
                        eligible = info != null && !startupTerminal &&
                            info.drmInfo == null && inferStreamType(info) != StreamType.RTSP &&
                            info.playbackContentKind !in setOf(PlaybackContentKind.ON_DEMAND, PlaybackContentKind.CATCH_UP) &&
                            outputSurface?.isValid == true && player.playWhenReady && player.playerError == null &&
                            player.playbackState in setOf(Player.STATE_BUFFERING, Player.STATE_READY) &&
                            pendingLoadRetries.isEmpty(),
                        firstVideoFrameRendered = firstVideoFrame,
                        audioOnlyPlaying = player.isPlaying && !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
                        bufferedDurationMs = player.totalBufferedDuration,
                        sourceRetryAlreadyUsed = endRecovery.hasAttempted
                    )
                    if (action == LiveStartupWatchdog.Action.NONE || info == null) continue
                    Log.w("StreamVaultTvInput", "startup-watchdog action=$action")
                    if (action == LiveStartupWatchdog.Action.REFRESH_SOURCE) {
                        startupRefreshGate.begin(android.os.SystemClock.elapsedRealtime())
                        player.stop()
                    } else {
                        failStartup()
                    }
                }
            }
        }

        /** Links can be one-time or expire, so a recovery asks for the channel's address again. */
        private suspend fun prepareWithFreshLink(previous: StreamInfo, generation: Long) {
            val fresh = tunedChannel?.let { channel ->
                withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                    runSuspendCatching { channelRepository.getStreamInfo(channel).getOrNull() }.getOrNull()
                }
            }
            if (generation != tuneGeneration || startupTerminal) return
            val playable = fresh?.let {
                preparedStream.prepare(it) { generation == tuneGeneration && !startupTerminal }
            }
            if (generation != tuneGeneration || startupTerminal) return
            safePrepareStream(playable ?: previous, preserveEpisode = true)
        }

        private fun retryAfterNetworkError(info: StreamInfo, errorCode: Int): Boolean {
            val delayMs = recoveryBudget.networkRetryDelayMs(info, errorCode) ?: return false
            val generation = tuneGeneration
            Log.i(TAG, "network-retry code=$errorCode delayMs=$delayMs")
            notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING)
            networkRetryJob = scope.launch {
                delay(delayMs)
                if (generation == tuneGeneration) prepareWithFreshLink(info, generation)
            }
            return true
        }

        override fun onTune(channelUri: Uri): Boolean {
            val generation = ++tuneGeneration
            networkRetryJob?.cancel()
            tunedChannel = null
            recoveryBudget.reset()
            guarded {
                lastTimeShiftAvailable = false
                notifyTimeShiftStatusChanged(TvInputManager.TIME_SHIFT_STATUS_UNAVAILABLE)
                notifyTracksChanged(emptyList())
            }
            startupStream = null
            startupTerminal = false
            startupWatchdog.reset()
            surfaceRecovery.reset()
            surfaceRecoveryGeneration = null
            startupRefreshGate.clear()
            endRecovery.reset()
            endRecoveryGeneration = null
            notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING)
            // The new channel may be locked, gone or unplayable, so the previous one ends here.
            guarded {
                pendingLoadRetries.clear()
                subtitleView?.setCues(emptyList())
                endPreviousTune(player, playbackOwner)
            }
            guarded { preparedStream.release() }
            scope.launch {
                tune(channelUri, generation)
            }
            return true
        }

        override fun onSetSurface(surface: Surface?): Boolean {
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG,
                "lifecycle event=set-surface-begin newPresent=${surface != null} newValid=${surface?.isValid} oldPresent=${outputSurface != null} oldValid=${outputSurface?.isValid}")
            if (outputSurface !== surface) {
                startupWatchdog.pauseClock()
                startupRefreshGate.pauseClock()
                endRecovery.pauseClock()
                surfaceRecovery.pauseClock()
            }
            outputSurface = surface
            player.setVideoSurface(surface)
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "lifecycle event=set-surface-end")
            return true
        }

        override fun onSetStreamVolume(volume: Float) {
            player.volume = volume
        }

        override fun onSetCaptionEnabled(enabled: Boolean) = guarded { setSubtitlesEnabled(enabled) }

        override fun onCreateOverlayView(): View? =
            SubtitleView(this@StreamVaultTvInputService).apply {
                setUserDefaultStyle()
                setUserDefaultTextSize()
                subtitleView = this
            }

        override fun onSelectTrack(type: Int, trackId: String?): Boolean {
            return try {
                val params = player.trackSelectionParameters
                    .withTvTrackSelection(type, trackId, player.currentTracks) ?: return false
                player.trackSelectionParameters = params
                if (type == TvTrackInfo.TYPE_SUBTITLE) setOverlayEnabled(trackId != null)
                notifyTrackSelected(type, trackId)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "track selection failed (${error.javaClass.simpleName})")
                false
            }
        }

        override fun onTimeShiftPause() = guarded { player.playWhenReady = false }

        override fun onTimeShiftResume() = guarded { player.playWhenReady = true }

        override fun onTimeShiftSeekTo(timeMs: Long) = guarded {
            currentTimeShiftWindow()?.let { player.seekTo(it.positionForUtc(timeMs)) }
        }

        override fun onTimeShiftSetPlaybackParams(params: PlaybackParams) = guarded {
            tvPlaybackSpeed(params.speed)?.let { player.setPlaybackSpeed(it) }
        }

        override fun onTimeShiftGetStartPosition(): Long =
            runCatching { currentTimeShiftWindow()?.startUtcMs }.getOrNull() ?: TvInputManager.TIME_SHIFT_INVALID_TIME

        override fun onTimeShiftGetCurrentPosition(): Long =
            runCatching { currentTimeShiftWindow()?.currentUtcMs }.getOrNull() ?: TvInputManager.TIME_SHIFT_INVALID_TIME

        /** Player and system callbacks run on the main thread of the app process; never let one escape. */
        private inline fun guarded(block: () -> Unit) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "session callback failed (${error.javaClass.simpleName})")
            }
        }

        private fun setSubtitlesEnabled(enabled: Boolean) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
                .build()
            setOverlayEnabled(enabled)
        }

        private fun setOverlayEnabled(enabled: Boolean) {
            setOverlayViewEnabled(enabled)
            if (!enabled) subtitleView?.setCues(emptyList())
        }

        private fun publishTracks(tracks: Tracks) {
            val descriptors = describeTvTracks(tracks)
            notifyTracksChanged(descriptors.map { it.toTvTrackInfo() })
            notifyTrackSelected(TvTrackInfo.TYPE_AUDIO, selectedTvTrackId(descriptors, TvTrackInfo.TYPE_AUDIO))
            notifyTrackSelected(TvTrackInfo.TYPE_SUBTITLE, selectedTvTrackId(descriptors, TvTrackInfo.TYPE_SUBTITLE))
        }

        /** The stream's seekable live window as the TIF time-shift buffer, or null when there is none. */
        private fun currentTimeShiftWindow(): TvTimeShiftWindow? {
            val timeline = player.currentTimeline
            if (timeline.isEmpty) return null
            val window = timeline.getWindow(player.currentMediaItemIndex, Timeline.Window())
            return tvTimeShiftWindow(
                isDynamic = window.isDynamic,
                isSeekable = window.isSeekable,
                windowStartTimeMs = window.windowStartTimeMs,
                windowDurationMs = window.durationMs,
                positionInWindowMs = player.currentPosition,
                nowMs = System.currentTimeMillis()
            )
        }

        private fun updateTimeShiftStatus() {
            val available = currentTimeShiftWindow() != null
            if (available == lastTimeShiftAvailable) return
            lastTimeShiftAvailable = available
            notifyTimeShiftStatusChanged(
                if (available) TvInputManager.TIME_SHIFT_STATUS_AVAILABLE else TvInputManager.TIME_SHIFT_STATUS_UNAVAILABLE
            )
        }

        override fun onRelease() {
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG,
                "lifecycle event=release-begin surfacePresent=${outputSurface != null} surfaceValid=${outputSurface?.isValid}")
            AutomaticSyncActivity.stopped(playbackOwner)
            tuneGeneration++
            startupStream = null
            surfaceRecovery.reset()
            surfaceRecoveryGeneration = null
            startupRefreshGate.clear()
            endRecovery.reset()
            endRecoveryGeneration = null
            scope.cancel()
            subtitleView = null
            player.release()
            guarded { preparedStream.release() }
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG,
                "lifecycle event=release-end owned=${tunedProviderId?.let { AutomaticSyncActivity.isProviderPlaybackActive(it) } ?: false} globalOwned=${AutomaticSyncActivity.hasPlayback}")
        }

        private suspend fun tune(channelUri: Uri, generation: Long) {
            try {
                tuneUnguarded(channelUri, generation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "tune failed (${error.javaClass.simpleName})")
                if (generation == tuneGeneration) {
                    startupTerminal = true
                    AutomaticSyncActivity.stopped(playbackOwner)
                    notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                }
            }
        }

        /** Health-loop entry point for [prepareStream]: a failed re-prepare ends startup instead of the process. */
        private fun safePrepareStream(streamInfo: StreamInfo, preserveEpisode: Boolean) {
            try {
                prepareStream(streamInfo, preserveEpisode)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "prepare failed (${error.javaClass.simpleName})")
                runCatching { failStartup() }
            }
        }

        private suspend fun tuneUnguarded(channelUri: Uri, generation: Long) {
            val channelRef = withContext(Dispatchers.IO) { loadChannelRef(channelUri) }
            if (generation != tuneGeneration) return
            if (channelRef == null) {
                notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                return
            }

            val channel = channelRepository.getChannel(channelRef.channelId)
            if (generation != tuneGeneration) return
            if (channel == null) {
                notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                return
            }

            // TvProvider rows can outlive a lock or hide change (or have been published while a
            // category was unlocked in the app); re-check before playing anything.
            val allowed = try {
                withContext(Dispatchers.IO) { parentalGate.allowsChannel(channel) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "parental check failed; blocking tune")
                false
            }
            if (generation != tuneGeneration) return
            if (!allowed) {
                notifyContentBlocked(TvContentRating.UNRATED)
                return
            }

            val streamInfo = channelRepository.getStreamInfo(channel).getOrNull()
            if (generation != tuneGeneration) return
            if (streamInfo == null) {
                notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                return
            }

            val playable = preparedStream.prepare(streamInfo) { generation == tuneGeneration }
            if (generation != tuneGeneration) return
            if (playable == null) {
                notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
                return
            }

            notifyContentAllowed()
            notifyChannelRetuned(channelUri)
            tunedProviderId = channel.providerId
            tunedChannel = channel
            prepareStream(playable, preserveEpisode = false)
        }

        private fun prepareStream(streamInfo: StreamInfo, preserveEpisode: Boolean) {
            surfaceRecovery.reset(preserveAttempt = preserveEpisode)
            surfaceRecoveryGeneration = null
            startupRefreshGate.clear()
            endRecovery.reset(preserveAttempt = preserveEpisode)
            endRecoveryGeneration = null
            startupStream = streamInfo
            startupTerminal = false
            firstVideoFrame = false
            audioOnlyStarted = false
            pendingLoadRetries.clear()
            startupWatchdog.reset(preserveEpisode)
            // This player bypasses Media3PlayerEngine; own its background-sync signal
            // for the whole tune, including buffering and drain-safe source refreshes.
            AutomaticSyncActivity.started(playbackOwner, tunedProviderId)
            player.setPlaybackSpeed(1f)
            player.setMediaSource(buildMediaSource(streamInfo))
            player.prepare()
            player.playWhenReady = true
        }

        private fun failStartup() {
            networkRetryJob?.cancel()
            surfaceRecovery.reset(preserveAttempt = true)
            surfaceRecoveryGeneration = null
            startupRefreshGate.clear()
            endRecovery.reset(preserveAttempt = true)
            endRecoveryGeneration = null
            startupTerminal = true
            player.playWhenReady = false
            player.stop()
            AutomaticSyncActivity.stopped(playbackOwner)
            notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
        }

        private fun handleStreamEnded() {
            val info = startupStream ?: return
            if (startupTerminal || endRecovery.isPending) return
            val eligible = canRecoverTvInputEnd(info, inferStreamType(info), firstVideoFrame,
                player.playWhenReady, pendingLoadRetries.isNotEmpty() || startupRefreshGate.isPending)
            if (endRecovery.onEnded(android.os.SystemClock.elapsedRealtime(), eligible)) {
                endRecoveryGeneration = tuneGeneration
                Log.w(TAG, "live-ts-end refresh-requested attempt=1")
                notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING)
                player.stop()
            } else {
                Log.w(TAG, "live-ts-end terminal eligible=$eligible exhausted=${endRecovery.hasAttempted}")
                startupTerminal = true
                player.playWhenReady = false
                AutomaticSyncActivity.stopped(playbackOwner)
                notifyVideoUnavailable(TvInputManager.VIDEO_UNAVAILABLE_REASON_UNKNOWN)
            }
        }

        private fun buildMediaSource(streamInfo: StreamInfo): MediaSource {
            val streamType = inferStreamType(streamInfo)
            // Carries the DRM configuration (remote, manifest or static ClearKey license).
            val mediaItem = tvInputMediaItem(streamInfo)
            return when (streamType) {
                StreamType.HLS -> HlsMediaSource.Factory(buildHttpDataSource(streamInfo))
                    .applyPlaybackTimestampInitializationPolicy(streamInfo.playbackContentKind)
                    .applyPlaybackRenditionLoadingPolicy(streamInfo.playbackContentKind)
                    .applyPlaybackAccessUnitDetectionPolicy()
                    .applyTvInputStaticClearKey(streamInfo)
                    .createMediaSource(mediaItem)
                StreamType.DASH -> DashMediaSource.Factory(buildHttpDataSource(streamInfo))
                    .applyTvInputStaticClearKey(streamInfo)
                    .createMediaSource(mediaItem)
                StreamType.SMOOTH_STREAMING -> SsMediaSource.Factory(buildHttpDataSource(streamInfo))
                    .applyTvInputStaticClearKey(streamInfo)
                    .createMediaSource(mediaItem)
                StreamType.RTSP -> RtspMediaSource.Factory().createMediaSource(mediaItem)
                StreamType.MPEG_TS,
                StreamType.PROGRESSIVE,
                StreamType.UNKNOWN -> ProgressiveMediaSource.Factory(buildHttpDataSource(streamInfo)).createMediaSource(mediaItem)
            }
        }

        private fun buildHttpDataSource(streamInfo: StreamInfo): DataSource.Factory {
            val factory = OkHttpDataSource.Factory(okHttpClient.forPlayback(streamInfo)).apply {
                setUserAgent(streamInfo.userAgent ?: DEFAULT_USER_AGENT)
                setDefaultRequestProperties(streamInfo.headers)
            }
            return if (streamInfo.playbackContentKind !in setOf(PlaybackContentKind.ON_DEMAND, PlaybackContentKind.CATCH_UP) &&
                streamInfo.drmInfo == null && inferStreamType(streamInfo) != StreamType.RTSP
            ) startupTransfers.wrap(factory) else factory
        }

        private fun inferStreamType(streamInfo: StreamInfo): StreamType {
            if (streamInfo.streamType != StreamType.UNKNOWN) return streamInfo.streamType
            return inferTvInputStreamType(streamInfo.url)
        }

        private fun loadChannelRef(channelUri: Uri): ChannelRef? {
            val resolvedUri = if (parseTvInputChannelId(channelUri) != null) channelUri else return null
            return contentResolver.query(
                resolvedUri,
                arrayOf(CHANNEL_COLUMN_INTERNAL_PROVIDER_DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val rawData = cursor.getString(cursor.getColumnIndexOrThrow(CHANNEL_COLUMN_INTERNAL_PROVIDER_DATA))
                decodeChannelRef(rawData)
            }
        }

        private fun decodeChannelRef(rawData: String?): ChannelRef? {
            val parts = rawData?.split(ENTRY_SEPARATOR).orEmpty()
            if (parts.size < 2) return null
            val providerId = parts[0].toLongOrNull() ?: return null
            val channelId = parts[1].toLongOrNull() ?: return null
            return ChannelRef(providerId = providerId, channelId = channelId)
        }
    }

    private data class ChannelRef(
        val providerId: Long,
        val channelId: Long
    )

    private fun OkHttpClient.forPlayback(streamInfo: StreamInfo): OkHttpClient {
        val proxy = streamInfo.httpProxy()
        // Every playback client, the plain one included, skips the app's HTTP disk cache.
        val key = PlaybackClientKey(
            transportPolicy = streamInfo.playbackTransportPolicy,
            allowInvalidSsl = streamInfo.allowInvalidSsl,
            proxyHost = streamInfo.proxyHost.trim(),
            proxyPort = streamInfo.proxyPort
        )
        return playbackClients.getOrPut(key) {
            newBuilder()
                .apply {
                    val transportPolicy = streamInfo.playbackTransportPolicy
                    if (transportPolicy != null) {
                        applyPlaybackTransportPolicy(transportPolicy)
                    } else if (streamInfo.allowInvalidSsl) {
                        applyUnsafeTlsBypass()
                    }
                    proxy?.let { proxy(it) }
                }
                .cache(null)
                .build()
        }
    }

    private fun StreamInfo.httpProxy(): Proxy? {
        val host = proxyHost.trim().takeIf { it.isNotBlank() } ?: return null
        val port = proxyPort ?: return null
        return Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
    }

    private data class PlaybackClientKey(
        val transportPolicy: com.streamvault.domain.model.PlaybackTransportPolicy?,
        val allowInvalidSsl: Boolean,
        val proxyHost: String,
        val proxyPort: Int?
    )

    private companion object {
        const val TAG = "StreamVaultTvInput"
        const val RESOLVE_TIMEOUT_MS = 10_000L
        const val DEFAULT_USER_AGENT = "StreamVaultTvInput"
        const val CHANNEL_COLUMN_INTERNAL_PROVIDER_DATA = "internal_provider_data"
        const val ENTRY_SEPARATOR = ":"
    }
}

/** Stops the picture and sound of the channel tuned before and gives up its hold on background sync. */
internal fun endPreviousTune(player: Player, playbackOwner: Any) {
    player.stop()
    player.clearMediaItems()
    AutomaticSyncActivity.stopped(playbackOwner)
}
