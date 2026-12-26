package com.streamvault.player

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.ScrubbingModeParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.session.MediaSession
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.PlaybackContentKind
import com.streamvault.domain.model.VodHttpProtocolMode
import com.streamvault.domain.model.PlaybackCompatibilityKey
import com.streamvault.domain.model.PlaybackCompatibilityRecord
import com.streamvault.domain.model.PlayerSurfaceMode
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.util.LivePlaybackByteTap
import com.streamvault.domain.util.LivePlaybackSession
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.domain.util.LivePlaybackStreamKind
import com.streamvault.domain.util.runSuspendCatching
import com.streamvault.domain.settings.PlaybackConnectionType
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.model.VideoFormat
import com.streamvault.player.stats.PlaybackBufferingTracker
import com.streamvault.domain.repository.PlaybackCompatibilityRepository
import com.streamvault.domain.util.rethrowIfCancellation
import com.streamvault.player.audio.PlayerAudioFocusController
import com.streamvault.player.playback.ActiveDecoderPolicy
import com.streamvault.player.playback.AudioDeviceCapabilities
import com.streamvault.player.playback.AudioDeviceCapabilityProber
import com.streamvault.player.playback.AudioEscalationLevel
import com.streamvault.player.playback.AudioPathWatchdog
import com.streamvault.player.playback.AudioPathWatchdogSink
import com.streamvault.player.playback.AudioPlaybackDiagnosticLog
import com.streamvault.player.playback.AudioRendererRecoveryPolicy
import com.streamvault.player.playback.AudioRouteKind
import com.streamvault.player.playback.AudioWatchdogAction
import com.streamvault.player.playback.AudioWatchdogVerdict
import com.streamvault.player.playback.AdaptiveDecodePressurePolicy
import com.streamvault.player.playback.DecodePressureSample
import com.streamvault.player.playback.DefaultDecoderPreferencePolicy
import com.streamvault.player.playback.DefaultPlaybackCompatibilityProfile
import com.streamvault.player.playback.AUDIO_SINK_PROGRESS_CHECK_MS
import com.streamvault.player.playback.AudioVideoOffsetAudioSink
import com.streamvault.player.playback.audioSinkPlaybackHealthy
import com.streamvault.player.playback.audioVideoSyncSinkNeedsRebuild
import com.streamvault.player.playback.LiveAudioTapAudioSink
import com.streamvault.player.playback.SelectivePassthroughAudioOutputProvider
import com.streamvault.player.playback.StereoDownmixAudioProcessorFactory
import com.streamvault.player.playback.createLivePlaybackSpeedControl
import com.streamvault.player.playback.PlaybackCodecSelector
import com.streamvault.player.playback.resolveEffectiveAudioExtensionRendererMode
import com.streamvault.player.playback.PlaybackCompatibilityProfile
import com.streamvault.player.playback.PlaybackBufferPolicies
import com.streamvault.player.playback.PlaybackBufferPolicy
import com.streamvault.player.playback.PlaybackLogSanitizer
import com.streamvault.player.playback.KnownBadRefreshDebounce
import com.streamvault.player.playback.LiveHeavyChannelClassifier
import com.streamvault.player.playback.LiveHeavyChannelStore
import com.streamvault.player.playback.MediaBitrateAccumulator
import com.streamvault.player.playback.PlaybackLoadControl
import com.streamvault.player.playback.TrackTypeSupport
import com.streamvault.player.playback.analyzeTrackTypeSupport
import com.streamvault.player.playback.trackMimeTypes
import com.streamvault.player.playback.LiveVideoStallRecovery
import com.streamvault.player.playback.LiveRecoveryBudgetRefill
import com.streamvault.player.playback.PlaybackErrorCategory
import com.streamvault.player.playback.FfmpegAudioFallbackRequest
import com.streamvault.player.playback.FfmpegExtensionSupport
import com.streamvault.player.playback.shouldAttemptFfmpegAudioFallback
import com.streamvault.player.playback.InitialBitratePolicy
import com.streamvault.player.playback.PlaybackPreparationPlan
import com.streamvault.player.playback.PlaybackRetryContext
import com.streamvault.player.playback.PlayerDataSourceFactoryProvider
import com.streamvault.player.playback.PlayerErrorClassifier
import com.streamvault.player.playback.PlayerMediaSourceFactory
import com.streamvault.player.playback.Media3PreloadWindowManager
import com.streamvault.player.playback.PlayerRetryPolicy
import com.streamvault.player.playback.PlayerTimeoutProfile
import com.streamvault.player.playback.DecoderFailureSide
import com.streamvault.player.playback.decoderFailureSide
import com.streamvault.player.playback.failedVideoDecoderName
import com.streamvault.player.playback.AutoModeVideoCodecSelector
import com.streamvault.player.playback.isLivePlayback
import com.streamvault.player.playback.shouldRetryUnrecognizedSourceAsHls
import com.streamvault.player.playback.isQualityConnectionTypeChange
import com.streamvault.player.playback.ResolvedStreamType
import com.streamvault.player.playback.RETRY_STABILITY_WINDOW_MS
import com.streamvault.player.playback.runGuardedTickLoop
import com.streamvault.player.playback.resolveRetryAttemptAfterStablePlayback
import com.streamvault.player.playback.isScheduledAppSourceRetryCurrent
import com.streamvault.player.playback.resolveNextAppSourceRetryAttempt
import com.streamvault.player.playback.preservesPositionOnReprepare
import com.streamvault.player.playback.resolveRetrySeekPositionMs
import com.streamvault.player.playback.resolveScheduledRetrySeekPositionMs
import com.streamvault.player.playback.StreamTypeResolver
import com.streamvault.player.playback.VideoStallDetector
import com.streamvault.player.playback.isVideoInputLoad
import com.streamvault.player.playback.LiveStartupWatchdog
import com.streamvault.player.playback.LiveMpegTsEndRecovery
import com.streamvault.player.playback.canRecoverLiveMpegTsEnd
import com.streamvault.player.playback.StartupRefreshGate
import com.streamvault.player.playback.liveStartupTimeoutMessage
import com.streamvault.player.playback.AutomaticRecoveryAction
import com.streamvault.player.playback.buildDecoderReuseWorkaroundEvaluation
import com.streamvault.player.playback.buildPlaybackRendererPlan
import com.streamvault.player.playback.buildPlaybackRendererFactorySettings
import com.streamvault.player.playback.shouldAttemptAutomaticRecovery
import com.streamvault.player.playback.hasEffectivePlaybackStarted
import com.streamvault.player.playback.shouldArmPlaybackStartedRecovery
import com.streamvault.player.playback.shouldPreservePlaybackStateForRetry
import com.streamvault.player.playback.shouldRecoverFrameSilentReadyStalls
import com.streamvault.player.playback.shouldRecoverPositionAdvancingReadyStalls
import com.streamvault.player.playback.shouldRecoverReadyStalls
import com.streamvault.player.playback.shouldDeferAppStallRecovery
import com.streamvault.player.playback.shouldForceSoftwareForAmbiguousDecoderFallback
import com.streamvault.player.stats.FrameRateDetector
import com.streamvault.player.stats.PlayerStatsCollector
import com.streamvault.player.stats.PlayerTransferByteCounter
import com.streamvault.player.timeshift.DefaultLiveTimeshiftManager
import com.streamvault.player.timeshift.LiveTimeshiftBackend
import com.streamvault.player.timeshift.LiveTimeshiftSnapshot
import com.streamvault.player.timeshift.LiveTimeshiftState
import com.streamvault.player.timeshift.LiveTimeshiftStatus
import com.streamvault.player.timeshift.TimeshiftConfig
import com.streamvault.player.timeshift.TimeshiftSnapshotEndAction
import com.streamvault.player.timeshift.resolveTimeshiftSnapshotEnd
import com.streamvault.player.tracks.PlayerTrackController
import com.streamvault.player.tracks.AdaptiveDecodePressureTracks
import com.streamvault.player.ui.PlayerViewBinder
import com.streamvault.player.ui.SubtitleStyleController
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

private const val PLAYBACK_PERF_TAG = "PlaybackPerf"

@OptIn(UnstableApi::class)
class Media3PlayerEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val playbackCompatibilityRepository: PlaybackCompatibilityRepository,
    private val audioCompatibilityMemoryStore: AudioCompatibilityMemoryStore,
    private val playbackSupportSnapshotStore: PlaybackSupportSnapshotStore,
    private val livePlaybackByteTap: LivePlaybackByteTap,
    /**
     * Only the foreground (main) engine passes one: preview and multiview engines never register,
     * so a recording can only share the stream the user is actually watching.
     */
    private val livePlaybackSessionRegistry: LivePlaybackSessionRegistry? = null
) : PlayerEngine {

    constructor(
        context: Context,
        okHttpClient: OkHttpClient,
        playbackCompatibilityRepository: PlaybackCompatibilityRepository,
        audioCompatibilityMemoryStore: AudioCompatibilityMemoryStore,
        playbackSupportSnapshotStore: PlaybackSupportSnapshotStore
    ) : this(
        context,
        okHttpClient,
        playbackCompatibilityRepository,
        audioCompatibilityMemoryStore,
        playbackSupportSnapshotStore,
        LivePlaybackByteTap(),
        null
    )

    companion object {
        private const val TAG = "Media3PlayerEngine"
        private const val LEGACY_TEXTURE_VIEW_MAX_SDK = Build.VERSION_CODES.N_MR1
        private const val FIRE_TV_MEDIATEK_TEXTURE_VIEW_MAX_SDK = Build.VERSION_CODES.P
        private const val TEXTURE_VIEW_STARTUP_TIMEOUT_MS = 9_000L
        private const val TEXTURE_VIEW_BUFFERED_STARTUP_THRESHOLD_MS = 4_000L
        private const val LIVE_HLS_STARTUP_GRACE_MS = 15_000L
        private const val VIDEO_STALL_STOP_REPREPARE_DELAY_MS = 1_500L
        private const val LIVE_RECOVERY_HEALTHY_FRAME_GAP_MS = 2_000L
        private const val KNOWN_BAD_FAILURE_THRESHOLD = 3
        private const val MEDIA_SESSION_ID_PREFIX = "streamvault"
        private const val SESSION_SEEK_INCREMENT_MS = 10_000L
        private const val SEEK_LOAD_DIAGNOSTIC_WINDOW_MS = 2_000L
        private val nextMediaSessionInstanceId = AtomicLong(1L)
    }

    private data class ActiveExternalSubtitle(
        val uri: android.net.Uri,
        val language: String,
        val label: String?,
        val source: SubtitleTrackSource,
        val trackId: String,
        val mediaId: String
    )

    var constrainResolutionForMultiView: Boolean = false
    var bypassAudioFocus: Boolean = false
        set(value) {
            field = value
            audioFocusController.bypassAudioFocus = value
        }
    var mediaSessionId: String = "$MEDIA_SESSION_ID_PREFIX-${nextMediaSessionInstanceId.getAndIncrement()}"
    var enableMediaSession: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                exoPlayer?.let { player ->
                    if (mediaSession == null) {
                        mediaSession = buildMediaSession(player)
                    }
                }
            } else {
                mediaSession?.release()
                mediaSession = null
            }
        }

    // All mutable engine state below is read/written on Dispatchers.Main.immediate
    // (the engine scope dispatcher). No @Volatile or synchronisation is needed as long
    // as the scope is not replaced with a different dispatcher in tests.
    //
    // scope is a var because resetForReuse() replaces it after cancelling the old
    // collectors. Terminal release() never recreates the scope.
    private var scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        private set
    private var isDisposed = false
    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var requestedAudioDecoderMode: DecoderMode = DecoderMode.AUTO
    private var requestedVideoDecoderMode: DecoderMode = DecoderMode.AUTO
    private var activeAudioDecoderMode: DecoderMode = DecoderMode.HARDWARE
    private var activeVideoDecoderMode: DecoderMode = DecoderMode.HARDWARE
    private var requestedPlaybackBufferMode: PlaybackBufferMode = PlaybackBufferMode.AUTO
    private var requestedSurfaceMode: PlayerSurfaceMode = PlayerSurfaceMode.AUTO
    private var requestedVodHttpProtocolMode: VodHttpProtocolMode = VodHttpProtocolMode.COMPATIBILITY_HTTP1
    private var sessionSurfaceModeOverride: PlayerSurfaceMode? = null
    private var activeAudioDecoderPolicy: ActiveDecoderPolicy = ActiveDecoderPolicy.AUTO
    private var activeVideoDecoderPolicy: ActiveDecoderPolicy = ActiveDecoderPolicy.AUTO
    private var recoveryAudioDecoderModeOverride: DecoderMode? = null
    private var recoveryVideoDecoderModeOverride: DecoderMode? = null
    private var recoveryAudioDecoderPolicyOverride: ActiveDecoderPolicy? = null
    private var recoveryVideoDecoderPolicyOverride: ActiveDecoderPolicy? = null
    @Volatile private var knownBadDecoderNames: Set<String> = emptySet()
    // Video decoders that failed (init or runtime) for the current media; AUTO mode skips them next time.
    @Volatile private var sessionFailedVideoDecoderNames: Set<String> = emptySet()
    @Volatile private var sessionFailedAudioDecoderNames: Set<String> = emptySet()
    @Volatile private var sessionBlockedPassthroughMimeTypes: Set<String> = emptySet()
    @Volatile private var knownBadSurfaceTypes: Set<String> = emptySet()
    private val knownBadRefreshDebounce = KnownBadRefreshDebounce()
    private var selectedVideoDecoderName: String = "Unknown"
    private var selectedAudioDecoderName: String = "Unknown"
    private var audioOutputPreference: AudioOutputPreference = AudioOutputPreference.AUTO
    private var forceStereoDownmix: Boolean = false
    /** The preference baked into the current player's renderers and audio sink. */
    private var playerAudioOutputPreference: AudioOutputPreference? = null
    private var playerStereoDownmixActive: Boolean? = null
    private var playerBlockedPassthroughMimeTypes: Set<String>? = null
    private var playerProbedPassthroughMimeTypes: Set<String>? = null
    private val audioPathWatchdog = AudioPathWatchdog()
    private val audioDiagnosticLog = AudioPlaybackDiagnosticLog()
    private var playerAudioEscalationLevel: AudioEscalationLevel? = null
    private var playerSafePcm16StereoActive: Boolean? = null
    private var pendingForceFreshAudioSession: Boolean = false
    private var pendingForceAudioFocusReacquire: Boolean = false
    private var lastAudioTrackConfigSummary: String = "none"
    private var currentAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var currentMediaHasAudioGroups: Boolean = false
    private var currentMediaHasSelectedAudioTrack: Boolean = false
    private val ffmpegExtensionSupport = FfmpegExtensionSupport()
    private val audioDeviceCapabilityProber = AudioDeviceCapabilityProber(
        context = context,
        ffmpegExtensionSupport = ffmpegExtensionSupport,
        handler = Handler(context.mainLooper),
        onCapabilitiesChanged = ::onAudioDeviceCapabilitiesChanged
    )
    override val audioDeviceCapabilities: StateFlow<AudioDeviceCapabilities> = audioDeviceCapabilityProber.capabilities
    override val blockedPassthroughMimeTypes: StateFlow<Set<String>>
        get() = audioCompatibilityMemoryStore.blockedPassthroughMimeTypesFlow
    private val audioCapabilitiesReprepareRunnable = Runnable {
        if (isDisposed || exoPlayer == null || lastStreamInfo == null) return@Runnable
        val latest = audioDeviceCapabilityProber.capabilities.value
        if (latest.routeKind == AudioRouteKind.UNKNOWN) return@Runnable
        val downmixChanged = StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(
            forceStereoDownmix = forceStereoDownmix,
            capabilities = latest
        ) != playerStereoDownmixActive
        val passthroughChanged = audioOutputPreference == AudioOutputPreference.AUTO &&
            latest.passthroughMimeTypes != playerProbedPassthroughMimeTypes
        if (downmixChanged || passthroughChanged) {
            reprepareForAudioConfigChange()
        }
    }
    private var playerAudioVideoSyncSink: Boolean? = null
    /** Media3 reads the back buffer once, when the player is built. */
    private var playerBackBufferMs: Int? = null
    /** Elapsed-realtime of the last seek, for the short seek-load diagnostic window. */
    private var lastSeekRealtimeMs = 0L
    private var audioSinkCheckPending = false
    private var audioSinkErrorsDuringCheck = 0
    private var compatibilityMemoryEnabled: Boolean = true
    private var fastRetryOnTransientFailures: Boolean = false
    private var audioOutputPath: String = "UNKNOWN"
    private var compatibilityDecisionSource: String = "DEFAULT"
    @Volatile
    private var pendingLearnedAudioFallback: PendingLearnedAudioFallback? = null
    private var vodTrackPreferencesConfiguredForNextPrepare = false
    private var videoStallCount = 0
    private var videoStallRecoveryAttempt = 0
    private var videoStallSafeRecoveryPerformed = false
    /** One delayed whole-source re-prepare after a stall-stop; re-armed with the other live recovery budgets. */
    private var videoStallStopReprepareUsed = false
    private var textureViewSessionFallbackAttempted = false
    private var audioVideoSyncSinkActive = false
    @Volatile
    private var liveAudioTap: LiveAudioTap? = null
    private var lastStreamInfo: StreamInfo? = null
    private var activeExternalSubtitle: ActiveExternalSubtitle? = null
    private var lastMediaId: String? = null
    private var currentResolvedStreamType: ResolvedStreamType = ResolvedStreamType.UNKNOWN
    private var currentTimeoutProfile: PlayerTimeoutProfile = PlayerTimeoutProfile.VOD
    private var currentRetryPolicy: PlayerRetryPolicy? = null
    private var lastQualityPolicyDiagnostic: String? = null
    private var decoderPressureMaxHeight: Int? = null
    private var decoderPressureMaxBitrate: Int? = null
    private val preloadPriorityHandler = Handler(context.mainLooper)
    private val qualityConnectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var qualityNetworkCallbackRegistered = false
    private var lastQualityConnectionType: PlaybackConnectionType? = null
    /** Media id already re-prepared as HLS after its source was unrecognized as a progressive file. */
    private var hlsFormatRetryMediaId: String? = null
    private val qualityNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // Capabilities follow immediately; until then do not serve a stale value.
            trackController.invalidateConnectionType()
            scheduleQualityPolicyRefresh()
        }
        override fun onLost(network: Network) {
            trackController.onDefaultNetworkLost()
            scheduleQualityPolicyRefresh()
        }
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            trackController.onDefaultNetworkCapabilities(networkCapabilities)
            scheduleQualityPolicyRefresh()
        }
    }
    private var currentRetryContext: PlaybackRetryContext? = null
    private var playbackStarted = false
    private var liveBufferingRecoveryArmed = false
    private var playbackStartedRecoveryArmed = false
    private var hasRenderedFirstVideoFrame = false
    private val liveStartupWatchdog = LiveStartupWatchdog()
    private val startupRefreshGate = StartupRefreshGate()
    private val liveMpegTsEndRecovery = LiveMpegTsEndRecovery()
    private var startupTimedOut = false
    private var prepareStartMs = 0L
    private var retryAttempt = 0
    private var retryJob: Job? = null
    private var retryStabilityJob: Job? = null
    private var retryStabilityGeneration = -1L
    /** The re-prepare a scheduled whole-source retry will run; kept so pause() can defer it to play(). */
    private var pendingSourceRetryAction: (() -> Unit)? = null
    /** A whole-source retry cancelled by pause(); play() runs it so an IDLE player can restart. */
    private var deferredSourceRetryAction: (() -> Unit)? = null
    private var retryGeneration = 0L
    private var pendingRetrySeekPositionOverrideMs: Long? = null
    private var currentBufferIsLive: Boolean? = null
    private var currentBufferPolicyLabel: String? = null
    private var currentBufferPolicy: PlaybackBufferPolicy? = null
    private var playbackLoadControl: PlaybackLoadControl? = null
    private var audioCodecUnsupportedReported = false
    private var videoUnplayableReported = false
    private val audioRendererRecoveryPolicy = AudioRendererRecoveryPolicy()
    private var lastSupportErrorMessage: String? = null
    private val isLowMemoryPlaybackDevice: Boolean = run {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryClassMb = activityManager?.memoryClass ?: 256
        val lowRam = activityManager?.isLowRamDevice ?: false
        lowRam || memoryClassMb <= 256
    }

    private val _playbackState = MutableStateFlow(PlaybackState.IDLE)
    override val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    override val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    override val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _chapters = MutableStateFlow<List<PlayerChapter>>(emptyList())
    override val chapters: StateFlow<List<PlayerChapter>> = _chapters.asStateFlow()

    private val _videoFormat = MutableStateFlow(VideoFormat(0, 0))
    override val videoFormat: StateFlow<VideoFormat> = _videoFormat.asStateFlow()

    private val _error = MutableSharedFlow<PlayerError?>(
        replay = 1,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val error: Flow<PlayerError?> = _error.asSharedFlow()

    private val _retryStatus = MutableStateFlow<PlayerRetryStatus?>(null)
    override val retryStatus: StateFlow<PlayerRetryStatus?> = _retryStatus.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1f)
    override val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val audioVideoOffsetUs = AtomicLong(0L)
    private val _audioVideoOffsetMs = MutableStateFlow(0)
    override val audioVideoOffsetMs: StateFlow<Int> = _audioVideoOffsetMs.asStateFlow()
    private val subtitleOffsetUs = AtomicLong(0L)
    private val _subtitleOffsetMs = MutableStateFlow(0)
    override val subtitleOffsetMs: StateFlow<Int> = _subtitleOffsetMs.asStateFlow()
    private val _audioVideoSyncEnabled = MutableStateFlow(false)
    override val audioVideoSyncEnabled: StateFlow<Boolean> = _audioVideoSyncEnabled.asStateFlow()

    private val _renderSurfaceType = MutableStateFlow(PlayerRenderSurfaceType.SURFACE_VIEW)
    override val renderSurfaceType: StateFlow<PlayerRenderSurfaceType> = _renderSurfaceType.asStateFlow()
    private var lastPlaybackSupportSnapshotAtMs = 0L

    private val liveTimeshiftManager = DefaultLiveTimeshiftManager(context, okHttpClient, livePlaybackByteTap)
    private val timeshiftCleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timeshiftCleanupJob: Job? = null
    private val _timeshiftState = MutableStateFlow(LiveTimeshiftState())
    override val timeshiftState: StateFlow<LiveTimeshiftState> = _timeshiftState.asStateFlow()

    private val _playerStats = MutableStateFlow(PlayerStats())
    override val playerStats: StateFlow<PlayerStats> = _playerStats.asStateFlow()

    private val _mediaTitle = MutableStateFlow<String?>(null)
    override val mediaTitle: StateFlow<String?> = _mediaTitle.asStateFlow()

    private val subtitleStyleController = SubtitleStyleController()
    private val viewBinder = PlayerViewBinder(subtitleStyleController)
    override fun setDisplayFrameRate(frameRate: Float?) = viewBinder.setDisplayFrameRate(frameRate)
    private val trackController = PlayerTrackController(context)
    private var ffmpegAvailability = ffmpegExtensionSupport.availability()
    override val availableAudioTracks: StateFlow<List<PlayerTrack>> = trackController.availableAudioTracks
    override val availableSubtitleTracks: StateFlow<List<PlayerTrack>> = trackController.availableSubtitleTracks
    override val availableVideoTracks: StateFlow<List<PlayerTrack>> = trackController.availableVideoTracks
    private val _playbackQualityNotice = MutableStateFlow<PlaybackQualityNotice?>(null)
    override val playbackQualityNotice: StateFlow<PlaybackQualityNotice?> = _playbackQualityNotice.asStateFlow()

    private val _audioFocusDenied = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val audioFocusDenied: Flow<Unit> = _audioFocusDenied.asSharedFlow()

    private val audioFocusController = PlayerAudioFocusController(
        context = context,
        applyVolume = { volume -> exoPlayer?.volume = volume },
        setPlayWhenReady = { playWhenReady -> applyFocusDrivenPlayWhenReady(playWhenReady) },
        onAudioFocusDenied = { notifyAudioFocusDenied() },
        onResumeRequested = { resumeFromAudioFocus() }
    ).also {
        it.bypassAudioFocus = bypassAudioFocus
    }
    override val isMuted: StateFlow<Boolean> = audioFocusController.isMuted

    private val transferByteCounter = PlayerTransferByteCounter()
    private val lastBandwidthEstimateBps = AtomicLong(0L)
    private val bandwidthMeter = DefaultBandwidthMeter.Builder(context)
        .setInitialBitrateSupplier(InitialBitratePolicy { lastBandwidthEstimateBps.get() })
        .setResetOnNetworkTypeChange(true)
        .build()
    private val frameRateDetector = FrameRateDetector()
    private val bufferingTracker = PlaybackBufferingTracker(SystemClock::elapsedRealtime)
    private val statsCollector = PlayerStatsCollector(
        scopeProvider = { scope },
        currentPosition = _currentPosition,
        duration = _duration,
        videoFormat = _videoFormat,
        playerStats = _playerStats,
        playbackState = _playbackState,
        networkBytesProvider = { transferByteCounter.totalNetworkBytes },
        frameRateDetector = frameRateDetector
    ).also {
        it.bind { exoPlayer }
    }
    // Media3 passes this meter's listener through MediaSource.prepareSource and attaches it to
    // media data sources. The provider only attaches our separate byte counter, avoiding duplicate
    // bandwidth samples that would make adaptive selection overestimate network capacity.
    private val dataSourceFactoryProvider =
        PlayerDataSourceFactoryProvider(
            context = context,
            baseClient = okHttpClient,
            transferListener = transferByteCounter,
            livePlaybackByteTap = livePlaybackByteTap
        )
    private val liveHeavyChannelStore = LiveHeavyChannelStore.get(context)
    // Heavy-channel state is pinned per session, so a mark written mid-session cannot change the
    // buffer policy or media id (and so rebuild the player) until the next fresh prepare.
    private var sessionHeavyPinId: String? = null
    private var sessionHeavyPin: Boolean = false
    private var heavyLearnPlaybackSeconds = 0L
    private var heavyLearnMarkedThisSession = false
    private var heavyLearnClearedThisSession = false
    private val heavyLearnMediaBitrate = MediaBitrateAccumulator()
    private val mediaSourceFactory = PlayerMediaSourceFactory(
        dataSourceFactoryProvider,
        bufferModeProvider = { requestedPlaybackBufferMode },
        learnedHeavyLiveProvider = { learnedHeavyLiveFor(it) },
        lowMemoryProvider = { isLowMemoryPlaybackDevice }
    )

    private fun learnedHeavyLiveFor(streamInfo: StreamInfo): Boolean {
        val id = mediaSourceFactory.compatibilityMediaIdFor(streamInfo)
        return if (id == sessionHeavyPinId) sessionHeavyPin else liveHeavyChannelStore.isHeavy(id)
    }

    /** Learns, per channel, whether live HLS is heavy (UHD / high bitrate). 1 s tick, main thread. */
    private fun learnLiveHeavyChannel(stats: PlayerStats) {
        val streamInfo = lastStreamInfo ?: return
        val mediaId = lastMediaId ?: return
        if (currentResolvedStreamType != ResolvedStreamType.HLS || !isCurrentStreamLive() ||
            _playbackState.value != PlaybackState.READY || !_isPlaying.value ||
            constrainResolutionForMultiView || isPlayingTimeshiftSnapshot ||
            activeLiveTimeshiftStreamInfo != null || streamInfo.drmInfo != null
        ) return
        heavyLearnPlaybackSeconds++
        val remembered = liveHeavyChannelStore.isHeavy(mediaId)
        val height = exoPlayer?.videoFormat?.height?.takeIf { it > 0 } ?: stats.height
        val mediaBitrate = heavyLearnMediaBitrate.bitrateBps
        when (LiveHeavyChannelClassifier.decide(heavyLearnPlaybackSeconds, height, mediaBitrate, remembered)) {
            LiveHeavyChannelClassifier.Decision.MARK_HEAVY -> if (!heavyLearnMarkedThisSession) {
                heavyLearnMarkedThisSession = true
                liveHeavyChannelStore.markHeavy(mediaId)
                Log.i(TAG, "live-heavy marked mediaId=$mediaId height=$height mediaBitrateBps=$mediaBitrate")
            }
            LiveHeavyChannelClassifier.Decision.CLEAR_HEAVY -> if (!heavyLearnClearedThisSession) {
                heavyLearnClearedThisSession = true
                liveHeavyChannelStore.clearHeavy(mediaId)
                Log.i(TAG, "live-heavy cleared mediaId=$mediaId height=$height mediaBitrateBps=$mediaBitrate")
            }
            LiveHeavyChannelClassifier.Decision.NONE -> Unit
        }
    }
    private var preloadWindowManager: Media3PreloadWindowManager? = null
    private var stallDetectorHadVideoOutput = true
    private var videoStallNetworkWaitLogged = false
    private var pendingPreloadWindow: PlayerPreloadWindow? = null
    private val compatibilityProfile: PlaybackCompatibilityProfile = DefaultPlaybackCompatibilityProfile
    private val audioDecoderPreferencePolicy = DefaultDecoderPreferencePolicy()
    private val videoDecoderPreferencePolicy = DefaultDecoderPreferencePolicy()
    private val videoStallDetector = VideoStallDetector()
    private val liveVideoStallRecovery = LiveVideoStallRecovery()
    private val liveRecoveryBudgetRefill = LiveRecoveryBudgetRefill()
    private val adaptiveDecodePressurePolicy = AdaptiveDecodePressurePolicy()
    private val adaptiveDecodePressureTracks = AdaptiveDecodePressureTracks()
    // All reads/writes on Dispatchers.Main.immediate (engine scope).
    @get:MainThread private var activeLiveTimeshiftStreamInfo: StreamInfo? = null
    @get:MainThread private var activeLiveTimeshiftChannelKey: String? = null
    @get:MainThread private var isPlayingTimeshiftSnapshot: Boolean = false
    private var pendingTimeshiftSeekMs: Long? = null
    private var pendingTimeshiftSeekToEnd: Boolean = false
    private var pendingTimeshiftAutoPlay: Boolean = false
    @get:MainThread private var activeTimeshiftSnapshot: LiveTimeshiftSnapshot? = null
    /** Bumped whenever snapshot playback is abandoned; stale snapshot switches are dropped. */
    @get:MainThread private var timeshiftTransitionGeneration: Long = 0L

    private data class PendingLearnedAudioFallback(
        val mediaId: String,
        val streamType: String,
        val audioMimeTypes: List<String>,
        val detail: String?
    )

    init {
        startEngineCollectors()
    }

    private fun clearAdaptiveDecodePressure() {
        adaptiveDecodePressurePolicy.reset()
        decoderPressureMaxHeight = null
        decoderPressureMaxBitrate = null
        exoPlayer?.let { player ->
            val parameters = adaptiveDecodePressureTracks.clear(player.trackSelectionParameters)
            if (parameters != player.trackSelectionParameters) player.trackSelectionParameters = parameters
        }
    }

    private fun updateAdaptiveDecodePressure(timeMs: Long) {
        val player = exoPlayer ?: return
        val adaptive = currentResolvedStreamType in setOf(
            ResolvedStreamType.HLS, ResolvedStreamType.DASH, ResolvedStreamType.SMOOTH_STREAMING
        )
        val format = player.videoFormat
        val context = if (adaptive) adaptiveDecodePressureTracks.context(
            player.currentTracks, format, player.trackSelectionParameters, trackController.isVideoAutoSelected
        ) else null
        val counters = player.videoDecoderCounters
        if (context == null || counters == null || format == null) {
            clearAdaptiveDecodePressure()
            return
        }
        counters.ensureUpdated()
        val change = adaptiveDecodePressurePolicy.observe(DecodePressureSample(
            timeMs = timeMs, groupKey = context.group, eligible = true,
            readyAndPlaying = player.isPlaying && player.playbackState == Player.STATE_READY &&
                !shouldDeferAppStallRecovery(currentRetryPolicy?.hasPendingLoadRecovery == true, retryJob?.isActive == true),
            bufferedMs = player.totalBufferedDuration,
            rendered = counters.renderedOutputBufferCount, dropped = counters.droppedBufferCount,
            height = format.height, bitrate = format.bitrate, renditions = context.renditions
        )) ?: return
        val parameters = adaptiveDecodePressureTracks.constrain(player.trackSelectionParameters, context, change.maxHeight, change.maxBitrate ?: Int.MAX_VALUE)
        decoderPressureMaxHeight = change.maxHeight
        decoderPressureMaxBitrate = change.maxHeight?.let { change.maxBitrate }
        if (parameters != player.trackSelectionParameters) player.trackSelectionParameters = parameters
        if (Log.isLoggable(PLAYBACK_PERF_TAG, Log.DEBUG)) {
            Log.d(PLAYBACK_PERF_TAG, "decode-pressure maxHeight=${change.maxHeight ?: "auto"} " +
                "restorationStableMs=${change.restorationStableMs ?: "n/a"} " +
                "drops=${counters.droppedBufferCount} rendered=${counters.renderedOutputBufferCount}")
        }
    }

    private fun startEngineCollectors() {
        if (isDisposed) return
        scope.launch {
            liveTimeshiftManager.state.collectLatest {
                syncTimeshiftState()
            }
        }
        scope.launch {
            runGuardedTickLoop(
                intervalMs = 1_000L,
                onError = { Log.e(TAG, "watchdog-tick failed (${it::class.java.name}); loop continues", it) }
            ) { watchdogTick() }
        }
    }

    /** One iteration of the 1 s watchdog; `return` here is the old loop `continue`. Main thread only. */
    private fun watchdogTick() {
        val stats = _playerStats.value
        learnLiveHeavyChannel(stats)
        updateAdaptiveDecodePressure(SystemClock.elapsedRealtime())
        updateForegroundPreloadPriority()
        if (lastStreamInfo != null && Log.isLoggable(PLAYBACK_PERF_TAG, Log.DEBUG)) {
            Log.d(
                PLAYBACK_PERF_TAG,
                "mediaId=${lastMediaId.orEmpty()} " +
                    "type=$currentResolvedStreamType state=${_playbackState.value} " +
                    "bufferMs=${stats.bufferedDurationMs} rebuffers=${stats.rebufferCount} " +
                    "deliveredBps=${stats.measuredBitrate} estimateBps=${stats.bandwidthEstimate} " +
                    "selectedBps=${stats.videoBitrate} size=${stats.width}x${stats.height} " +
                    "drops=${stats.droppedFrames} decoder=$selectedVideoDecoderName " +
                    "policy=${currentBufferPolicyLabel.orEmpty()}"
            )
        }
        val liveStream = isCurrentStreamLive()
        val selectedVideo = exoPlayer?.currentTracks?.isTypeSelected(C.TRACK_TYPE_VIDEO) == true
        val effectivePlaybackStarted = isEffectivelyPlaybackStarted()
        val startupPlayer = exoPlayer
        if (liveMpegTsEndRecovery.isPending) {
            when (liveMpegTsEndRecovery.evaluate(
                nowMs = SystemClock.elapsedRealtime(),
                canResume = lastStreamInfo != null && startupPlayer?.playWhenReady == true &&
                    viewBinder.hasUsableVideoOutput(startupPlayer),
                hasActiveTransfers = mediaSourceFactory.hasActiveNetworkTransfers
            )) {
                StartupRefreshGate.Action.READY -> {
                    Log.i(TAG, "live-ts-end transfers-drained refresh=1")
                    lastStreamInfo?.let { prepareInternal(it, true, null, true) }
                }
                StartupRefreshGate.Action.GIVE_UP -> {
                    Log.w(TAG, "live-ts-end refresh-abandoned reason=transfers-not-drained")
                    _isPlaying.value = false
                    _playbackState.value = PlaybackState.ENDED
                    audioFocusController.onPauseOrStop()
                    com.streamvault.domain.sync.AutomaticSyncActivity.stopped(this@Media3PlayerEngine)
                }
                StartupRefreshGate.Action.WAIT -> Unit
            }
            return
        }
        if (startupRefreshGate.isPending) {
            val gateAction = startupRefreshGate.evaluate(
                nowMs = SystemClock.elapsedRealtime(),
                canResume = lastStreamInfo != null && startupPlayer?.playWhenReady == true &&
                    viewBinder.hasUsableVideoOutput(startupPlayer),
                hasActiveTransfers = mediaSourceFactory.hasActiveNetworkTransfers
            )
            if (gateAction == StartupRefreshGate.Action.READY) {
                Log.i(TAG, "startup-watchdog transfers-drained")
                lastStreamInfo?.let { prepareInternal(it, true, null, true) }
            } else if (gateAction == StartupRefreshGate.Action.GIVE_UP) {
                handleStartupWatchdog(LiveStartupWatchdog.Action.GIVE_UP)
            }
            return
        }
        val startupAction = liveStartupWatchdog.evaluate(
            nowMs = SystemClock.elapsedRealtime(),
            eligible = liveStream && !startupTimedOut && lastStreamInfo != null &&
                lastStreamInfo?.drmInfo == null && currentResolvedStreamType != ResolvedStreamType.RTSP &&
                _playbackState.value in setOf(PlaybackState.BUFFERING, PlaybackState.READY) &&
                startupPlayer?.playWhenReady == true &&
                !isPlayingTimeshiftSnapshot && activeLiveTimeshiftStreamInfo == null &&
                viewBinder.hasUsableVideoOutput(startupPlayer) &&
                currentRetryPolicy?.hasPendingLoadRecovery != true && retryJob?.isActive != true,
            firstVideoFrameRendered = hasRenderedFirstVideoFrame,
            audioOnlyPlaying = !selectedVideo && _isPlaying.value,
            bufferedDurationMs = stats.bufferedDurationMs,
            sourceRetryAlreadyUsed = retryAttempt > 0
        )
        if (startupAction != LiveStartupWatchdog.Action.NONE) {
            handleStartupWatchdog(startupAction)
            return
        }
        val liveBufferingRecoveryEligible = liveStream && effectivePlaybackStarted
        val appStallRecoveryDeferred = shouldDeferAppStallRecovery(
            activeMediaLoadRetry = currentRetryPolicy?.hasPendingLoadRecovery == true,
            sourceRetryPending = retryJob?.isActive == true
        )
        // Frame-metadata callbacks do not fire without a usable surface, so READY-state
        // (frame-silence based) stall detection must not run while video output is absent.
        // Re-arm the detector when the surface comes back so stale frame times don't trip it.
        val hasVideoOutput = viewBinder.hasUsableVideoOutput(exoPlayer)
        if (hasVideoOutput && !stallDetectorHadVideoOutput) {
            videoStallDetector.reset()
        }
        stallDetectorHadVideoOutput = hasVideoOutput
        val stalled = videoStallDetector.shouldReportStall(
            playbackState = _playbackState.value,
            isPlaying = _isPlaying.value,
            playbackStarted = effectivePlaybackStarted,
            currentPositionMs = _currentPosition.value,
            bufferedDurationMs = stats.bufferedDurationMs,
            playWhenReady = exoPlayer?.playWhenReady == true,
            recoverBufferingStalls = liveBufferingRecoveryEligible && !appStallRecoveryDeferred,
            recoverReadyStalls = liveStream && selectedVideo && hasVideoOutput && !appStallRecoveryDeferred &&
                shouldRecoverReadyStalls(currentResolvedStreamType),
            recoverPositionAdvancingReadyStalls =
                liveStream && selectedVideo && !appStallRecoveryDeferred && shouldRecoverPositionAdvancingReadyStalls(
                    currentResolvedStreamType,
                    lastStreamInfo?.playbackContentKind ?: PlaybackContentKind.UNKNOWN
                ),
            recoverFrameSilentReadyStalls =
                liveStream && selectedVideo && !appStallRecoveryDeferred && shouldRecoverFrameSilentReadyStalls(
                    currentResolvedStreamType,
                    lastStreamInfo?.playbackContentKind ?: PlaybackContentKind.UNKNOWN
                ),
            // Track refill during grace without consuming an unhandled stall event.
            deferReporting = shouldIgnoreLiveHlsStartupStall()
        )
        val waitingForInput = videoStallDetector.isWaitingForInput
        if (waitingForInput != videoStallNetworkWaitLogged) {
            videoStallNetworkWaitLogged = waitingForInput
            Log.i(
                TAG,
                "video-stall-check network-wait=$waitingForInput bufferMs=${stats.bufferedDurationMs} " +
                    "loading=${exoPlayer?.isLoading} frameAgoMs=${videoStallDetector.lastVideoFrameAgoMs()}"
            )
        }
        val qualityPolicy = trackController.qualityPolicySnapshot(
            constrainResolutionForMultiView = constrainResolutionForMultiView,
            compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
        )
        val videoRenditionCount = trackController.availableVideoTracks.value
            .count { it.id != PLAYER_TRACK_AUTO_ID }
        val renditionCapability = when {
            currentResolvedStreamType in setOf(
                ResolvedStreamType.HLS,
                ResolvedStreamType.DASH,
                ResolvedStreamType.SMOOTH_STREAMING
            ) && videoRenditionCount > 1 -> VideoRenditionCapability.ADAPTIVE_RENDITIONS
            currentResolvedStreamType in setOf(
                ResolvedStreamType.PROGRESSIVE,
                ResolvedStreamType.MPEG_TS_LIVE,
                ResolvedStreamType.RTSP
            ) -> VideoRenditionCapability.SINGLE_RENDITION
            videoRenditionCount == 1 -> VideoRenditionCapability.SINGLE_RENDITION
            else -> VideoRenditionCapability.UNKNOWN
        }
        _playerStats.value = _playerStats.value.copy(
            lastVideoFrameAgoMs = videoStallDetector.lastVideoFrameAgoMs(),
            videoStallCount = videoStallCount,
            videoDecoderName = selectedVideoDecoderName,
            audioDecoderName = selectedAudioDecoderName,
            ffmpegAvailable = ffmpegAvailability.available,
            ffmpegVersion = ffmpegAvailability.version,
            audioOutputPath = audioOutputPath,
            compatibilityDecisionSource = compatibilityDecisionSource,
            activeDecoderPolicy = activeDecoderPolicySummary(),
            renderSurfaceType = _renderSurfaceType.value.name,
            audioVideoSyncEnabled = _audioVideoSyncEnabled.value,
            audioVideoSyncSinkActive = audioVideoSyncSinkActive,
            qualityLimitHeight = qualityPolicy.limit.maxVideoHeight,
            qualityLimitBitrateBps = qualityPolicy.limit.maxVideoBitrateBps,
            qualityPolicySources = qualityPolicy.constraints
                .filter { it.limit.maxVideoHeight != null || it.limit.maxVideoBitrateBps != null }
                .map { it.source }
                .toSet(),
            decoderPressureHeight = decoderPressureMaxHeight,
            decoderPressureBitrateBps = decoderPressureMaxBitrate,
            videoRenditionCapability = renditionCapability,
            isTimeshiftPlayback = activeLiveTimeshiftStreamInfo != null || isPlayingTimeshiftSnapshot,
            isVideoTrackFixed = !trackController.isVideoAutoSelected
        )
        if (shouldRefreshPlaybackSupportSnapshot()) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastPlaybackSupportSnapshotAtMs >= 30_000L) {
                lastPlaybackSupportSnapshotAtMs = now
                val snapshot = buildPlaybackSupportSnapshot()
                playbackSupportSnapshotStore.write(snapshot)
            }
        }
        if (shouldFallbackTextureViewBeforeFirstFrame(stats)) {
            fallbackTextureViewSurface("NO_FIRST_FRAME")
            return
        }
        refillLiveRecoveryBudgets(
            liveStream = liveStream,
            selectedVideo = selectedVideo,
            stalled = stalled,
            appStallRecoveryDeferred = appStallRecoveryDeferred
        )
        if (stalled) {
            handleVideoStall()
        }
        evaluateAudioPathWatchdog(appStallRecoveryDeferred)
    }

    override fun prepare(streamInfo: StreamInfo) {
        if (ensureNotDisposed("prepare")) return
        com.streamvault.domain.sync.AutomaticSyncActivity.started(this, streamInfo.livePlaybackIdentity?.providerId)
        if (_subtitleOffsetMs.value != 0) {
            _subtitleOffsetMs.value = 0
            subtitleOffsetUs.set(0L)
        }
        if (!vodTrackPreferencesConfiguredForNextPrepare) {
            trackController.setVodTrackPreferences(exoPlayer, null)
        }
        vodTrackPreferencesConfiguredForNextPrepare = false
        // An explicit prepare replaces any timeshift snapshot; never let a stale snapshot switch win.
        clearTimeshiftSnapshotPlayback()
        prepareInternal(streamInfo = streamInfo, preserveRetryState = false, seekPositionMs = null, autoPlay = true)
    }

    private fun withSubtitleOffset(
        mediaSource: androidx.media3.exoplayer.source.MediaSource
    ): androidx.media3.exoplayer.source.MediaSource = SubtitleOffsetMediaSource(mediaSource) {
        subtitleOffsetUs.get()
    }

    override fun renewStreamUrl(streamInfo: StreamInfo) {
        if (ensureNotDisposed("renewStreamUrl")) return
        val player = exoPlayer ?: return
        retryJob?.cancel()
        retryJob = null
        clearSourceRetryActions()
        retryGeneration++
        pendingRetrySeekPositionOverrideMs = null
        _retryStatus.value = null
        val playbackPlan = buildPlaybackPreparationPlan(
            streamInfo = streamInfo,
            preload = false,
            playbackStarted = { isEffectivelyPlaybackStarted() }
        )

        lastStreamInfo = streamInfo
        if (activeLiveTimeshiftStreamInfo != null && !isPlayingTimeshiftSnapshot) {
            // Keep "go live" and the MPEG-TS byte-tap capture on the renewed live URL.
            activeLiveTimeshiftStreamInfo = streamInfo
            liveTimeshiftManager.updatePlaybackSource(streamInfo)
        }
        lastMediaId = mediaSourceFactory.compatibilityMediaIdFor(streamInfo)
        currentResolvedStreamType = playbackPlan.resolvedStreamType
        currentTimeoutProfile = playbackPlan.timeoutProfile
        currentRetryContext = playbackPlan.retryContext
        currentRetryPolicy = playbackPlan.retryPolicy
        publishLivePlaybackSession(streamInfo)
        retryAttempt = 0
        _retryStatus.value = null
        playbackStarted = false
        liveBufferingRecoveryArmed = false
        playbackStartedRecoveryArmed = false

        val mediaSource = mediaSourceFactory.create(
            streamInfo = streamInfo,
            resolvedStreamType = currentResolvedStreamType,
            retryPolicy = playbackPlan.retryPolicy,
            vodHttpProtocolMode = requestedVodHttpProtocolMode,
            preload = false
        ).second
        startupTimedOut = false
        hasRenderedFirstVideoFrame = false
        prepareStartMs = SystemClock.elapsedRealtime()
        liveStartupWatchdog.reset(preserveEpisode = true)
        startupRefreshGate.clear()
        liveMpegTsEndRecovery.reset(preserveAttempt = true)

        val mediaSourceWithExternalSubtitle = activeExternalSubtitle
            ?.takeIf { it.mediaId == lastMediaId }
            ?.let { activeSubtitle ->
                trackController.requestExternalSubtitleAutoSelect(activeSubtitle.source)
                mergeExternalSubtitleMediaSource(mediaSource, activeSubtitle)
            }
            ?: mediaSource
        // Live renewals rejoin the live edge: the old window position may not exist in the new playlist.
        val keepPosition = currentStreamPreservesPositionOnReprepare()
        player.setMediaSource(
            withSubtitleOffset(mediaSourceWithExternalSubtitle),
            /* resetPosition= */ !keepPosition
        )
        player.prepare()

        Log.i(
            TAG,
            "renew-url resolvedStreamType=$currentResolvedStreamType target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
        )
    }

    /**
     * Focus loss or denial leaves playback paused; remember whether playback was wanted so a later
     * regain (or an unmute that re-acquires focus) resumes it without overriding a user pause.
     */
    private var focusLossResumeIntent = false

    /** A play request was refused focus: keep the intent so an unmute or regain can resume it. */
    private fun notifyAudioFocusDenied() {
        focusLossResumeIntent = true
        _audioFocusDenied.tryEmit(Unit)
    }

    /**
     * Whether the engine wants to be playing, independent of the raw `playWhenReady`, which is
     * temporarily false under a transient focus loss/denial.
     */
    private fun enginePlayIntent(): Boolean = when {
        focusLossResumeIntent -> true
        else -> exoPlayer?.playWhenReady == true
    }

    private fun applyFocusDrivenPlayWhenReady(playWhenReady: Boolean) {
        if (!playWhenReady) {
            focusLossResumeIntent = exoPlayer?.playWhenReady == true
        }
        exoPlayer?.playWhenReady = playWhenReady
    }

    /** Focus regained (or unmute re-acquired it): resume only if the engine would have played. */
    internal fun resumeFromAudioFocus() {
        val wanted = focusLossResumeIntent
        focusLossResumeIntent = false
        if (!wanted) return
        val player = exoPlayer ?: return
        if (!player.playWhenReady) {
            player.playWhenReady = true
            syncTimeshiftState()
        }
    }

    override fun play() {
        if (exoPlayer != null && lastStreamInfo != null) com.streamvault.domain.sync.AutomaticSyncActivity.started(this, lastStreamInfo?.livePlaybackIdentity?.providerId)
        if (audioFocusController.requestAudioFocusIfNeeded()) {
            exoPlayer?.playWhenReady = true
            val deferredRetry = deferredSourceRetryAction
            deferredSourceRetryAction = null
            val streamForRestart = lastStreamInfo
            if (deferredRetry != null && exoPlayer?.playbackState == Player.STATE_IDLE) {
                // pause() cancelled a pending source retry after an error left the player IDLE.
                deferredRetry()
            } else if (
                streamForRestart != null &&
                shouldRestartAfterFatalError(
                    playerHasError = exoPlayer?.playerError != null,
                    engineStateIsError = _playbackState.value == PlaybackState.ERROR,
                    playerIdle = exoPlayer?.playbackState == Player.STATE_IDLE,
                    retryPending = retryJob?.isActive == true
                )
            ) {
                // Fatal error left ExoPlayer IDLE; setting playWhenReady alone would do nothing.
                Log.i(TAG, "play after fatal error: re-preparing")
                prepareInternal(
                    streamInfo = streamForRestart,
                    preserveRetryState = false,
                    seekPositionMs = null,
                    autoPlay = true
                )
            }
            syncTimeshiftState()
        } else {
            notifyAudioFocusDenied()
        }
    }

    override fun pause() {
        liveStartupWatchdog.pauseClock()
        startupRefreshGate.pauseClock()
        liveMpegTsEndRecovery.pauseClock()
        if (retryJob?.isActive == true && pendingSourceRetryAction != null) {
            // Do not restart in the background; play() runs this retry instead.
            deferredSourceRetryAction = pendingSourceRetryAction
            _retryStatus.value = null
        }
        retryJob?.cancel()
        retryJob = null
        pendingSourceRetryAction = null
        exoPlayer?.playWhenReady = false
        focusLossResumeIntent = false
        audioFocusController.onPauseOrStop()
    }

    override fun stop() {
        livePlaybackSessionRegistry?.clear(this)
        startupTimedOut = false
        liveStartupWatchdog.reset()
        startupRefreshGate.clear()
        liveMpegTsEndRecovery.reset()
        viewBinder.clearDisplayFrameRateDeferred()
        com.streamvault.domain.sync.AutomaticSyncActivity.stopped(this)
        clearAdaptiveDecodePressure()
        retryJob?.cancel()
        retryJob = null
        clearSourceRetryActions()
        retryGeneration++
        _playbackQualityNotice.value = null
        pendingRetrySeekPositionOverrideMs = null
        _retryStatus.value = null
        // The caller is tearing down or switching content: a later stopLiveTimeshift() must not
        // treat the stopped snapshot as something to hand back to live.
        clearTimeshiftSnapshotPlayback()
        exoPlayer?.stop()
        _playbackState.value = PlaybackState.IDLE
        _isPlaying.value = false
        _mediaTitle.value = null
        _chapters.value = emptyList()
        lastStreamInfo = null
        lastMediaId = null
        playbackStarted = false
        hasRenderedFirstVideoFrame = false
        setInjectedSubtitleText(null)
        statsCollector.stop()
        statsCollector.reset()
        bufferingTracker.reset()
        audioFocusController.onPauseOrStop()
    }

    override fun seekTo(positionMs: Long) {
        adaptiveDecodePressurePolicy.discontinuity()
        if (activeLiveTimeshiftStreamInfo != null && !isPlayingTimeshiftSnapshot && _timeshiftState.value.supported) {
            switchToTimeshiftSnapshot(positionMs = positionMs.coerceAtLeast(0L), autoPlay = true)
            return
        }
        if (_retryStatus.value != null) {
            pendingRetrySeekPositionOverrideMs = positionMs.coerceAtLeast(0L)
        }
        exoPlayer?.seekTo(positionMs)
    }

    override fun seekForward(ms: Long) {
        if (isPlayingTimeshiftSnapshot) {
            exoPlayer?.let { player ->
                val duration = player.duration
                if (duration != C.TIME_UNSET && player.currentPosition + ms >= duration) {
                    seekToLiveEdge()
                    return
                }
                val newPosition = if (duration != C.TIME_UNSET) {
                    (player.currentPosition + ms).coerceAtMost(duration)
                } else {
                    player.currentPosition + ms
                }
                player.seekTo(newPosition)
            }
            return
        }
        exoPlayer?.let { player ->
            val duration = player.duration
            val newPosition = if (duration != C.TIME_UNSET) {
                (player.currentPosition + ms).coerceAtMost(duration)
            } else {
                player.currentPosition + ms
            }
            player.seekTo(newPosition)
        }
    }

    override fun seekBackward(ms: Long) {
        if (activeLiveTimeshiftStreamInfo != null && !isPlayingTimeshiftSnapshot && _timeshiftState.value.supported) {
            val liveEdge = _timeshiftState.value.liveEdgePositionMs
            val target = (liveEdge - ms).coerceAtLeast(0L)
            switchToTimeshiftSnapshot(positionMs = target, autoPlay = true)
            return
        }
        exoPlayer?.let { player ->
            player.seekTo((player.currentPosition - ms).coerceAtLeast(0L))
        }
    }

    override fun setDecoderModes(audioMode: DecoderMode, videoMode: DecoderMode) {
        if (requestedAudioDecoderMode == audioMode && requestedVideoDecoderMode == videoMode) return
        requestedAudioDecoderMode = audioMode
        requestedVideoDecoderMode = videoMode
        lastStreamInfo?.let { streamInfo ->
            val wasPlaying = exoPlayer?.playWhenReady == true
            val position = exoPlayer?.currentPosition
            prepareInternal(streamInfo, preserveRetryState = false, seekPositionMs = position, autoPlay = wasPlaying)
        }
    }

    override fun setPlaybackBufferMode(mode: PlaybackBufferMode) {
        if (requestedPlaybackBufferMode == mode) return
        val previousMode = requestedPlaybackBufferMode
        requestedPlaybackBufferMode = mode
        lastStreamInfo?.let { streamInfo ->
            val wasPlaying = exoPlayer?.playWhenReady == true
            val targetChanged = mediaSourceFactory.liveTargetOffsetMsFor(
                streamInfo, currentResolvedStreamType, previousMode
            ) != mediaSourceFactory.liveTargetOffsetMsFor(streamInfo, currentResolvedStreamType, mode)
            // Preserving the old live position would override the new target in Media3's
            // speed controller. Rejoin its default position when the user changes that target.
            val position = exoPlayer?.currentPosition.takeUnless { targetChanged }
            prepareInternal(streamInfo, preserveRetryState = false, seekPositionMs = position, autoPlay = wasPlaying)
        }
    }

    override fun setSurfaceMode(mode: PlayerSurfaceMode) {
        if (requestedSurfaceMode == mode) return
        requestedSurfaceMode = mode
        sessionSurfaceModeOverride = null
        textureViewSessionFallbackAttempted = false
        updateRenderSurfaceForMode()
        lastStreamInfo?.let { streamInfo ->
            val wasPlaying = exoPlayer?.playWhenReady == true
            val position = exoPlayer?.currentPosition
            prepareInternal(streamInfo, preserveRetryState = false, seekPositionMs = position, autoPlay = wasPlaying)
        }
    }

    override fun setVodHttpProtocolMode(mode: VodHttpProtocolMode) {
        if (requestedVodHttpProtocolMode == mode) return
        requestedVodHttpProtocolMode = mode
        lastStreamInfo?.let { streamInfo ->
            val wasPlaying = exoPlayer?.playWhenReady == true
            val position = exoPlayer?.currentPosition
            prepareInternal(streamInfo, preserveRetryState = false, seekPositionMs = position, autoPlay = wasPlaying)
        }
    }

    override fun setMediaSessionEnabled(enabled: Boolean) {
        enableMediaSession = enabled
    }

    override fun setAudioFocusBypassed(bypassed: Boolean) {
        bypassAudioFocus = bypassed
    }

    override fun setResolutionConstrainedForMultiView(constrained: Boolean) {
        if (constrainResolutionForMultiView != constrained) {
            clearAdaptiveDecodePressure()
        }
        constrainResolutionForMultiView = constrained
        playbackLoadControl?.setMultiview(constrained)
        exoPlayer?.let { player ->
            trackController.applyVideoQualityParameters(
                player = player,
                constrainResolutionForMultiView = constrained,
                compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
            )
        }
        refreshPlaybackQualityNotice()
        updatePreloadQualityPolicy()
        logQualityPolicy("multiview")
    }

    override fun setFastRetryOnTransientFailures(enabled: Boolean) {
        fastRetryOnTransientFailures = enabled
    }

    override fun setVolume(volume: Float) {
        audioFocusController.setVolume(volume)
    }

    override fun setMuted(muted: Boolean) {
        audioFocusController.setMuted(muted)
    }

    override fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2f)
        _playbackSpeed.value = clamped
        exoPlayer?.playbackParameters = PlaybackParameters(clamped)
    }

    override fun setAudioVideoSyncEnabled(enabled: Boolean) {
        if (_audioVideoSyncEnabled.value == enabled) return
        _audioVideoSyncEnabled.value = enabled
        if (!enabled) {
            _audioVideoOffsetMs.value = 0
            audioVideoOffsetUs.set(0L)
        }
        val streamInfo = lastStreamInfo ?: return
        val player = exoPlayer ?: return
        val wasPlaying = player.playWhenReady
        val position = player.currentPosition.takeIf { it > 0L }
        prepareInternal(streamInfo, preserveRetryState = true, seekPositionMs = position, autoPlay = wasPlaying)
    }

    override fun setAudioVideoOffsetMs(offsetMs: Int) {
        val clamped = offsetMs.coerceIn(AUDIO_VIDEO_OFFSET_MIN_MS, AUDIO_VIDEO_OFFSET_MAX_MS)
        val effectiveOffset = if (_audioVideoSyncEnabled.value) clamped else 0
        _audioVideoOffsetMs.value = effectiveOffset
        audioVideoOffsetUs.set(effectiveOffset * 1_000L)
    }

    override fun setSubtitleOffsetMs(offsetMs: Int) {
        val clamped = offsetMs.coerceIn(SUBTITLE_OFFSET_MIN_MS, SUBTITLE_OFFSET_MAX_MS)
        if (_subtitleOffsetMs.value == clamped) return
        _subtitleOffsetMs.value = clamped
        subtitleOffsetUs.set(clamped * 1_000L)
        // The flush-by-seek reconnects an unseekable live TS source and overrides the live offset on HLS;
        // on live the next text samples pick up the new offset anyway.
        exoPlayer?.let { player ->
            if (player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive) {
                player.seekTo(player.currentPosition)
            }
        }
    }

    override fun setAudioOutputPreference(preference: AudioOutputPreference) {
        if (audioOutputPreference == preference) return
        audioOutputPreference = preference
        reprepareForAudioConfigChange()
    }

    override fun setForceStereoDownmix(enabled: Boolean) {
        if (forceStereoDownmix == enabled) return
        forceStereoDownmix = enabled
        reprepareForAudioConfigChange()
    }

    override fun blockPassthroughCodec(mimeType: String) {
        val normalized = SelectivePassthroughAudioOutputProvider.normalizeMimeType(mimeType) ?: return
        audioCompatibilityMemoryStore.blockPassthroughMimeType(normalized)
        sessionBlockedPassthroughMimeTypes = sessionBlockedPassthroughMimeTypes + normalized
        audioPathWatchdog.forceLevel2()
        logAudioEvent("OSD_FORCE_PCM")
        reprepareForAudioConfigChange(forceRecreate = true, forceAutoPlay = enginePlayIntent())
    }

    override fun unblockPassthroughCodec(mimeType: String) {
        val related = SelectivePassthroughAudioOutputProvider.unblockRelatedMimeTypes(mimeType)
        if (related.isEmpty()) return
        audioCompatibilityMemoryStore.unblockPassthroughMimeType(mimeType)
        sessionBlockedPassthroughMimeTypes = sessionBlockedPassthroughMimeTypes - related
        audioPathWatchdog.resetToNominal()
        logAudioEvent("OSD_RESET")
        reprepareForAudioConfigChange(forceRecreate = true, forceAutoPlay = enginePlayIntent())
    }

    override fun clearBlockedPassthroughCodecs() {
        audioCompatibilityMemoryStore.clearBlockedPassthroughMimeTypes()
        sessionBlockedPassthroughMimeTypes = emptySet()
        audioPathWatchdog.resetToNominal()
        logAudioEvent("OSD_CLEAR_BLOCKED")
        reprepareForAudioConfigChange(forceRecreate = true, forceAutoPlay = enginePlayIntent())
    }

    private fun reprepareForAudioConfigChange(
        forceRecreate: Boolean = false,
        forceAutoPlay: Boolean = false
    ) {
        val streamInfo = lastStreamInfo ?: return
        val player = exoPlayer ?: return
        val seekPos = player.currentPosition.takeIf { !isCurrentStreamLive() && it > 0L }
        val shouldPlay = if (forceAutoPlay) true else enginePlayIntent()
        if (forceRecreate) {
            recreatePlayer()
        }
        prepareInternal(
            streamInfo = streamInfo,
            preserveRetryState = true,
            seekPositionMs = seekPos,
            autoPlay = shouldPlay
        )
    }

    private fun evaluateAudioPathWatchdog(appStallRecoveryDeferred: Boolean) {
        if (isDisposed || appStallRecoveryDeferred || lastStreamInfo == null) return
        val player = exoPlayer ?: return
        val decision = audioPathWatchdog.evaluate(
            playbackReady = _playbackState.value == PlaybackState.READY,
            isPlaying = _isPlaying.value,
            playWhenReady = player.playWhenReady,
            isMuted = audioFocusController.isMuted.value,
            hasAudioGroupsInMedia = currentMediaHasAudioGroups,
            hasSelectedAudioTrack = currentMediaHasSelectedAudioTrack,
            currentPositionMs = _currentPosition.value,
            bypassAudioFocus = bypassAudioFocus,
            hasAudioFocus = audioFocusController.hasFocus,
            playerVolume = player.volume
        )
        when (decision.action) {
            AudioWatchdogAction.NONE -> Unit
            AudioWatchdogAction.HEAL_FOCUS_AND_VOLUME -> {
                logAudioEvent("WATCHDOG_HEAL", decision.verdict)
                audioFocusController.forceReacquireAudioFocus()
                audioFocusController.reapplyVolume()
            }
            AudioWatchdogAction.ESCALATE_LEVEL_1 -> {
                logAudioEvent("WATCHDOG_ESCALATE_L1", decision.verdict)
                val encodedMimes = audioMimeTypes()
                    .filter { it != MimeTypes.AUDIO_RAW }
                    .mapNotNull(SelectivePassthroughAudioOutputProvider::normalizeMimeType)
                if (encodedMimes.isNotEmpty()) {
                    sessionBlockedPassthroughMimeTypes = sessionBlockedPassthroughMimeTypes + encodedMimes
                }
                reprepareForAudioConfigChange(forceRecreate = true, forceAutoPlay = true)
            }
            AudioWatchdogAction.ESCALATE_LEVEL_2 -> {
                logAudioEvent("WATCHDOG_ESCALATE_L2", decision.verdict)
                val encodedMimes = audioMimeTypes()
                    .filter { it != MimeTypes.AUDIO_RAW }
                    .mapNotNull(SelectivePassthroughAudioOutputProvider::normalizeMimeType)
                if (encodedMimes.isNotEmpty()) {
                    sessionBlockedPassthroughMimeTypes = sessionBlockedPassthroughMimeTypes + encodedMimes
                    if (compatibilityMemoryEnabled) {
                        encodedMimes.forEach(audioCompatibilityMemoryStore::blockPassthroughMimeType)
                    }
                }
                reprepareForAudioConfigChange(forceRecreate = true, forceAutoPlay = true)
            }
        }
    }

    private fun logAudioEvent(
        event: String,
        verdict: AudioWatchdogVerdict = AudioWatchdogVerdict.OK
    ) {
        val caps = audioDeviceCapabilityProber.capabilities.value
        val activeMime = audioMimeTypes().firstOrNull() ?: _playerStats.value.audioCodec
        audioDiagnosticLog.record(
            event = event,
            route = caps.routeKind.name,
            rawPcmCh = caps.rawMaxPcmChannelCount,
            cappedPcmCh = caps.maxPcmChannelCount,
            mode = audioOutputPreference.name,
            mime = activeMime,
            renderer = selectedAudioDecoderName,
            trackConfig = lastAudioTrackConfigSummary,
            sessionId = currentAudioSessionId,
            audioFocus = audioFocusController.hasFocus,
            volume = exoPlayer?.volume ?: audioFocusController.effectiveVolume,
            watchdogVerdict = verdict.name,
            escalationLevel = audioPathWatchdog.escalationLevel.name
        )
    }

    private fun effectiveBlockedPassthroughMimeTypes(): Set<String> =
        audioCompatibilityMemoryStore.blockedPassthroughMimeTypesFlow.value + sessionBlockedPassthroughMimeTypes

    private fun onAudioDeviceCapabilitiesChanged(updated: AudioDeviceCapabilities) {
        if (isDisposed || exoPlayer == null || lastStreamInfo == null) return
        if (updated.routeKind == AudioRouteKind.UNKNOWN) return
        audioPathWatchdog.onRouteChanged()
        logAudioEvent("ROUTE_CHANGE")
        val downmixChanged = StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(
            forceStereoDownmix = forceStereoDownmix,
            capabilities = updated
        ) != playerStereoDownmixActive
        val passthroughChanged = audioOutputPreference == AudioOutputPreference.AUTO &&
            updated.passthroughMimeTypes != playerProbedPassthroughMimeTypes
        if (!downmixChanged && !passthroughChanged) {
            preloadPriorityHandler.removeCallbacks(audioCapabilitiesReprepareRunnable)
            return
        }
        preloadPriorityHandler.removeCallbacks(audioCapabilitiesReprepareRunnable)
        preloadPriorityHandler.post(audioCapabilitiesReprepareRunnable)
    }

    override fun setCompatibilityMemoryEnabled(enabled: Boolean) {
        compatibilityMemoryEnabled = enabled
    }

    override fun clearLearnedPlaybackCompatibility() {
        audioCompatibilityMemoryStore.clear()
        sessionBlockedPassthroughMimeTypes = emptySet()
    }

    @MainThread
    override fun startLiveTimeshift(streamInfo: StreamInfo, channelKey: String, config: TimeshiftConfig) {
        if (ensureNotDisposed("startLiveTimeshift")) return
        activeLiveTimeshiftStreamInfo = streamInfo
        activeLiveTimeshiftChannelKey = channelKey
        scope.launch {
            timeshiftCleanupJob?.join()
            liveTimeshiftManager.startSession(streamInfo, channelKey, config)
            // MPEG-TS capture taps the bytes of the source the player actually prepared.
            lastStreamInfo
                ?.takeIf {
                    !isPlayingTimeshiftSnapshot && it.livePlaybackIdentity != null &&
                        it.livePlaybackIdentity == streamInfo.livePlaybackIdentity
                }
                ?.let(liveTimeshiftManager::updatePlaybackSource)
            syncTimeshiftState()
        }
    }

    /**
     * Detaches local rewind. Every caller is switching content or tearing the screen down, so the
     * previous live item is never re-prepared here (that reconnected the old channel with
     * autoplay after a zap or Back). A snapshot that is still loaded is stopped because its files
     * are about to be deleted. Returning to live is only done by [seekToLiveEdge].
     */
    @MainThread
    override fun stopLiveTimeshift() {
        val wasSnapshot = isPlayingTimeshiftSnapshot
        activeLiveTimeshiftStreamInfo = null
        activeLiveTimeshiftChannelKey = null
        clearTimeshiftSnapshotPlayback()
        if (wasSnapshot) {
            exoPlayer?.stop()
            exoPlayer?.clearMediaItems()
        }
        scope.launch {
            timeshiftCleanupJob?.join()
            liveTimeshiftManager.stopSession()
            syncTimeshiftState()
        }
    }

    @MainThread
    private fun clearTimeshiftSnapshotPlayback() {
        timeshiftTransitionGeneration++
        isPlayingTimeshiftSnapshot = false
        // Before any live re-prepare: HLS rewind capture stops its own provider request now.
        liveTimeshiftManager.setPlayerReadingLive(true)
        activeTimeshiftSnapshot = null
        pendingTimeshiftSeekMs = null
        pendingTimeshiftSeekToEnd = false
        pendingTimeshiftAutoPlay = false
    }

    @MainThread
    override fun seekToLiveEdge() {
        val liveInfo = activeLiveTimeshiftStreamInfo ?: return
        val wasSnapshot = isPlayingTimeshiftSnapshot
        val leftSnapshot = activeTimeshiftSnapshot
        clearTimeshiftSnapshotPlayback()
        if (wasSnapshot) {
            exoPlayer?.stop()
            exoPlayer?.clearMediaItems()
        }
        prepareInternal(liveInfo, preserveRetryState = false, seekPositionMs = null, autoPlay = true)
        syncTimeshiftState()
        if (wasSnapshot) {
            scope.launch {
                // The player no longer reads the snapshot: unpin its chunks so pruning can delete them.
                leftSnapshot?.let { liveTimeshiftManager.retireSnapshot(it) }
                liveTimeshiftManager.releaseRetiredSnapshots()
            }
        }
    }

    override fun pauseTimeshift() {
        // Pause at once; the snapshot (if any media is buffered yet) replaces live once it is cut.
        exoPlayer?.playWhenReady = false
        audioFocusController.onPauseOrStop()
        if (activeLiveTimeshiftStreamInfo != null && !isPlayingTimeshiftSnapshot && _timeshiftState.value.supported) {
            switchToTimeshiftSnapshot(positionMs = null, autoPlay = false, seekToEnd = true)
            return
        }
        syncTimeshiftState()
    }

    override fun resumeTimeshift() {
        if (isPlayingTimeshiftSnapshot) {
            if (exoPlayer?.playbackState == Player.STATE_ENDED) {
                continueAfterTimeshiftSnapshotEnded()
            } else {
                // Plays on from the paused position; reaching the snapshot end continues below.
                play()
            }
            return
        }
        seekToLiveEdge()
    }

    /**
     * A snapshot is a static copy of the buffer. When playback reaches its end, continue in a
     * fresh snapshot from the same captured position if more media arrived meanwhile, otherwise
     * hand playback back to the live source instead of stopping.
     */
    @MainThread
    private fun continueAfterTimeshiftSnapshotEnded() {
        when (val action = resolveTimeshiftSnapshotEnd(activeTimeshiftSnapshot, liveTimeshiftManager.capturedTotalMs())) {
            is TimeshiftSnapshotEndAction.ContinueInFreshSnapshot -> {
                // Only the latest continuation may switch (ENDED plus a play press must not double-prepare).
                timeshiftTransitionGeneration++
                _playbackState.value = PlaybackState.BUFFERING
                switchToTimeshiftSnapshot(
                    positionMs = null,
                    autoPlay = true,
                    positionForSnapshot = { snapshot -> snapshot.snapshotPositionFor(action.capturedPositionMs) },
                    onSnapshotUnavailable = { seekToLiveEdge() }
                )
            }
            TimeshiftSnapshotEndAction.ReturnToLive -> seekToLiveEdge()
        }
    }

    override fun setPreferredAudioLanguage(languageTag: String?) {
        trackController.setPreferredAudioLanguage(exoPlayer, languageTag)
    }

    override fun setPinnedSubtitleLanguages(languages: List<String>) {
        trackController.setPinnedSubtitleLanguages(languages)
    }

    override fun setVodTrackPreferences(preferences: VodTrackPreferences?) {
        vodTrackPreferencesConfiguredForNextPrepare = true
        trackController.setVodTrackPreferences(exoPlayer, preferences)
    }

    override fun setSubtitleStyle(style: PlayerSubtitleStyle) {
        subtitleStyleController.updateStyle(style)
        viewBinder.reapplyStyle()
    }

    override fun setNetworkQualityPreferences(wifiMaxHeight: Int?, ethernetMaxHeight: Int?) {
        if (!trackController.setNetworkQualityPreferences(wifiMaxHeight, ethernetMaxHeight)) return
        clearAdaptiveDecodePressure()
        exoPlayer?.let { player ->
            trackController.applyVideoQualityParameters(
                player = player,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
            )
        }
        refreshPlaybackQualityNotice()
        updatePreloadQualityPolicy()
        logQualityPolicy("global-preferences")
    }

    override fun setPlaybackQualityPreferences(preferences: com.streamvault.domain.settings.PlaybackQualityPreferences) {
        if (!trackController.setPlaybackQualityPreferences(preferences)) return
        clearAdaptiveDecodePressure()
        exoPlayer?.let { player ->
            trackController.applyVideoQualityParameters(
                player = player,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
            )
        }
        refreshPlaybackQualityNotice()
        updatePreloadQualityPolicy()
        logQualityPolicy("global-preferences")
    }

    override fun setScopedPlaybackQualityPreferences(
        providerDefault: com.streamvault.domain.settings.ScopedPlaybackQualityPreference?,
        contentPreference: com.streamvault.domain.settings.ScopedPlaybackQualityPreference?,
        temporarySelection: com.streamvault.domain.settings.ScopedPlaybackQualityPreference?
    ) {
        if (!trackController.setScopedPlaybackQualityPreferences(providerDefault, contentPreference, temporarySelection)) return
        clearAdaptiveDecodePressure()
        exoPlayer?.let { player ->
            trackController.applyVideoQualityParameters(
                player = player,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
            )
        }
        refreshPlaybackQualityNotice()
        updatePreloadQualityPolicy()
        logQualityPolicy("scoped-preferences")
    }

    override fun selectAudioTrack(trackId: String) {
        exoPlayer?.let { trackController.selectAudioTrack(it, trackId) }
    }

    override fun selectVideoTrack(trackId: String) {
        trySelectVideoTrack(trackId)
    }

    override fun trySelectVideoTrack(trackId: String): Boolean {
        val player = exoPlayer ?: return false
        val compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
        if (!trackController.canSelectVideoTrack(
                player = player,
                trackId = trackId,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = compatibilityMode
            )
        ) return false

        clearAdaptiveDecodePressure()
        if (!trackController.selectVideoTrack(
                player = player,
                trackId = trackId,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = compatibilityMode
            )
        ) return false

        if (trackId == PLAYER_TRACK_AUTO_ID) {
            trackController.applyVideoQualityParameters(
                player = player,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = compatibilityMode
            )
            updatePreloadQualityPolicy()
        }
        refreshPlaybackQualityNotice()
        return true
    }

    override fun currentHlsSegmentContainer(): HlsSegmentContainer? =
        (exoPlayer?.currentManifest as? androidx.media3.exoplayer.hls.HlsManifest)?.segmentContainer()

    override fun currentExternalSubtitle(): PlayerExternalSubtitle? = activeExternalSubtitle?.let {
        PlayerExternalSubtitle(
            uri = it.uri.toString(),
            language = it.language.takeIf { language -> language.isNotBlank() && language != "und" },
            label = it.label,
            source = it.source
        )
    }

    override fun selectSubtitleTrack(trackId: String?) {
        val selectedSource = trackId?.let { id ->
            trackController.availableSubtitleTracks.value.firstOrNull { it.id == id }?.subtitleSource
        }
        if (trackId == null || selectedSource != activeExternalSubtitle?.source) {
            activeExternalSubtitle = null
        }
        exoPlayer?.let { trackController.selectSubtitleTrack(it, trackId) }
    }

    override fun setInjectedSubtitleText(text: String?) {
        viewBinder.setInjectedSubtitleText(text)
    }

    override fun setLiveAudioTap(tap: LiveAudioTap?) {
        liveAudioTap = tap
    }

    override fun addExternalSubtitle(
        subtitleUri: android.net.Uri,
        language: String,
        label: String?,
        subtitleSource: SubtitleTrackSource?
    ) {
        val player = exoPlayer ?: return
        val streamInfo = lastStreamInfo ?: return
        val retryPolicy = currentRetryPolicy ?: return
        if (isCurrentStreamLive()) {
            // Merging a subtitle source re-prepares, which reconnects the live stream and jumps to the live edge.
            Log.w(TAG, "addExternalSubtitle ignored on live playback")
            return
        }
        val transition = buildExternalSubtitlePlaybackTransition(
            currentPositionMs = player.currentPosition,
            playWhenReady = player.playWhenReady
        )

        val (_, mainMediaSource) = mediaSourceFactory.create(
            streamInfo = streamInfo,
            resolvedStreamType = currentResolvedStreamType,
            retryPolicy = retryPolicy,
            vodHttpProtocolMode = requestedVodHttpProtocolMode,
            preload = false
        )
        val resolvedSubtitleSource = subtitleSource ?: if (label != null) {
            SubtitleTrackSource.DEVICE
        } else {
            SubtitleTrackSource.ONLINE
        }
        val subtitleConfig = buildExternalSubtitleConfiguration(
            subtitleUri = subtitleUri,
            language = language,
            label = label,
            subtitleSource = resolvedSubtitleSource
        )
        val externalSubtitle = ActiveExternalSubtitle(
            uri = subtitleUri,
            language = language,
            label = label,
            source = resolvedSubtitleSource,
            trackId = subtitleConfig.id ?: return,
            mediaId = mediaSourceFactory.compatibilityMediaIdFor(streamInfo)
        )
        val merged = try {
            mergeExternalSubtitleMediaSource(mainMediaSource, externalSubtitle, rethrowFailure = true)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            // Unsupported/invalid subtitle: keep playing the current source untouched.
            Log.w(TAG, "addExternalSubtitle dropped: ${PlaybackLogSanitizer.sanitizeMessage(e.message)}")
            return
        }
        activeExternalSubtitle = externalSubtitle

        player.trackSelectionParameters = player.trackSelectionParameters.withExternalSubtitleEnabled()
        trackController.requestExternalSubtitleAutoSelect(resolvedSubtitleSource)
        player.setMediaSource(withSubtitleOffset(merged), /* resetPosition= */ false)
        player.prepare()
        transition.resumePositionMs.takeIf { it > 0L }?.let(player::seekTo)
        player.playWhenReady = transition.playWhenReady
        Log.i(
            TAG,
            "addExternalSubtitle language=$language " +
                "target=${PlaybackLogSanitizer.sanitizeOrigin(subtitleUri.toString())}"
        )
    }

    private fun mergeExternalSubtitleMediaSource(
        mainMediaSource: androidx.media3.exoplayer.source.MediaSource,
        subtitle: ActiveExternalSubtitle,
        rethrowFailure: Boolean = false
    ): androidx.media3.exoplayer.source.MediaSource {
        return try {
            buildMergedExternalSubtitleSource(mainMediaSource, subtitle)
        } catch (e: Exception) {
            e.rethrowIfCancellation()
            if (rethrowFailure) throw e
            // Subtitle-only failure must not fail the main source: drop the subtitle.
            Log.w(TAG, "external-subtitle dropped: ${PlaybackLogSanitizer.sanitizeMessage(e.message)}")
            activeExternalSubtitle = null
            mainMediaSource
        }
    }

    private fun buildMergedExternalSubtitleSource(
        mainMediaSource: androidx.media3.exoplayer.source.MediaSource,
        subtitle: ActiveExternalSubtitle
    ): androidx.media3.exoplayer.source.MediaSource {
        val subtitleConfiguration = buildExternalSubtitleConfiguration(
            subtitleUri = subtitle.uri,
            language = subtitle.language,
            label = subtitle.label,
            subtitleSource = subtitle.source
        )
        val subtitleMediaSource = buildExternalSubtitleMediaSource(
            dataSourceFactory = androidx.media3.datasource.DefaultDataSource.Factory(context),
            configuration = subtitleConfiguration
        )
        return androidx.media3.exoplayer.source.MergingMediaSource(mainMediaSource, subtitleMediaSource)
    }

    override fun toggleMute() {
        audioFocusController.toggleMute()
    }

    override fun setScrubbingMode(enabled: Boolean) {
        val player = exoPlayer ?: return
        if (enabled) {
            player.setScrubbingModeEnabled(true)
        } else {
            player.setScrubbingModeEnabled(false)
            player.setScrubbingModeParameters(ScrubbingModeParameters.DEFAULT)
        }
    }

    override fun preloadWindow(window: PlayerPreloadWindow) {
        val normalized = normalizePlayerPreloadWindow(window)
        if (normalized.items.isEmpty()) {
            preloadWindowManager?.clearWindow()
            pendingPreloadWindow = null
            Log.i(TAG, "preload-window skipped reason=empty-or-invalid")
            return
        }

        pendingPreloadWindow = normalized
        updateForegroundPreloadPriority()
        preloadWindowManager?.updateWindow(normalized)
        Log.i(
            TAG,
            "preload-window accepted currentIndex=${normalized.currentIndex} " +
                "sourceCount=${normalized.items.size} manager=${preloadWindowManager != null}"
        )
    }

    override fun clearPreloadWindow() {
        preloadWindowManager?.clearWindow()
        pendingPreloadWindow = null
    }

    private fun updateForegroundPreloadPriority() {
        val player = exoPlayer
        preloadWindowManager?.updateForegroundPlayback(
            state = _playbackState.value,
            isPlaying = player?.isPlaying == true,
            bufferedDurationMs = player?.totalBufferedDuration ?: 0L,
            recovering = retryJob?.isActive == true || _retryStatus.value != null ||
                currentRetryPolicy?.hasPendingLoadRecovery == true
        )
    }

    override fun createRenderView(
        context: Context,
        resizeMode: PlayerSurfaceResizeMode,
        surfaceType: PlayerRenderSurfaceType
    ) = viewBinder.createRenderView(context, resizeMode, surfaceType)

    override fun bindRenderView(renderView: android.view.View, resizeMode: PlayerSurfaceResizeMode) {
        if (ensureNotDisposed("bindRenderView")) return
        viewBinder.bind(renderView, getOrCreatePlayer(), resizeMode)
    }

    override fun clearRenderBinding() {
        liveStartupWatchdog.pauseClock()
        startupRefreshGate.pauseClock()
        liveMpegTsEndRecovery.pauseClock()
        viewBinder.attachPlayer(null)
    }

    override fun releaseRenderView(renderView: android.view.View) {
        val hadOutput = viewBinder.hasUsableVideoOutput(exoPlayer)
        viewBinder.release(renderView)
        if (hadOutput && !viewBinder.hasUsableVideoOutput(exoPlayer)) {
            liveStartupWatchdog.pauseClock()
            startupRefreshGate.pauseClock()
            liveMpegTsEndRecovery.pauseClock()
        }
    }

    override fun resetLiveHandoffGrace() {
        if (isDisposed) return
        prepareStartMs = SystemClock.elapsedRealtime()
        videoStallDetector.reset()
        videoStallRecoveryAttempt = 0
        videoStallSafeRecoveryPerformed = false
        liveBufferingRecoveryArmed = false
        playbackStartedRecoveryArmed = false
        retryAttempt = 0
    }

    override fun release() {
        livePlaybackSessionRegistry?.clear(this)
        com.streamvault.domain.sync.AutomaticSyncActivity.stopped(this)
        if (isDisposed) return
        isDisposed = true
        unregisterQualityNetworkCallback()
        audioDeviceCapabilityProber.stop()
        audioPathWatchdog.reset()
        liveTimeshiftManager.detachComponentCallbacks()
        resetEngineState(restartCollectors = false)
    }

    override fun resetForReuse() {
        if (isDisposed) {
            Log.w(TAG, "resetForReuse ignored after terminal release")
            return
        }
        resetEngineState(restartCollectors = true)
    }

    /**
     * Publishes the foreground live request (exact url/headers/transport and stream kind) so a recording
     * of the same channel reads the player's bytes instead of opening another provider connection, and
     * so a recording that already has its own connection to this channel hands it over before we open ours.
     * Called before the media source is built. Non-live playback clears it.
     */
    private fun publishLivePlaybackSession(streamInfo: StreamInfo) {
        val registry = livePlaybackSessionRegistry ?: return
        val identity = streamInfo.livePlaybackIdentity
        if (identity == null || streamInfo.playbackContentKind != PlaybackContentKind.LIVE) {
            registry.clear(this)
            return
        }
        registry.register(
            this,
            LivePlaybackSession(
                identity = identity,
                url = streamInfo.url,
                headers = streamInfo.headers,
                userAgent = streamInfo.userAgent,
                playbackTransportPolicy = streamInfo.playbackTransportPolicy,
                allowInvalidSsl = streamInfo.allowInvalidSsl,
                proxyHost = streamInfo.proxyHost,
                proxyPort = streamInfo.proxyPort,
                streamKind = when (currentResolvedStreamType) {
                    ResolvedStreamType.MPEG_TS_LIVE -> LivePlaybackStreamKind.MPEG_TS
                    ResolvedStreamType.HLS -> LivePlaybackStreamKind.HLS
                    else -> LivePlaybackStreamKind.OTHER
                },
                expirationTime = streamInfo.expirationTime
            )
        )
    }

    private fun resetEngineState(restartCollectors: Boolean) {
        livePlaybackSessionRegistry?.clear(this)
        audioRendererRecoveryPolicy.reset()
        clearAdaptiveDecodePressure()
        retryJob?.cancel()
        retryJob = null
        clearSourceRetryActions()
        pendingPreloadWindow = null
        retryGeneration++
        pendingRetrySeekPositionOverrideMs = null
        statsCollector.stop()
        preloadPriorityHandler.removeCallbacks(audioCapabilitiesReprepareRunnable)
        audioDeviceCapabilityProber.stop()
        audioPathWatchdog.reset()
        audioFocusController.release()
        mediaSession?.release()
        mediaSession = null
        viewBinder.clear()
        exoPlayer?.release()
        exoPlayer = null
        preloadWindowManager?.release()
        if (preloadWindowManager != null) {
            Log.i(TAG, "preload-window manager-released reason=engine-reset")
        }
        preloadWindowManager = null
        lastStreamInfo = null
        lastMediaId = null
        currentRetryPolicy = null
        currentRetryContext = null
        currentBufferIsLive = null
        currentBufferPolicyLabel = null
        currentBufferPolicy = null
        startupTimedOut = false
        liveStartupWatchdog.reset()
        startupRefreshGate.clear()
        liveMpegTsEndRecovery.reset()
        liveVideoStallRecovery.reset()
        liveRecoveryBudgetRefill.reset()
        playbackStarted = false
        liveBufferingRecoveryArmed = false
        playbackStartedRecoveryArmed = false
        hasRenderedFirstVideoFrame = false
        retryAttempt = 0
        _retryStatus.value = null
        _playbackState.value = PlaybackState.IDLE
        _isPlaying.value = false
        _mediaTitle.value = null
        _chapters.value = emptyList()
        setInjectedSubtitleText(null)
        trackController.resetSelections()
        statsCollector.reset()
        videoStallDetector.reset()
        selectedVideoDecoderName = "Unknown"
        selectedAudioDecoderName = "Unknown"
        videoStallCount = 0
        videoStallRecoveryAttempt = 0
        clearDecoderRecoveryOverrides()
        knownBadDecoderNames = emptySet()
        sessionFailedVideoDecoderNames = emptySet()
        sessionFailedAudioDecoderNames = emptySet()
        sessionBlockedPassthroughMimeTypes = emptySet()
        playerStereoDownmixActive = null
        playerBlockedPassthroughMimeTypes = null
        playerProbedPassthroughMimeTypes = null
        playerAudioEscalationLevel = null
        playerSafePcm16StereoActive = null
        pendingForceFreshAudioSession = false
        pendingForceAudioFocusReacquire = false
        lastAudioTrackConfigSummary = "none"
        currentAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        currentMediaHasAudioGroups = false
        currentMediaHasSelectedAudioTrack = false
        knownBadSurfaceTypes = emptySet()
        knownBadRefreshDebounce.reset()
        sessionSurfaceModeOverride = null
        textureViewSessionFallbackAttempted = false
        audioVideoSyncSinkActive = false
        activeLiveTimeshiftStreamInfo = null
        activeLiveTimeshiftChannelKey = null
        clearTimeshiftSnapshotPlayback()
        _timeshiftState.value = LiveTimeshiftState()
        val previousTimeshiftCleanup = timeshiftCleanupJob
        timeshiftCleanupJob = timeshiftCleanupScope.launch {
            previousTimeshiftCleanup?.join()
            liveTimeshiftManager.stopSession()
        }
        scope.cancel()
        if (restartCollectors) {
            scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
            startEngineCollectors()
        }
        if (!restartCollectors) {
            timeshiftCleanupScope.launch {
                timeshiftCleanupJob?.join()
                liveTimeshiftManager.close()
                timeshiftCleanupScope.coroutineContext[Job]?.cancel()
            }
        }
    }

    private fun ensureNotDisposed(action: String): Boolean {
        if (!isDisposed) return false
        Log.w(TAG, "$action ignored after terminal release")
        return true
    }

    private fun prepareInternal(
        streamInfo: StreamInfo,
        preserveRetryState: Boolean,
        seekPositionMs: Long?,
        autoPlay: Boolean
    ) {
        clearAdaptiveDecodePressure()
        preloadWindowManager?.updateForegroundPlayback(PlaybackState.BUFFERING, false, 0L, true)
        retryJob?.cancel()
        retryJob = null
        clearSourceRetryActions()
        retryGeneration++
        pendingRetrySeekPositionOverrideMs = null
        lastStreamInfo = streamInfo
        val mediaId = mediaSourceFactory.compatibilityMediaIdFor(streamInfo)
        val mediaChanged = lastMediaId != mediaId
        if (mediaChanged || !preserveRetryState) {
            // A fresh session re-reads the remembered state; retries of the same media keep it.
            sessionHeavyPinId = mediaId
            sessionHeavyPin = liveHeavyChannelStore.isHeavy(mediaId)
            heavyLearnPlaybackSeconds = 0L
            heavyLearnMarkedThisSession = false
            heavyLearnClearedThisSession = false
            heavyLearnMediaBitrate.reset()
        }
        if (mediaChanged && activeExternalSubtitle?.mediaId != mediaId) {
            activeExternalSubtitle = if (preserveRetryState) {
                activeExternalSubtitle?.copy(mediaId = mediaId)
            } else {
                null
            }
        }
        startupTimedOut = false
        startupRefreshGate.clear()
        liveMpegTsEndRecovery.reset(preserveAttempt = preserveRetryState && !mediaChanged)
        liveStartupWatchdog.reset(preserveEpisode = preserveRetryState && !mediaChanged)
        if (!preserveRetryState || mediaChanged) {
            _playbackQualityNotice.value = null
        }
        val armPlaybackStartedRecovery = shouldArmPlaybackStartedRecovery(
            preserveRetryState = preserveRetryState,
            mediaChanged = mediaChanged,
            playbackStarted = playbackStarted,
            playbackStartedRecoveryArmed = liveBufferingRecoveryArmed || playbackStartedRecoveryArmed
        )
        val shouldArmLiveBufferingRecovery = armPlaybackStartedRecovery && isCurrentStreamLive()
        if (!preserveRetryState || mediaChanged) {
            retryAttempt = 0
            _retryStatus.value = null
        }
        if (mediaChanged) {
            lastQualityPolicyDiagnostic = null
            audioDecoderPreferencePolicy.resetForMedia(mediaId)
            videoDecoderPreferencePolicy.resetForMedia(mediaId)
            clearDecoderRecoveryOverrides()
            sessionSurfaceModeOverride = null
            textureViewSessionFallbackAttempted = false
            knownBadDecoderNames = emptySet()
            sessionFailedVideoDecoderNames = emptySet()
            knownBadSurfaceTypes = emptySet()
            knownBadRefreshDebounce.reset()
        }
        lastMediaId = mediaId
        playbackStarted = false
        liveBufferingRecoveryArmed = shouldArmLiveBufferingRecovery
        playbackStartedRecoveryArmed = armPlaybackStartedRecovery && !shouldArmLiveBufferingRecovery
        hasRenderedFirstVideoFrame = false
        prepareStartMs = SystemClock.elapsedRealtime()
        audioCodecUnsupportedReported = false
        videoUnplayableReported = false
        pendingLearnedAudioFallback = null
        lastSupportErrorMessage = null
        _error.tryEmit(null)
        _mediaTitle.value = null
        _chapters.value = emptyList()
        trackController.resetSelections(preserveVideoSelection = preserveRetryState && !mediaChanged)
        statsCollector.reset()
        bufferingTracker.reset(recovering = preserveRetryState && !mediaChanged)
        videoStallDetector.reset()
        if (!preserveRetryState) {
            liveBufferingRecoveryArmed = false
            playbackStartedRecoveryArmed = false
            videoStallRecoveryAttempt = 0
            videoStallSafeRecoveryPerformed = false
        }
        if (!preserveRetryState || mediaChanged) {
            liveVideoStallRecovery.reset()
            videoStallStopReprepareUsed = false
            liveRecoveryBudgetRefill.reset()
        }
        selectedVideoDecoderName = "Unknown"
        selectedAudioDecoderName = "Unknown"
        ffmpegAvailability = ffmpegExtensionSupport.availability()
        audioOutputPath = resolveStartupAudioOutputPath()

        val playbackPlan = buildPlaybackPreparationPlan(
            streamInfo = streamInfo,
            preload = false,
            playbackStarted = { isEffectivelyPlaybackStarted() }
        )
        currentResolvedStreamType = playbackPlan.resolvedStreamType
        currentTimeoutProfile = playbackPlan.timeoutProfile
        currentRetryContext = playbackPlan.retryContext
        currentRetryPolicy = playbackPlan.retryPolicy
        publishLivePlaybackSession(streamInfo)
        if (!preserveRetryState) {
            clearDecoderRecoveryOverrides()
        }
        val learnedAudioCompatibility = if (requestedAudioDecoderMode == DecoderMode.AUTO && compatibilityMemoryEnabled) {
            audioCompatibilityMemoryStore.lookup(mediaId, currentResolvedStreamType.name)
        } else {
            null
        }
        val preferredAudioDecoderMode = recoveryAudioDecoderModeOverride ?: when {
            requestedAudioDecoderMode != DecoderMode.AUTO ->
                audioDecoderPreferencePolicy.preferredMode(requestedAudioDecoderMode, mediaId)
            learnedAudioCompatibility?.decision == AudioCompatibilityMemoryStore.DECISION_SOFTWARE_FFMPEG -> DecoderMode.SOFTWARE
            else -> audioDecoderPreferencePolicy.preferredMode(requestedAudioDecoderMode, mediaId)
        }
        val preferredVideoDecoderMode = if (requestedVideoDecoderMode == DecoderMode.HARDWARE) {
            DecoderMode.HARDWARE
        } else recoveryVideoDecoderModeOverride ?: videoDecoderPreferencePolicy.preferredMode(
            requestedVideoDecoderMode,
            mediaId
        )
        val nextAudioDecoderPolicy = recoveryAudioDecoderPolicyOverride ?: resolveActiveDecoderPolicy(
            policyModeFor(requestedAudioDecoderMode, preferredAudioDecoderMode)
        )
        val nextVideoDecoderPolicy = if (requestedVideoDecoderMode == DecoderMode.HARDWARE) {
            ActiveDecoderPolicy.HARDWARE_ONLY
        } else recoveryVideoDecoderPolicyOverride ?: resolveActiveDecoderPolicy(
            policyModeFor(requestedVideoDecoderMode, preferredVideoDecoderMode)
        )
        compatibilityDecisionSource = when {
            requestedAudioDecoderMode != DecoderMode.AUTO || requestedVideoDecoderMode != DecoderMode.AUTO -> "USER_SELECTED"
            learnedAudioCompatibility != null -> "LEARNED_AUDIO_FALLBACK"
            else -> "DEFAULT"
        }
        val isLiveBuffer = isLivePlayback(streamInfo.playbackContentKind, currentResolvedStreamType)
        val previousAudioDecoderPolicy = activeAudioDecoderPolicy
        val previousVideoDecoderPolicy = activeVideoDecoderPolicy
        val nextBufferPolicy = PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = currentResolvedStreamType,
            compatibilityMode = nextVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY,
            lowMemoryDevice = isLowMemoryPlaybackDevice,
            bufferMode = requestedPlaybackBufferMode,
            streamInfo = streamInfo,
            learnedHeavyLive = learnedHeavyLiveFor(streamInfo)
        )
        audioDeviceCapabilityProber.start()
        audioPathWatchdog.onMediaPrepared(
            newMediaId = mediaId,
            resetEscalation = !preserveRetryState || mediaChanged
        )
        val currentAudioCapabilities = audioDeviceCapabilityProber.capabilities.value
        val effectiveBlockedPassthrough = effectiveBlockedPassthroughMimeTypes()
        val effectiveEscalationLevel = audioPathWatchdog.escalationLevel
        val effectiveSafePcm16Stereo =
            effectiveEscalationLevel == AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO ||
                effectiveBlockedPassthrough.isNotEmpty()
        val effectiveStereoDownmix = StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(
            forceStereoDownmix = forceStereoDownmix ||
                effectiveEscalationLevel != AudioEscalationLevel.LEVEL_0_NOMINAL ||
                effectiveSafePcm16Stereo,
            capabilities = currentAudioCapabilities
        )
        val needsRecreate = activeAudioDecoderMode != preferredAudioDecoderMode ||
            activeVideoDecoderMode != preferredVideoDecoderMode ||
            previousAudioDecoderPolicy != nextAudioDecoderPolicy ||
            previousVideoDecoderPolicy != nextVideoDecoderPolicy ||
            isLiveBuffer != currentBufferIsLive ||
            nextBufferPolicy.label != currentBufferPolicyLabel ||
            requestedAudioDecoderMode == DecoderMode.COMPATIBILITY ||
            requestedVideoDecoderMode == DecoderMode.COMPATIBILITY ||
            // Passthrough mode is fixed in the renderers factory and audio sink at player creation.
            (exoPlayer != null && playerAudioOutputPreference != audioOutputPreference) ||
            (exoPlayer != null && playerStereoDownmixActive != effectiveStereoDownmix) ||
            (exoPlayer != null && playerBlockedPassthroughMimeTypes != effectiveBlockedPassthrough) ||
            (exoPlayer != null && playerAudioEscalationLevel != effectiveEscalationLevel) ||
            (exoPlayer != null && playerSafePcm16StereoActive != effectiveSafePcm16Stereo) ||
            (exoPlayer != null && audioOutputPreference == AudioOutputPreference.AUTO &&
                playerProbedPassthroughMimeTypes != currentAudioCapabilities.passthroughMimeTypes) ||
            // The A/V offset sink is only installed by the renderers factory at player creation.
            (exoPlayer != null && audioVideoSyncSinkNeedsRebuild(playerAudioVideoSyncSink, _audioVideoSyncEnabled.value)) ||
            // The back buffer is read once at player creation; labels can share a policy with a different value.
            (exoPlayer != null && playerBackBufferMs != nextBufferPolicy.backBufferMs)
        activeAudioDecoderMode = preferredAudioDecoderMode
        activeVideoDecoderMode = preferredVideoDecoderMode
        activeAudioDecoderPolicy = nextAudioDecoderPolicy
        activeVideoDecoderPolicy = nextVideoDecoderPolicy
        currentBufferIsLive = isLiveBuffer
        currentBufferPolicyLabel = nextBufferPolicy.label
        currentBufferPolicy = nextBufferPolicy
        updateRenderSurfaceForMode()
        if (needsRecreate) {
            recreatePlayer()
        }

        Log.i(
            TAG,
            "prepare resolvedStreamType=$currentResolvedStreamType timeoutProfile=$currentTimeoutProfile audioDecoderPreference=$activeAudioDecoderMode videoDecoderPreference=$activeVideoDecoderMode audioPolicy=$activeAudioDecoderPolicy videoPolicy=$activeVideoDecoderPolicy requestedAudioDecoderMode=$requestedAudioDecoderMode requestedVideoDecoderMode=$requestedVideoDecoderMode audioOutputPreference=$audioOutputPreference compatibilitySource=$compatibilityDecisionSource surface=${_renderSurfaceType.value} target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
        )
        Log.i(TAG, nextBufferPolicy.describeForLog(currentResolvedStreamType, requestedPlaybackBufferMode))

        try {
            val creatingFreshPlayer = exoPlayer == null
            val player = getOrCreatePlayer()
            trackController.applyInitialParameters(
                player = player,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
            )
            player.playbackParameters = PlaybackParameters(_playbackSpeed.value)

            val managedSource = preloadWindowManager?.getMediaSource(streamInfo)
            if (managedSource != null) {
                // Reuse the policy installed in this source so load retries, fallback, stall
                // deferral and preload priority all observe the same recovery state.
                currentRetryPolicy = managedSource.retryPolicy
            }
            val mediaSource = managedSource?.mediaSource
                ?: run {
                    mediaSourceFactory.create(
                        streamInfo = streamInfo,
                        resolvedStreamType = currentResolvedStreamType,
                        retryPolicy = currentRetryPolicy!!,
                        vodHttpProtocolMode = requestedVodHttpProtocolMode,
                        preload = false
                    ).second
                }
            if (managedSource != null) {
                Log.i(TAG, "preload-source reused mediaId=$mediaId source=window")
            }
            val mediaSourceWithExternalSubtitle = activeExternalSubtitle
                ?.takeIf { it.mediaId == mediaId }
                ?.let { activeSubtitle ->
                    trackController.requestExternalSubtitleAutoSelect(activeSubtitle.source)
                    mergeExternalSubtitleMediaSource(mediaSource, activeSubtitle)
                }
                ?: mediaSource
            val isLive = isLivePlayback(streamInfo.playbackContentKind, currentResolvedStreamType)
            val osContentType = if (isLive) {
                android.media.AudioAttributes.CONTENT_TYPE_MUSIC
            } else {
                android.media.AudioAttributes.CONTENT_TYPE_MOVIE
            }
            val media3ContentType = if (isLive) C.AUDIO_CONTENT_TYPE_MUSIC else C.AUDIO_CONTENT_TYPE_MOVIE
            // Apply audio attributes before prepare() so the initial AudioTrack matches the content type.
            player.setAudioAttributes(
                Media3AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(media3ContentType)
                    .build(),
                false
            )
            player.setMediaSource(withSubtitleOffset(mediaSourceWithExternalSubtitle))
            player.prepare()
            seekPositionMs?.takeIf { it > 0L }?.let(player::seekTo)

            // Focus is taken only when playback will actually start: a paused prepare releases it.
            val focusGranted = if (autoPlay) {
                if (pendingForceAudioFocusReacquire || creatingFreshPlayer) {
                    pendingForceAudioFocusReacquire = false
                    audioFocusController.forceReacquireAudioFocus(osContentType)
                } else {
                    audioFocusController.requestAudioFocusIfNeeded(osContentType)
                }
            } else {
                audioFocusController.applyOsContentType(osContentType)
                audioFocusController.onPauseOrStop()
                true
            }
            if (autoPlay && focusGranted) {
                audioFocusController.reapplyVolume()
            }
            player.playWhenReady = autoPlay && focusGranted
            if (autoPlay && !focusGranted) {
                notifyAudioFocusDenied()
            }
            logAudioEvent("PREPARE")
            viewBinder.attachPlayer(player)
        } catch (error: Exception) {
            handlePlaybackSetupFailure(error, streamInfo, mediaId, seekPositionMs, autoPlay)
        }
    }

    private fun recreatePlayer() {
        val existing = exoPlayer ?: return
        audioFocusController.onPauseOrStop()
        pendingForceAudioFocusReacquire = true
        pendingForceFreshAudioSession = true
        playerAudioEscalationLevel = null
        playerSafePcm16StereoActive = null
        lastAudioTrackConfigSummary = "none"
        mediaSession?.release()
        mediaSession = null
        existing.release()
        exoPlayer = null
        playbackLoadControl = null
        preloadWindowManager?.release()
        if (preloadWindowManager != null) {
            Log.i(TAG, "preload-window manager-recreated reason=player-recreate")
        }
        preloadWindowManager = null
        viewBinder.attachPlayer(null, keepRefreshRateVote = true)
        // The caller (prepareInternal) will create a fresh player and set it up fully.
    }

    private fun getOrCreatePlayer(): ExoPlayer {
        check(!isDisposed) { "Cannot create a player after terminal release" }
        registerQualityNetworkCallback()
        return exoPlayer ?: createPlayer().also { player ->
            exoPlayer = player
            statsCollector.bind { exoPlayer }
            audioFocusController.reapplyVolume()
            pendingPreloadWindow?.let { preloadWindowManager?.updateWindow(it) }
            if (enableMediaSession) {
                mediaSession = buildMediaSession(player)
            }
        }
    }

    /**
     * The session wraps the raw player in [EngineForwardingPlayer] so media keys, Assistant,
     * HDMI-CEC and Bluetooth transport commands go through the engine. It is rebuilt with the
     * new ExoPlayer whenever [recreatePlayer] runs (the old session is released there).
     */
    private fun buildMediaSession(player: ExoPlayer): MediaSession =
        MediaSession.Builder(context, EngineForwardingPlayer(player, sessionTransportControls))
            .setId(mediaSessionId)
            .build()

    private val sessionTransportControls = object : EngineTransportControls {
        override fun play() = this@Media3PlayerEngine.play()
        override fun pause() = this@Media3PlayerEngine.pause()
        // A session stop (remote stop key, system "Now Playing" card) must not tear down the stream while the
        // player screen is still open: engine stop() clears lastStreamInfo, leaving Play with nothing to
        // resume. Pausing keeps the stream resumable; the screen owns the real stop when it closes.
        override fun stop() = this@Media3PlayerEngine.pause()
        override fun seekTo(positionMs: Long) = this@Media3PlayerEngine.seekTo(positionMs)
        // play() restarts after a fatal error and runs a deferred retry only while the player is still
        // IDLE, so a raw prepare() before it must not run; play() re-prepares when needed.
        override fun prepare() = Unit
        override fun seekToDefaultPosition() {
            adaptiveDecodePressurePolicy.discontinuity()
            exoPlayer?.seekToDefaultPosition()
        }
        override fun seekForward() = seekForward(SESSION_SEEK_INCREMENT_MS)
        override fun seekBack() = seekBackward(SESSION_SEEK_INCREMENT_MS)
    }

    private fun registerQualityNetworkCallback() {
        val manager = qualityConnectivityManager ?: return
        if (qualityNetworkCallbackRegistered) return
        // The initial onAvailable/onCapabilitiesChanged for the current network is not a change.
        lastQualityConnectionType = trackController.currentPlaybackConnectionType()
        runCatching { manager.registerDefaultNetworkCallback(qualityNetworkCallback) }
            .onSuccess { qualityNetworkCallbackRegistered = true }
            .onFailure { error ->
                Log.w(TAG, "quality-network-monitor registration failed: ${PlaybackLogSanitizer.sanitizeMessage(error.message)}")
            }
    }

    private fun unregisterQualityNetworkCallback() {
        val manager = qualityConnectivityManager ?: return
        if (!qualityNetworkCallbackRegistered) return
        runCatching { manager.unregisterNetworkCallback(qualityNetworkCallback) }
        qualityNetworkCallbackRegistered = false
        // No longer kept current by the callback.
        trackController.invalidateConnectionType()
    }

    private fun scheduleQualityPolicyRefresh() {
        preloadPriorityHandler.post {
            if (isDisposed) return@post
            val player = exoPlayer ?: return@post
            // Capability callbacks also fire for bandwidth and signal-strength updates. Only a change of
            // connection class may revoke decode-pressure limits.
            val connectionType = trackController.currentPlaybackConnectionType()
            val previousConnectionType = lastQualityConnectionType
            lastQualityConnectionType = connectionType
            if (!isQualityConnectionTypeChange(previousConnectionType, connectionType)) return@post
            clearAdaptiveDecodePressure()
            trackController.applyVideoQualityParameters(
                player = player,
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
            )
            refreshPlaybackQualityNotice()
            updatePreloadQualityPolicy()
            logQualityPolicy("network-change")
        }
    }

    private fun refreshPlaybackQualityNotice() {
        _playbackQualityNotice.value = trackController.playbackQualityNotice(
            constrainResolutionForMultiView = constrainResolutionForMultiView,
            compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
        )
    }

    private fun updatePreloadQualityPolicy() {
        preloadWindowManager?.setQualityLimit(
            trackController.qualityPolicySnapshot(
                constrainResolutionForMultiView = constrainResolutionForMultiView,
                compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
            ).limit
        )
    }

    private fun logQualityPolicy(reason: String) {
        val currentVideo = _videoFormat.value
        val actualVideo = if (currentVideo.isEmpty) {
            "unknown"
        } else {
            "${currentVideo.width}x${currentVideo.height}:advertisedBitrateBps=" +
                (currentVideo.bitrate.takeIf { it > 0 }?.toString() ?: "unknown")
        }
        val diagnosticState = trackController.qualityPolicyDiagnostic(
            constrainResolutionForMultiView = constrainResolutionForMultiView,
            compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
        ) + " actualVideo=$actualVideo " +
            "decoderPressureHeight=${decoderPressureMaxHeight ?: "none"} " +
            "decoderPressureBitrateBps=${decoderPressureMaxBitrate ?: "none"}"
        if (diagnosticState == lastQualityPolicyDiagnostic) return
        lastQualityPolicyDiagnostic = diagnosticState
        Log.i(TAG, "quality-policy reason=$reason $diagnosticState")
    }

    private fun createPlayer(): ExoPlayer {
        val renderersFactory = buildRenderersFactory()
        val bufferPolicy = currentBufferPolicy ?: PlaybackBufferPolicies.forPlayback(
            resolvedStreamType = currentResolvedStreamType,
            compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY,
            lowMemoryDevice = isLowMemoryPlaybackDevice,
            bufferMode = requestedPlaybackBufferMode,
            streamInfo = lastStreamInfo,
            learnedHeavyLive = lastStreamInfo?.let(::learnedHeavyLiveFor) ?: false
        )
        val loadControl = PlaybackLoadControl(
            policy = bufferPolicy,
            heapBytes = Runtime.getRuntime().maxMemory(),
            multiview = constrainResolutionForMultiView
        ).also {
            it.setMemoryTimeshiftActive(liveTimeshiftManager.state.value.isMemoryTimeshiftHoldingMedia())
            playbackLoadControl = it
        }
        playerBackBufferMs = bufferPolicy.backBufferMs
        val livePlaybackSpeedControl = createLivePlaybackSpeedControl()

        val preloadManager = Media3PreloadWindowManager(
            context = context,
            mediaSourceFactory = mediaSourceFactory,
            dataSourceFactoryProvider = dataSourceFactoryProvider,
            bandwidthMeter = bandwidthMeter,
            onForegroundRecoveryChanged = {
                preloadPriorityHandler.post { updateForegroundPreloadPriority() }
            },
            playbackStarted = { isEffectivelyPlaybackStarted() }
        )
        preloadWindowManager = preloadManager
        updatePreloadQualityPolicy()
        return preloadManager.createPlayer(
            renderersFactory = renderersFactory,
            loadControl = loadControl,
            preloadDataSourceFactory = createPreloadDataSourceFactory(),
            configure = { builder ->
                builder
                    .setLivePlaybackSpeedControl(livePlaybackSpeedControl)
                    .setSeekBackIncrementMs(10_000)
                    .setSeekForwardIncrementMs(10_000)
                    // Phones and tablets only: on a TV an HDMI/ARC route drop or soundbar power cycle
                    // also raises "becoming noisy" and would pause live TV.
                    .setHandleAudioBecomingNoisy(
                        !context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                    )
                .setTrackSelector(
                    DefaultTrackSelector(context).apply {
                        parameters = parameters.buildUpon()
                            // Limits pick between qualities; with nothing low enough the lowest one plays.
                            .setExceedVideoConstraintsIfNecessary(true)
                            .build()
                    }
                )
                    .setAudioAttributes(
                        Media3AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(
                                if (lastStreamInfo?.let {
                                        isLivePlayback(it.playbackContentKind, currentResolvedStreamType)
                                    } == true
                                ) {
                                    C.AUDIO_CONTENT_TYPE_MUSIC
                                } else {
                                    C.AUDIO_CONTENT_TYPE_MOVIE
                                }
                            )
                            .build(),
                        false
                    )
            }
        )
            .apply {
                if (pendingForceFreshAudioSession) {
                    pendingForceFreshAudioSession = false
                    val freshSessionId = (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                        ?.generateAudioSessionId()
                        ?.takeIf { it != AudioManager.ERROR && it > 0 }
                    if (freshSessionId != null) {
                        setAudioSessionId(freshSessionId)
                        currentAudioSessionId = freshSessionId
                    }
                }
                videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                // The fullscreen display owner supplies measured or declared FPS. Letting the
                // renderer vote too would override the saved Off setting and compete in multiview.
                setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
                playbackParameters = PlaybackParameters(_playbackSpeed.value)
                 setVideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
                     videoStallDetector.onVideoFrameRendered((presentationTimeUs / 1_000L).coerceAtLeast(0L))
                     frameRateDetector.onFrame(presentationTimeUs)
                 }
                addAnalyticsListener(createAnalyticsListener())
                addListener(createPlayerListener())
            }
    }

    private fun createPreloadDataSourceFactory(): androidx.media3.datasource.DataSource.Factory {
        val streamInfo = lastStreamInfo ?: return androidx.media3.datasource.DefaultDataSource.Factory(context)
        val resolvedType = runCatching {
            buildPlaybackPreparationPlan(
                streamInfo = streamInfo,
                preload = true,
                playbackStarted = { false }
            ).resolvedStreamType
        }.getOrNull() ?: return androidx.media3.datasource.DefaultDataSource.Factory(context)
        return runCatching {
            dataSourceFactoryProvider.createFactory(
                streamInfo = streamInfo,
                resolvedStreamType = resolvedType,
                vodHttpProtocolMode = requestedVodHttpProtocolMode,
                preload = true
            ).second
        }.getOrElse { androidx.media3.datasource.DefaultDataSource.Factory(context) }
    }

    private fun isWithinSeekDiagnosticWindow(): Boolean =
        lastSeekRealtimeMs > 0L && SystemClock.elapsedRealtime() - lastSeekRealtimeMs <= SEEK_LOAD_DIAGNOSTIC_WINDOW_MS

    private fun PlaybackBufferPolicy.describeForLog(
        resolvedStreamType: ResolvedStreamType,
        bufferMode: PlaybackBufferMode
    ): String {
        return "buffer-policy label=$label streamType=$resolvedStreamType mode=$bufferMode " +
            "reason=$qualityReason minMs=$minBufferMs maxMs=$maxBufferMs " +
            "playbackMs=$playbackBufferMs rebufferMs=$rebufferMs backMs=$backBufferMs " +
            "byteHint=$targetBufferBytes sizing=selected-bitrate-and-heap sizePriority=true lowMemoryCapped=$lowMemoryCapped"
    }


    private fun buildRenderersFactory(): DefaultRenderersFactory {
        logFfmpegAvailability()
        val audioDecoderPolicy = activeAudioDecoderPolicy
        val videoDecoderPolicy = activeVideoDecoderPolicy
        val badDecoderNames = knownBadDecoderNames
        val rendererPlan = buildPlaybackRendererPlan(
            requestedAudioMode = requestedAudioDecoderMode,
            activeAudioDecoderMode = activeAudioDecoderMode,
            audioDecoderPolicy = audioDecoderPolicy,
            requestedVideoMode = requestedVideoDecoderMode,
            activeVideoDecoderMode = activeVideoDecoderMode,
            videoDecoderPolicy = videoDecoderPolicy,
            useAudioVideoSyncSink = _audioVideoSyncEnabled.value,
            useVideoRendererWorkaround = compatibilityProfile.shouldDisableDecoderReuseWorkaround()
        )
        val currentAudioCapabilities = audioDeviceCapabilityProber.capabilities.value
        val effectiveBlockedPassthrough = effectiveBlockedPassthroughMimeTypes()
        val activeAudioMimes = audioMimeTypes()
        val hasBlockedAudioCodec = if (activeAudioMimes.isNotEmpty()) {
            SelectivePassthroughAudioOutputProvider.isAnyBlocked(activeAudioMimes, effectiveBlockedPassthrough)
        } else {
            effectiveBlockedPassthrough.isNotEmpty()
        }
        val escalationLevel = audioPathWatchdog.escalationLevel
        val safePcm16Stereo =
            escalationLevel == AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO || hasBlockedAudioCodec
        val engageStereoDownmix = StereoDownmixAudioProcessorFactory.shouldEngageStereoDownmix(
            forceStereoDownmix = forceStereoDownmix ||
                escalationLevel != AudioEscalationLevel.LEVEL_0_NOMINAL ||
                safePcm16Stereo,
            capabilities = currentAudioCapabilities
        )
        val rendererFactorySettings = buildPlaybackRendererFactorySettings(rendererPlan).copy(
            audioExtensionRendererMode = resolveEffectiveAudioExtensionRendererMode(
                plan = rendererPlan,
                audioOutputPreference = audioOutputPreference,
                activeAudioDecoderMode = activeAudioDecoderMode,
                hasBlockedAudioCodec = hasBlockedAudioCodec ||
                    escalationLevel != AudioEscalationLevel.LEVEL_0_NOMINAL
            )
        )
        val disablePassthrough =
            audioOutputPreference == AudioOutputPreference.DISABLE_PASSTHROUGH ||
                escalationLevel == AudioEscalationLevel.LEVEL_2_SAFE_PCM16_STEREO
        val supportedPassthroughMimeTypes = when (audioOutputPreference) {
            AudioOutputPreference.DISABLE_PASSTHROUGH -> null
            AudioOutputPreference.AUTO ->
                currentAudioCapabilities.passthroughMimeTypes.takeIf {
                    currentAudioCapabilities.routeKind != AudioRouteKind.UNKNOWN
                }
            AudioOutputPreference.PREFER_PASSTHROUGH -> null
        }
        playerAudioOutputPreference = audioOutputPreference
        playerStereoDownmixActive = engageStereoDownmix
        playerBlockedPassthroughMimeTypes = effectiveBlockedPassthrough
        playerProbedPassthroughMimeTypes = currentAudioCapabilities.passthroughMimeTypes
        playerAudioEscalationLevel = escalationLevel
        playerSafePcm16StereoActive = safePcm16Stereo
        playerAudioVideoSyncSink = rendererPlan.useAudioVideoSyncSink
        audioVideoSyncSinkActive = false
        val audioCodecSelector = if (rendererPlan.useAudioManagedCodecSelector) {
            PlaybackCodecSelector(
                policyProvider = { audioDecoderPolicy },
                knownBadProvider = { knownBadDecoderNames + sessionFailedAudioDecoderNames }
            )
        } else if (requestedAudioDecoderMode == DecoderMode.AUTO) {
            AutoModeVideoCodecSelector(
                policyProvider = { audioDecoderPolicy },
                avoidedDecoderProvider = { knownBadDecoderNames + sessionFailedAudioDecoderNames }
            )
        } else {
            MediaCodecSelector.DEFAULT
        }
        val preferredVideoCodecSelector = if (rendererPlan.useVideoManagedCodecSelector) {
            PlaybackCodecSelector(
                policyProvider = { videoDecoderPolicy },
                knownBadProvider = { badDecoderNames }
            )
        } else if (requestedVideoDecoderMode == DecoderMode.AUTO) {
            // AUTO keeps Media3's order but skips known-bad and already-failed decoders, and applies the
            // software fallback policy, so the AUTO fallback actually changes the decoder in use.
            AutoModeVideoCodecSelector(
                policyProvider = { videoDecoderPolicy },
                avoidedDecoderProvider = { knownBadDecoderNames + sessionFailedVideoDecoderNames }
            )
        } else {
            MediaCodecSelector.DEFAULT
        }
        val videoCodecSelector = com.streamvault.player.playback.PlaybackVideoCodecCompatibility(
            delegate = preferredVideoCodecSelector,
            emulatorWorkaroundEligible = compatibilityProfile.shouldDisableDecoderReuseWorkaround()
        )

        val factory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                val audioSink = DefaultAudioSink.Builder(context)
                    .setAudioOutputProvider(
                        SelectivePassthroughAudioOutputProvider(
                            delegate = AudioTrackAudioOutputProvider.Builder(context).build(),
                            pcmOnly = disablePassthrough,
                            blockedMimeTypes = effectiveBlockedPassthrough,
                            supportedPassthroughMimeTypes = supportedPassthroughMimeTypes
                        )
                    )
                    .setEnableFloatOutput(if (safePcm16Stereo) false else enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                    .apply {
                        if (engageStereoDownmix) {
                            setAudioProcessors(arrayOf(StereoDownmixAudioProcessorFactory.buildStereoDownmixAudioProcessor()))
                        }
                    }
                    .build()
                val watchdogAwareSink = AudioPathWatchdogSink(
                    delegate = audioSink,
                    watchdog = audioPathWatchdog
                )
                val syncAwareSink = if (rendererPlan.useAudioVideoSyncSink) {
                    audioVideoSyncSinkActive = true
                    AudioVideoOffsetAudioSink(
                        delegate = watchdogAwareSink,
                        offsetUsProvider = { audioVideoOffsetUs.get() }
                    )
                } else {
                    audioVideoSyncSinkActive = false
                    watchdogAwareSink
                }
                return LiveAudioTapAudioSink(
                    delegate = syncAwareSink,
                    tapProvider = { liveAudioTap }
                )
            }

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>
            ) {
                super.buildAudioRenderers(
                    context,
                    rendererFactorySettings.audioExtensionRendererMode,
                    audioCodecSelector,
                    enableDecoderFallback && rendererFactorySettings.enableDecoderFallback,
                    audioSink,
                    eventHandler,
                    eventListener,
                    out
                )
            }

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
                if (!rendererPlan.useVideoRendererWorkaround) {
                    super.buildVideoRenderers(
                        context,
                        rendererFactorySettings.videoExtensionRendererMode,
                        videoCodecSelector,
                        enableDecoderFallback && rendererFactorySettings.enableDecoderFallback,
                        eventHandler,
                        eventListener,
                        allowedVideoJoiningTimeMs,
                        out
                    )
                    return
                }

                val rendererBuilder = MediaCodecVideoRenderer.Builder(context)
                    .setMediaCodecSelector(videoCodecSelector)
                    .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                    .setEnableDecoderFallback(enableDecoderFallback && rendererFactorySettings.enableDecoderFallback)
                    .setEventHandler(eventHandler)
                    .setEventListener(eventListener)
                    .setMaxDroppedFramesToNotify(50)
                out.add(object : MediaCodecVideoRenderer(rendererBuilder) {
                    override fun canReuseCodec(
                        codecInfo: MediaCodecInfo,
                        oldFormat: Format,
                        newFormat: Format,
                        isAdaptiveFormatChange: Boolean
                    ): DecoderReuseEvaluation = buildDecoderReuseWorkaroundEvaluation(
                        decoderName = codecInfo.name,
                        oldFormat = oldFormat,
                        newFormat = newFormat
                    )
                })
            }
        }

        return factory.apply {
            setEnableDecoderFallback(rendererFactorySettings.enableDecoderFallback)
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        }
    }

    private fun createAnalyticsListener(): AnalyticsListener {
        return object : AnalyticsListener {
            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                // Video input arrived, so a silent buffer is not a network wait (stall detector).
                if (isVideoInputLoad(mediaLoadData.dataType, mediaLoadData.trackType)) {
                    videoStallDetector.onMediaLoadCompleted()
                }
                if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA) return
                // Per-channel media bitrate for learning heavy live channels.
                heavyLearnMediaBitrate.add(
                    bytesLoaded = loadEventInfo.bytesLoaded,
                    mediaStartMs = mediaLoadData.mediaStartTimeMs,
                    mediaEndMs = mediaLoadData.mediaEndTimeMs,
                    countsDuration = mediaLoadData.trackType == C.TRACK_TYPE_DEFAULT ||
                        mediaLoadData.trackType == C.TRACK_TYPE_VIDEO
                )
            }

            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?
            ) {
                statsCollector.onVideoFormatChanged(format)
                refreshKnownBadCompatibilityRecords()
            }

            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                selectedVideoDecoderName = decoderName
                _playerStats.value = _playerStats.value.copy(videoDecoderName = decoderName)
                Log.i(TAG, "video-decoder name=$decoderName policy=$activeVideoDecoderPolicy surface=${_renderSurfaceType.value}")
                refreshKnownBadCompatibilityRecords()
            }

            override fun onAudioEnabled(
                eventTime: AnalyticsListener.EventTime,
                decoderCounters: DecoderCounters
            ) {
                audioPathWatchdog.onAudioEnabled()
            }

            override fun onAudioDisabled(
                eventTime: AnalyticsListener.EventTime,
                decoderCounters: DecoderCounters
            ) {
                audioPathWatchdog.onAudioDisabled()
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                selectedAudioDecoderName = decoderName
                audioOutputPath = classifyAudioOutputPath(decoderName)
                _playerStats.value = _playerStats.value.copy(
                    audioDecoderName = decoderName,
                    audioOutputPath = audioOutputPath
                )
                Log.i(TAG, "audio-decoder name=$decoderName policy=$activeAudioDecoderPolicy outputPath=$audioOutputPath")
                logAudioEvent("DECODER_INIT")
            }

            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig
            ) {
                lastAudioTrackConfigSummary =
                    "enc=${audioTrackConfig.encoding}/rate=${audioTrackConfig.sampleRate}/" +
                    "chMask=${audioTrackConfig.channelConfig}/offload=${audioTrackConfig.offload}/" +
                    "tun=${audioTrackConfig.tunneling}/buf=${audioTrackConfig.bufferSize}"
                audioPathWatchdog.onAudioTrackInitialized()
                logAudioEvent("AUDIO_TRACK_INIT")
            }

            override fun onAudioPositionAdvancing(
                eventTime: AnalyticsListener.EventTime,
                playoutStartSystemTimeMs: Long
            ) {
                audioPathWatchdog.onAudioPositionAdvancing()
                logAudioEvent("POSITION_ADVANCING")
            }

            override fun onAudioSessionIdChanged(
                eventTime: AnalyticsListener.EventTime,
                audioSessionId: Int
            ) {
                currentAudioSessionId = audioSessionId
                logAudioEvent("SESSION_ID")
            }

            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?
            ) {
                statsCollector.onAudioFormatChanged(format)
            }

            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long
            ) {
                Log.w(
                    TAG,
                    "audio-underrun bufferSize=$bufferSize bufferSizeMs=$bufferSizeMs elapsedSinceLastFeedMs=$elapsedSinceLastFeedMs"
                )
            }

            override fun onAudioSinkError(
                eventTime: AnalyticsListener.EventTime,
                audioSinkError: Exception
            ) {
                logAudioEvent("AUDIO_SINK_ERROR")
                handleAudioRendererIssue(audioSinkError, "audio-sink")
            }

            override fun onAudioCodecError(
                eventTime: AnalyticsListener.EventTime,
                audioCodecError: Exception
            ) {
                val decoderName = selectedAudioDecoderName
                if (decoderName.isNotBlank() && decoderName != "Unknown") {
                    sessionFailedAudioDecoderNames = sessionFailedAudioDecoderNames + decoderName
                }
                logAudioEvent("AUDIO_CODEC_ERROR")
                handleAudioRendererIssue(audioCodecError, "audio-codec")
            }

            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long
            ) {
                statsCollector.onDroppedFrames(droppedFrames)
            }

            override fun onBandwidthEstimate(
                eventTime: AnalyticsListener.EventTime,
                totalLoadTimeMs: Int,
                totalBytesLoaded: Long,
                bitrateEstimate: Long
            ) {
                if (bitrateEstimate > 0L) {
                    lastBandwidthEstimateBps.set(bitrateEstimate)
                }
                statsCollector.onBandwidthEstimate(bitrateEstimate)
            }

            // Seek diagnostics: a seek served from the back buffer cancels nothing and starts no
            // load at the seek target. Logged only briefly after a seek, without the request URI.
            override fun onLoadCanceled(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) {
                if (!isWithinSeekDiagnosticWindow()) return
                Log.i(TAG, "seek-load canceled dataType=${mediaLoadData.dataType} mediaStartMs=${mediaLoadData.mediaStartTimeMs}")
            }

            override fun onLoadStarted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                retryCount: Int
            ) {
                if (!isWithinSeekDiagnosticWindow()) return
                Log.i(
                    TAG,
                    "seek-load started dataType=${mediaLoadData.dataType} mediaStartMs=${mediaLoadData.mediaStartTimeMs} " +
                        "byteOffset=${loadEventInfo.dataSpec.position} retry=$retryCount"
                )
            }

            override fun onRenderedFirstFrame(
                eventTime: AnalyticsListener.EventTime,
                output: Any,
                renderTimeMs: Long
            ) {
                hasRenderedFirstVideoFrame = true
                if (prepareStartMs > 0L) {
                    val ttff = SystemClock.elapsedRealtime() - prepareStartMs
                    _playerStats.value = _playerStats.value.copy(ttffMs = ttff)
                }
                videoStallDetector.onVideoFrameRendered(eventTime.currentPlaybackPositionMs)
                markPlaybackStarted("first-frame-success")
            }
        }
    }

    private fun createPlayerListener(): Player.Listener {
        return object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (player !== exoPlayer) return
                if (!events.containsAny(
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_POSITION_DISCONTINUITY
                    )) return
                // onEvents observes the final state after the individual callbacks in this batch.
                statsCollector.updatePlaybackActivity(player.isPlaying, player.playWhenReady)
                bufferingTracker.update(
                    state = _playbackState.value,
                    playWhenReady = player.playWhenReady,
                    playbackStarted = isEffectivelyPlaybackStarted()
                ).forEach { event ->
                    if (event.cause == PlaybackBufferingTracker.Cause.REBUFFER &&
                        event.outcome == PlaybackBufferingTracker.Outcome.STARTED
                    ) statsCollector.incrementRebufferCount()
                    val liveOffset = player.currentLiveOffset.takeUnless { it == C.TIME_UNSET }
                    Log.i(
                        TAG,
                        "buffering-event cause=${event.cause} outcome=${event.outcome} durationMs=${event.durationMs} " +
                            "bufferMs=${player.totalBufferedDuration} liveOffsetMs=$liveOffset " +
                            "loading=${player.isLoading} policy=$currentBufferPolicyLabel " +
                            "${playbackLoadControl?.describeAllocation().orEmpty()} " +
                            "selectedBps=${exoPlayer?.videoFormat?.bitrate} " +
                            "estimateBps=${lastBandwidthEstimateBps.get()} decoder=$selectedVideoDecoderName"
                    )
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && isPlayingTimeshiftSnapshot) {
                    continueAfterTimeshiftSnapshotEnded()
                    syncTimeshiftState()
                    return
                }
                if (state == Player.STATE_ENDED && tryRecoverLiveMpegTsEnd()) return
                if (state == Player.STATE_ENDED) com.streamvault.domain.sync.AutomaticSyncActivity.stopped(this@Media3PlayerEngine)
                _playbackState.value = if (startupTimedOut) PlaybackState.ERROR
                else if ((startupRefreshGate.isPending || liveMpegTsEndRecovery.isPending) &&
                    state in setOf(Player.STATE_IDLE, Player.STATE_ENDED)) PlaybackState.BUFFERING
                else if (liveMpegTsEndRecovery.abandoned && state == Player.STATE_IDLE) PlaybackState.ENDED
                else when (state) {
                    Player.STATE_IDLE -> PlaybackState.IDLE
                    Player.STATE_BUFFERING -> PlaybackState.BUFFERING
                    Player.STATE_READY -> PlaybackState.READY
                    Player.STATE_ENDED -> PlaybackState.ENDED
                    else -> PlaybackState.IDLE
                }
                updateForegroundPreloadPriority()
                if (_playbackState.value == PlaybackState.READY) {
                    _retryStatus.value = null
                    // Do not reset the whole-source retry budget on READY alone: a stream that reaches READY
                    // and fails again within seconds (e.g. expiring token) must exhaust retries.
                    scheduleRetryAttemptStabilityReset()
                    if (isPlayingTimeshiftSnapshot && pendingTimeshiftSeekToEnd) {
                        pendingTimeshiftSeekToEnd = false
                        playerOrNull()?.duration?.takeIf { it > 0L && it != C.TIME_UNSET }?.let { duration ->
                            playerOrNull()?.seekTo((duration - 200L).coerceAtLeast(0L))
                        }
                    } else if (isPlayingTimeshiftSnapshot) {
                        pendingTimeshiftSeekMs?.let { target ->
                            pendingTimeshiftSeekMs = null
                            playerOrNull()?.seekTo(target)
                        }
                    }
                }
                if (_playbackState.value == PlaybackState.READY && _isPlaying.value) {
                    markPlaybackStarted("ready-while-playing")
                }
                syncTimeshiftState()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                    // ExoPlayer paused itself (headphones unplugged); mirror the engine's pause
                    // bookkeeping (retry deferral, focus release, quality-gate intent).
                    pause()
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying && !startupTimedOut
                updateForegroundPreloadPriority()
                if (isPlaying) {
                    if (_playbackState.value == PlaybackState.READY) {
                        markPlaybackStarted("playing-ready")
                    }
                    // The stability sample is taken once per window; re-arm it when playback
                    // resumes (e.g. after a pause across the window) so the budget can still reset.
                    scheduleRetryAttemptStabilityReset()
                    audioFocusController.onPlaybackStarted()
                }
                syncTimeshiftState()
            }

            override fun onPlayerError(error: PlaybackException) {
                if (startupTimedOut || startupRefreshGate.isPending || liveMpegTsEndRecovery.isPending ||
                    liveMpegTsEndRecovery.abandoned) return
                handlePlaybackError(error)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    bufferingTracker.onSeek()
                    lastSeekRealtimeMs = SystemClock.elapsedRealtime()
                    Log.i(
                        TAG,
                        "seek fromMs=${oldPosition.positionMs} toMs=${newPosition.positionMs} " +
                            "backBufferMs=${playerBackBufferMs ?: 0}"
                    )
                }
                adaptiveDecodePressurePolicy.discontinuity()
                _currentPosition.value = newPosition.positionMs
                syncTimeshiftState()
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                refreshChapters()
            }

            override fun onMediaMetadataChanged(metadata: androidx.media3.common.MediaMetadata) {
                _mediaTitle.value = metadata.title?.toString()?.takeIf { it.isNotBlank() }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                currentMediaHasAudioGroups = tracks.groups.any {
                    it.mediaTrackGroup.type == C.TRACK_TYPE_AUDIO && it.length > 0
                }
                currentMediaHasSelectedAudioTrack = tracks.groups.any {
                    it.mediaTrackGroup.type == C.TRACK_TYPE_AUDIO && it.isSelected
                }
                trackController.onTracksChanged(tracks)
                exoPlayer?.let { player ->
                    trackController.reapplyVideoSelection(
                        player = player,
                        constrainResolutionForMultiView = constrainResolutionForMultiView,
                        compatibilityMode = activeVideoDecoderPolicy == ActiveDecoderPolicy.COMPATIBILITY
                    )
                }
                exoPlayer?.let(trackController::applyVodTrackPreferences)
                exoPlayer?.let(trackController::applyPendingExternalSubtitleAutoSelect)
                refreshPlaybackQualityNotice()
                refreshChapters(tracks)
                logQualityPolicy("tracks-changed")
                // Detect the silent failure: the stream contains audio groups but no track
                // is decodable on this device (e.g. EAC3/AC3 without passthrough or a
                // software decoder). ExoPlayer simply skips the audio renderer without
                // throwing an error, resulting in mute playback with no user feedback.
                if (!audioCodecUnsupportedReported) {
                    val hasAudioGroups = tracks.groups.any {
                        it.mediaTrackGroup.type == C.TRACK_TYPE_AUDIO && it.length > 0
                    }
                    if (hasAudioGroups && trackController.availableAudioTracks.value.isEmpty()) {
                        val mimeTypes = audioMimeTypes(tracks)
                        val audioSupport = analyzeTrackTypeSupport(tracks, C.TRACK_TYPE_AUDIO)
                        if (audioSupport == TrackTypeSupport.UNPLAYABLE_DRM) {
                            // Encrypted audio without usable keys: a different decoder cannot help.
                            audioCodecUnsupportedReported = true
                            reportUndecryptableTrack("audio", mimeTypes)
                            return
                        }
                        if (tryFfmpegAudioFallback("audio-track-missing", mimeTypes, detail = null)) {
                            return
                        }
                        audioCodecUnsupportedReported = true
                        val mimeTypeLabel = mimeTypes.joinToString()
                        Log.w(
                            TAG,
                            "audio-codec-unsupported mimeTypes=$mimeTypeLabel target=${PlaybackLogSanitizer.sanitizeUrl(lastStreamInfo?.url.orEmpty())}"
                        )
                        lastSupportErrorMessage = "No compatible audio decoder for this stream ($mimeTypeLabel)."
                        _error.tryEmit(
                            PlayerError.DecoderError(
                                context.getLocalizedPlayerString(R.string.player_error_no_audio_decoder, mimeTypeLabel),
                                PlayerErrorReason.NO_AUDIO_DECODER
                            )
                        )
                        return
                    }
                }
                // The same silent failure for video: audio plays over a black screen. Audio-only streams
                // have no video group, and an unknown (not yet loaded) stream has no groups at all.
                if (!videoUnplayableReported) {
                    when (analyzeTrackTypeSupport(tracks, C.TRACK_TYPE_VIDEO, allowExceedsCapabilities = true)) {
                        TrackTypeSupport.UNPLAYABLE_DRM -> {
                            videoUnplayableReported = true
                            reportUndecryptableTrack("video", trackMimeTypes(tracks, C.TRACK_TYPE_VIDEO))
                        }
                        TrackTypeSupport.UNPLAYABLE_CODEC -> {
                            videoUnplayableReported = true
                            val mimeTypeLabel = trackMimeTypes(tracks, C.TRACK_TYPE_VIDEO).joinToString()
                            Log.w(
                                TAG,
                                "video-codec-unsupported mimeTypes=$mimeTypeLabel target=${PlaybackLogSanitizer.sanitizeUrl(lastStreamInfo?.url.orEmpty())}"
                            )
                            lastSupportErrorMessage = "No compatible video decoder for this stream ($mimeTypeLabel)."
                            _error.tryEmit(
                                PlayerError.DecoderError(
                                    context.getLocalizedPlayerString(R.string.player_error_no_video_decoder, mimeTypeLabel),
                                    PlayerErrorReason.NO_VIDEO_DECODER
                                )
                            )
                        }
                        TrackTypeSupport.PLAYABLE, TrackTypeSupport.ABSENT -> Unit
                    }
                }
            }
        }
    }

    private fun reportUndecryptableTrack(kind: String, mimeTypes: List<String>) {
        val mimeTypeLabel = mimeTypes.joinToString()
        Log.w(
            TAG,
            "$kind-drm-keys-missing mimeTypes=$mimeTypeLabel target=${PlaybackLogSanitizer.sanitizeUrl(lastStreamInfo?.url.orEmpty())}"
        )
        lastSupportErrorMessage = "Encrypted $kind stream cannot be decrypted: DRM keys missing ($mimeTypeLabel)."
        _error.tryEmit(
            PlayerError.DrmError(
                context.getLocalizedPlayerString(R.string.player_error_drm_keys_missing),
                reason = PlayerErrorReason.DRM
            )
        )
    }

    private fun refreshChapters(tracks: Tracks? = exoPlayer?.currentTracks) {
        val player = exoPlayer ?: run {
            _chapters.value = emptyList()
            return
        }
        val timeline = player.currentTimeline
        if (tracks == null || timeline.isEmpty) {
            _chapters.value = emptyList()
            return
        }

        val window = Timeline.Window()
        timeline.getWindow(player.currentMediaItemIndex, window)
        val metadataEntries = buildList<Metadata.Entry> {
            tracks.groups.forEach { group ->
                repeat(group.length) { trackIndex ->
                    group.getTrackFormat(trackIndex).metadata?.let { metadata ->
                        repeat(metadata.length()) { entryIndex ->
                            add(metadata[entryIndex])
                        }
                    }
                }
            }
        }
        _chapters.value = mapChapterMetadata(
            metadata = metadataEntries.takeIf { it.isNotEmpty() }?.let(::Metadata),
            windowOffsetMs = window.positionInFirstPeriodUs / 1_000L,
            durationMs = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L,
            fallbackTitle = { number -> context.getLocalizedPlayerString(R.string.player_chapter_default_title, number) }
        )
    }

    private fun playerOrNull(): ExoPlayer? = exoPlayer

    private fun switchToTimeshiftSnapshot(
        positionMs: Long?,
        autoPlay: Boolean,
        seekToEnd: Boolean = false,
        positionForSnapshot: ((LiveTimeshiftSnapshot) -> Long)? = null,
        onSnapshotUnavailable: (() -> Unit)? = null
    ) {
        val liveInfo = activeLiveTimeshiftStreamInfo ?: return
        val generation = timeshiftTransitionGeneration
        scope.launch {
            val snapshot = liveTimeshiftManager.createSnapshot()
            // A zap, stop, explicit prepare, or "go live" happened while the snapshot was cut.
            if (generation != timeshiftTransitionGeneration || activeLiveTimeshiftStreamInfo !== liveInfo) return@launch
            if (snapshot == null) {
                if (onSnapshotUnavailable != null) {
                    onSnapshotUnavailable()
                } else {
                    syncTimeshiftState(messageOverride = context.getLocalizedPlayerString(R.string.player_timeshift_still_buffering))
                }
                return@launch
            }
            isPlayingTimeshiftSnapshot = true
            // The player leaves the provider for local files; HLS rewind capture may poll it meanwhile.
            liveTimeshiftManager.setPlayerReadingLive(false)
            activeTimeshiftSnapshot = snapshot
            pendingTimeshiftSeekMs = positionForSnapshot?.invoke(snapshot) ?: positionMs
            pendingTimeshiftSeekToEnd = seekToEnd
            pendingTimeshiftAutoPlay = autoPlay
            // TIMESHIFT_LOCAL: a finite local source must not inherit live buffer/timeout policy, the startup
            // watchdog, the stall budget or the live session registry (which would publish the loopback URL).
            val snapshotInfo = liveInfo.copy(
                url = snapshot.url,
                streamType = inferSnapshotStreamType(snapshot.url),
                playbackContentKind = PlaybackContentKind.TIMESHIFT_LOCAL
            )
            prepareInternal(snapshotInfo, preserveRetryState = false, seekPositionMs = null, autoPlay = autoPlay)
            liveTimeshiftManager.releaseRetiredSnapshots()
            syncTimeshiftState()
        }
    }

    private fun inferSnapshotStreamType(url: String) = when {
        url.lowercase().endsWith(".m3u8") -> com.streamvault.domain.model.StreamType.HLS
        else -> com.streamvault.domain.model.StreamType.PROGRESSIVE
    }

    private fun syncTimeshiftState(messageOverride: String? = null) {
        val managerState = liveTimeshiftManager.state.value
        playbackLoadControl?.setMemoryTimeshiftActive(managerState.isMemoryTimeshiftHoldingMedia())
        if (!managerState.enabled) {
            _timeshiftState.value = managerState
            return
        }
        val player = exoPlayer
        val duration = player?.duration?.takeIf { it != C.TIME_UNSET } ?: managerState.liveEdgePositionMs
        val currentPosition = player?.currentPosition ?: duration
        val offsetFromLive = when {
            isPlayingTimeshiftSnapshot -> (managerState.liveEdgePositionMs - currentPosition).coerceAtLeast(0L)
            else -> 0L
        }
        val status = when {
            managerState.status == LiveTimeshiftStatus.FAILED -> LiveTimeshiftStatus.FAILED
            !managerState.supported -> LiveTimeshiftStatus.UNSUPPORTED
            isPlayingTimeshiftSnapshot && _playbackState.value == PlaybackState.BUFFERING -> LiveTimeshiftStatus.BUFFERING
            isPlayingTimeshiftSnapshot && _isPlaying.value -> LiveTimeshiftStatus.PLAYING_BEHIND_LIVE
            isPlayingTimeshiftSnapshot -> LiveTimeshiftStatus.PAUSED_BEHIND_LIVE
            managerState.status == LiveTimeshiftStatus.PREPARING -> LiveTimeshiftStatus.PREPARING
            else -> LiveTimeshiftStatus.LIVE
        }
        _timeshiftState.value = managerState.copy(
            backend = managerState.backend,
            status = status,
            liveEdgePositionMs = managerState.liveEdgePositionMs,
            currentOffsetFromLiveMs = offsetFromLive,
            message = messageOverride ?: managerState.message
        )
    }

    /**
     * Resets the whole-source retry counter only after [RETRY_STABILITY_WINDOW_MS] of healthy playback
     * since the last (re)prepare, so repeated READY -> error cycles hit the retry limit.
     */
    private fun scheduleRetryAttemptStabilityReset() {
        if (retryAttempt <= 0) return
        val generation = retryGeneration
        if (retryStabilityJob?.isActive == true && retryStabilityGeneration == generation) return
        retryStabilityJob?.cancel()
        retryStabilityGeneration = generation
        retryStabilityJob = scope.launch {
            delay(RETRY_STABILITY_WINDOW_MS)
            if (isDisposed || generation != retryGeneration) return@launch
            val healthy = playbackStarted && _playbackState.value == PlaybackState.READY && _isPlaying.value
            val next = resolveRetryAttemptAfterStablePlayback(
                currentAttempt = retryAttempt,
                healthyForMs = if (healthy) RETRY_STABILITY_WINDOW_MS else 0L,
                windowMs = RETRY_STABILITY_WINDOW_MS
            )
            if (next != retryAttempt) {
                retryAttempt = next
                Log.i(TAG, "retry-attempt reset after stable playback windowMs=$RETRY_STABILITY_WINDOW_MS")
            }
        }
    }

    private fun markPlaybackStarted(reason: String) {
        if (playbackStarted) return
        playbackStarted = true
        liveBufferingRecoveryArmed = false
        playbackStartedRecoveryArmed = false
        scheduleRetryAttemptStabilityReset()
        Log.i(
            TAG,
            "$reason streamType=$currentResolvedStreamType timeoutProfile=$currentTimeoutProfile audioPath=$audioOutputPath compatibilitySource=$compatibilityDecisionSource target=${PlaybackLogSanitizer.sanitizeUrl(lastStreamInfo?.url)}"
        )
        pendingLearnedAudioFallback?.let { learned ->
            if (compatibilityMemoryEnabled && activeAudioDecoderMode == DecoderMode.SOFTWARE) {
                audioCompatibilityMemoryStore.rememberSoftwareAudioFallback(
                    mediaId = learned.mediaId,
                    streamType = learned.streamType,
                    audioMimeTypes = learned.audioMimeTypes,
                    detail = learned.detail
                )
            }
            pendingLearnedAudioFallback = null
        }
        recordCompatibilitySuccess()
        refreshKnownBadCompatibilityRecords()
    }

    private fun resolveActiveDecoderPolicy(mode: DecoderMode): ActiveDecoderPolicy = when (mode) {
        DecoderMode.AUTO -> ActiveDecoderPolicy.AUTO
        DecoderMode.HARDWARE -> ActiveDecoderPolicy.HARDWARE_PREFERRED
        DecoderMode.SOFTWARE -> ActiveDecoderPolicy.SOFTWARE_PREFERRED
        DecoderMode.COMPATIBILITY -> ActiveDecoderPolicy.COMPATIBILITY
    }

    private fun activeDecoderPolicySummary(): String =
        "audio=${activeAudioDecoderPolicy.name},video=${activeVideoDecoderPolicy.name}"

    private fun policyModeFor(requestedMode: DecoderMode, preferredMode: DecoderMode): DecoderMode = when {
        requestedMode == DecoderMode.COMPATIBILITY -> DecoderMode.COMPATIBILITY
        preferredMode == DecoderMode.SOFTWARE -> DecoderMode.SOFTWARE
        else -> requestedMode
    }

    private fun updateRenderSurfaceForMode() {
        // An explicit user choice is respected; only AUTO is steered by the compatibility history.
        val surfaceMode = resolveRequestedSurfaceMode(
            requested = requestedSurfaceMode,
            sessionSurfaceModeOverride = sessionSurfaceModeOverride,
            knownBadSurfaceTypes = knownBadSurfaceTypes,
            forceSurfaceView = shouldForceSurfaceViewForFireTvLiveHls(),
            autoPrefersTextureView = shouldPreferTextureViewForAutoSurface()
        )
        _renderSurfaceType.value = when (surfaceMode) {
            PlayerSurfaceMode.SURFACE_VIEW -> PlayerRenderSurfaceType.SURFACE_VIEW
            PlayerSurfaceMode.TEXTURE_VIEW -> PlayerRenderSurfaceType.TEXTURE_VIEW
            PlayerSurfaceMode.AUTO -> if (shouldPreferTextureViewForAutoSurface()) {
                PlayerRenderSurfaceType.TEXTURE_VIEW
            } else {
                PlayerRenderSurfaceType.SURFACE_VIEW
            }
        }
    }

    private fun shouldPreferTextureViewForAutoSurface(): Boolean {
        if (Build.VERSION.SDK_INT <= LEGACY_TEXTURE_VIEW_MAX_SDK) return true
        return Build.MANUFACTURER.equals("Amazon", ignoreCase = true) &&
            Build.HARDWARE.orEmpty().startsWith("mt", ignoreCase = true) &&
            Build.VERSION.SDK_INT <= FIRE_TV_MEDIATEK_TEXTURE_VIEW_MAX_SDK
    }

    private fun shouldForceSurfaceViewForFireTvLiveHls(): Boolean {
        return Build.MANUFACTURER.equals("Amazon", ignoreCase = true) &&
            Build.HARDWARE.orEmpty().startsWith("mt", ignoreCase = true) &&
            currentResolvedStreamType == ResolvedStreamType.HLS
    }

    private fun refreshKnownBadCompatibilityRecords() {
        if (!shouldUseCompatibilityHistory()) {
            knownBadDecoderNames = emptySet()
            knownBadSurfaceTypes = emptySet()
            return
        }
        val video = _videoFormat.value
        val videoMime = video.codecV ?: _playerStats.value.videoCodec
        val bucket = resolutionBucket(video.width.takeIf { it > 0 } ?: _playerStats.value.width)
        if (selectedVideoDecoderName.isUnknownLike() || videoMime.isUnknownLike() || bucket.isUnknownLike()) {
            knownBadDecoderNames = emptySet()
            knownBadSurfaceTypes = emptySet()
            return
        }
        val lookupGeneration = retryGeneration
        // markPlaybackStarted, the decoder-init and the format callbacks all refresh within one start;
        // one DB read per media/format/generation is enough.
        val refreshKey = "${lastMediaId.orEmpty()}|$lookupGeneration|${currentResolvedStreamType.name}|" +
            "$selectedVideoDecoderName|$videoMime|$bucket"
        if (!knownBadRefreshDebounce.shouldRefresh(refreshKey, SystemClock.elapsedRealtime())) return
        scope.launch(Dispatchers.IO) {
            val records = runSuspendCatching {
                playbackCompatibilityRepository.getKnownBadRecords(
                    deviceFingerprint = Build.FINGERPRINT.orEmpty(),
                    streamType = currentResolvedStreamType.name,
                    videoMimeType = videoMime,
                    resolutionBucket = bucket
                )
            }.getOrElse { throwable ->
                if (throwable is CancellationException) throw throwable
                Log.w(TAG, "compatibility-history lookup failed: ${throwable.sanitizedSummary()}")
                emptyList()
            }
            // Assign on Main: the engine fields are read there during format and decoder decisions.
            withContext(Dispatchers.Main.immediate) {
                if (lookupGeneration != retryGeneration) return@withContext
                val actionableRecords = records.filter(::isHighConfidenceKnownBad)
                val names = PlaybackCodecSelector.knownBadDecoderNames(actionableRecords)
                val surfaces = actionableRecords.map { it.key.surfaceType }.toSet()
                knownBadDecoderNames = names
                knownBadSurfaceTypes = surfaces
            }
        }
    }

    private fun shouldUseCompatibilityHistory(): Boolean {
        return isEffectivelyPlaybackStarted() ||
            retryAttempt > 0 ||
            videoStallRecoveryAttempt > 0 ||
            recoveryAudioDecoderPolicyOverride != null ||
            recoveryVideoDecoderPolicyOverride != null ||
            textureViewSessionFallbackAttempted
    }

    private fun isEffectivelyPlaybackStarted(): Boolean =
        hasEffectivePlaybackStarted(
            playbackStarted = playbackStarted,
            liveBufferingRecoveryArmed = liveBufferingRecoveryArmed || playbackStartedRecoveryArmed
        )

    /**
     * Live recoveries are one-shot per incident. After sustained healthy playback (playing, READY,
     * and still rendering frames when video is selected) the spent budgets are re-armed so a later,
     * independent TS end or frame stall gets its own recovery instead of ending playback.
     */
    private fun refillLiveRecoveryBudgets(
        liveStream: Boolean,
        selectedVideo: Boolean,
        stalled: Boolean,
        appStallRecoveryDeferred: Boolean
    ) {
        val tsEndSpent = liveMpegTsEndRecovery.hasAttempted
        val seekSpent = liveVideoStallRecovery.hasAttempted
        val reprepareSpent = videoStallSafeRecoveryPerformed
        val framesFlowing = !selectedVideo ||
            (hasRenderedFirstVideoFrame && videoStallDetector.lastVideoFrameAgoMs() < LIVE_RECOVERY_HEALTHY_FRAME_GAP_MS)
        val healthy = liveStream && !stalled && !appStallRecoveryDeferred && !startupTimedOut &&
            !liveMpegTsEndRecovery.isPending && !liveMpegTsEndRecovery.abandoned &&
            !startupRefreshGate.isPending &&
            _isPlaying.value && _playbackState.value == PlaybackState.READY && framesFlowing
        if (!liveRecoveryBudgetRefill.onTick(
                nowMs = SystemClock.elapsedRealtime(),
                budgetSpent = tsEndSpent || seekSpent || reprepareSpent,
                healthy = healthy
            )
        ) return
        liveMpegTsEndRecovery.rearm()
        liveVideoStallRecovery.reset()
        videoStallSafeRecoveryPerformed = false
        videoStallStopReprepareUsed = false
        Log.i(
            TAG,
            "live-recovery budget-rearmed tsEnd=$tsEndSpent seek=$seekSpent reprepare=$reprepareSpent " +
                "stableMs=${LiveRecoveryBudgetRefill.DEFAULT_STABLE_INTERVAL_MS}"
        )
    }

    private fun tryRecoverLiveMpegTsEnd(): Boolean {
        if (isDisposed || startupTimedOut || liveMpegTsEndRecovery.abandoned) return false
        if (liveMpegTsEndRecovery.isPending) return true
        val player = exoPlayer ?: return false
        val eligible = canRecoverLiveMpegTsEnd(
            streamInfo = lastStreamInfo,
            streamType = currentResolvedStreamType,
            playbackStarted = isEffectivelyPlaybackStarted(),
            playWhenReady = player.playWhenReady,
            hasIndependentSourceOwner = isPlayingTimeshiftSnapshot || activeLiveTimeshiftStreamInfo != null,
            retryPending = currentRetryPolicy?.hasPendingLoadRecovery == true || retryJob?.isActive == true ||
                startupRefreshGate.isPending
        )
        if (!liveMpegTsEndRecovery.onEnded(SystemClock.elapsedRealtime(), eligible)) {
            if (eligible) Log.w(TAG, "live-ts-end refresh-exhausted")
            return false
        }
        Log.w(TAG, "live-ts-end refresh-requested attempt=1 " +
            "target=${PlaybackLogSanitizer.sanitizeUrl(lastStreamInfo?.url.orEmpty())}")
        bufferingTracker.onRecovery()
        _playbackState.value = PlaybackState.BUFFERING
        _isPlaying.value = false
        preloadWindowManager?.clearWindow()
        player.stop()
        return true
    }

    private fun handleStartupWatchdog(action: LiveStartupWatchdog.Action) {
        val streamInfo = lastStreamInfo ?: return
        Log.w(TAG, "startup-watchdog action=$action streamType=$currentResolvedStreamType " +
            "bufferMs=${_playerStats.value.bufferedDurationMs} target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}")
        if (action == LiveStartupWatchdog.Action.REFRESH_SOURCE) {
            startupRefreshGate.begin(SystemClock.elapsedRealtime())
            preloadWindowManager?.clearWindow()
            exoPlayer?.stop()
            return
        }
        startupRefreshGate.clear()
        startupTimedOut = true
        retryJob?.cancel()
        retryJob = null
        clearSourceRetryActions()
        retryGeneration++
        currentRetryPolicy?.clearPendingLoadRecovery()
        _retryStatus.value = null
        exoPlayer?.playWhenReady = false
        exoPlayer?.stop()
        audioFocusController.onPauseOrStop()
        com.streamvault.domain.sync.AutomaticSyncActivity.stopped(this)
        _isPlaying.value = false
        _playbackState.value = PlaybackState.ERROR
        _error.tryEmit(PlayerError.SourceError(liveStartupTimeoutMessage(context)))
    }

    private fun handleVideoStall() {
        val streamInfo = lastStreamInfo ?: return
        if (exoPlayer?.currentTracks?.isTypeSelected(C.TRACK_TYPE_VIDEO) != true) return
        if (shouldDeferAppStallRecovery(
            activeMediaLoadRetry = currentRetryPolicy?.hasPendingLoadRecovery == true,
            sourceRetryPending = retryJob?.isActive == true
        )) return
        videoStallCount++
        _playerStats.value = _playerStats.value.copy(videoStallCount = videoStallCount)

        val wasPlaying = exoPlayer?.playWhenReady ?: true
        val seekPosition = exoPlayer?.currentPosition?.takeIf { it > 0L }
        val nextRecoveryAttempt = videoStallRecoveryAttempt + 1
        Log.w(
            TAG,
            "video-stall count=$videoStallCount recovered=$videoStallSafeRecoveryPerformed decoder=$selectedVideoDecoderName policy=$activeVideoDecoderPolicy surface=${_renderSurfaceType.value} target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
        )

        if (!isEffectivelyPlaybackStarted()) {
            Log.w(TAG, "video-stall ignored because playback has not started yet")
            return
        }

        videoStallRecoveryAttempt = nextRecoveryAttempt

        val player = exoPlayer
        if (player != null) {
            when (liveVideoStallRecovery.recover(
                player = player,
                livePlayback = isCurrentStreamLive(),
                loadRetryPending = shouldDeferAppStallRecovery(
                    activeMediaLoadRetry = currentRetryPolicy?.hasPendingLoadRecovery == true,
                    sourceRetryPending = retryJob?.isActive == true
                )
            )) {
                LiveVideoStallRecovery.Result.SEEKED -> {
                    bufferingTracker.onRecovery()
                    videoStallDetector.restartAfterRecoveryAttempt()
                    Log.w(TAG, "video-stall in-place-live-seek attempt=$videoStallRecoveryAttempt")
                    return
                }
                LiveVideoStallRecovery.Result.STOPPED -> {
                    recordCompatibilityFailure("VIDEO_STALL")
                    Log.w(TAG, "video-stall stopped-loading after unsuccessful or unavailable in-place recovery")
                    _error.tryEmit(
                        PlayerError.DecoderError(
                            context.getLocalizedPlayerString(R.string.player_error_video_stalled),
                            PlayerErrorReason.VIDEO_STALL
                        )
                    )
                    scheduleVideoStallStopRecovery(streamInfo, wasPlaying)
                    return
                }
                LiveVideoStallRecovery.Result.NONE -> Unit
            }
        }

        recordCompatibilityFailure("VIDEO_STALL")
        if (!videoStallSafeRecoveryPerformed) {
            videoStallSafeRecoveryPerformed = true
            if (!shouldAttemptAutomaticRecovery(
                    action = AutomaticRecoveryAction.FULL_REPREPARE,
                    resolvedStreamType = currentResolvedStreamType,
                    playbackStarted = playbackStarted
                )
            ) {
                Log.w(
                    TAG,
                    "video-stall reprepare suppressed after playback start for provider streamType=$currentResolvedStreamType"
                )
                _error.tryEmit(
                    PlayerError.DecoderError(
                        context.getLocalizedPlayerString(R.string.player_error_video_stalled_deferred),
                        PlayerErrorReason.VIDEO_STALL_DEFERRED
                    )
                )
                return
            }
            Log.w(TAG, "video-stall safe reprepare attempt=$videoStallRecoveryAttempt")
            prepareInternal(
                streamInfo = streamInfo,
                preserveRetryState = true,
                seekPositionMs = seekPosition,
                autoPlay = wasPlaying
            )
            return
        }

        if (tryVideoStallDecoderFallback(streamInfo, seekPosition, wasPlaying)) {
            return
        }

        if (_renderSurfaceType.value == PlayerRenderSurfaceType.TEXTURE_VIEW && !textureViewSessionFallbackAttempted) {
            fallbackTextureViewSurface("VIDEO_STALL")
            return
        }

        _error.tryEmit(
            PlayerError.DecoderError(
                context.getLocalizedPlayerString(R.string.player_error_video_stalled_device),
                PlayerErrorReason.VIDEO_STALL
            )
        )
    }

    /**
     * The engine owns recovery after a stall-stop: the player is IDLE, so without this nothing would
     * reconnect. Schedules ONE delayed whole-source re-prepare through the shared retry accounting
     * ([retryAttempt], [retryJob], [retryGeneration]); a second stop (or any consumed source retry)
     * ends in [PlaybackState.ERROR] so the UI offers its retry action instead of a fake PLAYING state.
     * The stop already released the provider connection, so re-preparing opens at most one.
     */
    private fun scheduleVideoStallStopRecovery(streamInfo: StreamInfo, wasPlaying: Boolean) {
        val mediaId = lastMediaId
        if (mediaId == null || videoStallStopReprepareUsed || retryAttempt > 0 || retryJob?.isActive == true) {
            Log.w(TAG, "video-stall stop recovery exhausted -> ERROR")
            _retryStatus.value = null
            _isPlaying.value = false
            _playbackState.value = PlaybackState.ERROR
            return
        }
        videoStallStopReprepareUsed = true
        val nextAttempt = resolveNextAppSourceRetryAttempt(retryAttempt)
        val scheduledGeneration = retryGeneration
        retryAttempt = nextAttempt
        _retryStatus.value = PlayerRetryStatus(
            attempt = nextAttempt,
            maxAttempts = 1,
            delayMs = VIDEO_STALL_STOP_REPREPARE_DELAY_MS
        )
        Log.w(TAG, "retry scope=source category=VIDEO_STALL attempt=$nextAttempt/1 delayMs=$VIDEO_STALL_STOP_REPREPARE_DELAY_MS")
        val run: () -> Unit = {
            prepareInternal(
                streamInfo = streamInfo,
                preserveRetryState = true,
                seekPositionMs = null,
                autoPlay = wasPlaying
            )
        }
        pendingSourceRetryAction = run
        retryJob = scope.launch {
            delay(VIDEO_STALL_STOP_REPREPARE_DELAY_MS)
            if (!isScheduledAppSourceRetryCurrent(
                    scheduledGeneration = scheduledGeneration,
                    currentGeneration = retryGeneration,
                    scheduledMediaId = mediaId,
                    currentMediaId = lastMediaId,
                    scheduledAttempt = nextAttempt,
                    currentAttempt = retryAttempt
                )
            ) return@launch
            retryJob = null
            pendingSourceRetryAction = null
            run()
        }
    }

    private fun shouldIgnoreLiveHlsStartupStall(): Boolean {
        if (currentResolvedStreamType != ResolvedStreamType.HLS) return false
        if (!isCurrentStreamLive()) return false
        if (hasRenderedFirstVideoFrame) return false
        if (prepareStartMs <= 0L) return false
        return SystemClock.elapsedRealtime() - prepareStartMs < LIVE_HLS_STARTUP_GRACE_MS
    }

    private fun tryVideoStallDecoderFallback(
        streamInfo: StreamInfo,
        seekPositionMs: Long?,
        autoPlay: Boolean
    ): Boolean {
        if (!shouldAttemptAutomaticRecovery(
                action = AutomaticRecoveryAction.DECODER_FALLBACK,
                resolvedStreamType = currentResolvedStreamType,
                playbackStarted = isEffectivelyPlaybackStarted()
            )
        ) return false
        val mediaId = lastMediaId ?: return false
        val fallbackMode = videoDecoderPreferencePolicy.onDecoderInitFailure(requestedVideoDecoderMode, mediaId) ?: return false
        val fallbackPolicy = resolveActiveDecoderPolicy(policyModeFor(requestedVideoDecoderMode, fallbackMode))
        recoveryVideoDecoderPolicyOverride = fallbackPolicy
        Log.w(
            TAG,
            "video-stall decoder fallback=$fallbackMode policy=$fallbackPolicy attempt=$videoStallRecoveryAttempt mediaId=$mediaId target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
        )
        prepareInternal(
            streamInfo = streamInfo,
            preserveRetryState = true,
            seekPositionMs = seekPositionMs,
            autoPlay = autoPlay
        )
        return true
    }

    private fun recordCompatibilityFailure(failureType: String) {
        val key = currentCompatibilityKey() ?: return
        scope.launch(Dispatchers.IO) {
            runSuspendCatching {
                playbackCompatibilityRepository.recordFailure(key, failureType)
            }.onFailure { throwable ->
                Log.w(TAG, "compatibility-history failure record skipped: ${throwable.sanitizedSummary()}")
            }
        }
    }

    private fun recordCompatibilitySuccess() {
        val key = currentCompatibilityKey() ?: return
        scope.launch(Dispatchers.IO) {
            runSuspendCatching {
                playbackCompatibilityRepository.recordSuccess(key)
            }.onFailure { throwable ->
                Log.w(TAG, "compatibility-history success record skipped: ${throwable.sanitizedSummary()}")
            }
        }
    }

    private fun currentCompatibilityKey(): PlaybackCompatibilityKey? {
        val decoder = selectedVideoDecoderName.takeUnless { it.isUnknownLike() } ?: return null
        val video = _videoFormat.value
        val width = video.width.takeIf { it > 0 } ?: _playerStats.value.width
        val mime = video.codecV ?: _playerStats.value.videoCodec
        val videoMimeType = mime.takeUnless { it.isUnknownLike() } ?: return null
        val resolutionBucket = resolutionBucket(width).takeUnless { it.isUnknownLike() } ?: return null
        return PlaybackCompatibilityKey(
            deviceFingerprint = Build.FINGERPRINT.orEmpty(),
            deviceModel = Build.MODEL.orEmpty(),
            androidSdk = Build.VERSION.SDK_INT,
            streamType = currentResolvedStreamType.name,
            videoMimeType = videoMimeType,
            resolutionBucket = resolutionBucket,
            decoderName = decoder,
            surfaceType = _renderSurfaceType.value.name
        )
    }

    private fun resolutionBucket(width: Int): String = when {
        width >= 3800 -> "4K"
        width >= 1900 -> "1080P"
        width >= 1200 -> "720P"
        width > 0 -> "SD"
        else -> "UNKNOWN"
    }

    private fun isHighConfidenceKnownBad(record: PlaybackCompatibilityRecord): Boolean {
        val key = record.key
        if (record.failureCount < KNOWN_BAD_FAILURE_THRESHOLD) return false
        if (record.lastSucceededAt > record.lastFailedAt) return false
        if (key.videoMimeType.isUnknownLike()) return false
        if (key.resolutionBucket.isUnknownLike()) return false
        if (key.decoderName.isUnknownLike()) return false
        if (key.surfaceType.isUnknownLike()) return false
        return true
    }

    private fun String.isUnknownLike(): Boolean {
        val normalized = trim().lowercase(java.util.Locale.ROOT)
        return normalized.isEmpty() || normalized == "unknown"
    }

    private fun Throwable.sanitizedSummary(): String {
        val type = this::class.java.simpleName.ifBlank { "Throwable" }
        return "$type: ${PlaybackLogSanitizer.sanitizeMessage(message)}"
    }

    private fun shouldFallbackTextureViewBeforeFirstFrame(stats: PlayerStats): Boolean {
        return shouldFallbackTextureViewWithoutFirstFrame(
            renderSurfaceType = _renderSurfaceType.value,
            sessionSurfaceModeOverride = sessionSurfaceModeOverride,
            fallbackAttempted = textureViewSessionFallbackAttempted,
            hasStreamInfo = lastStreamInfo != null,
            hasRenderedFirstVideoFrame = hasRenderedFirstVideoFrame,
            isCurrentStreamLive = isCurrentStreamLive(),
            playbackState = _playbackState.value,
            elapsedSincePrepareMs = SystemClock.elapsedRealtime() - prepareStartMs,
            startupTimeoutMs = TEXTURE_VIEW_STARTUP_TIMEOUT_MS,
            bufferedDurationMs = stats.bufferedDurationMs,
            bufferedStartupThresholdMs = TEXTURE_VIEW_BUFFERED_STARTUP_THRESHOLD_MS,
            selectedVideoDecoderName = selectedVideoDecoderName
        )
    }

    private fun fallbackTextureViewSurface(reason: String) {
        val streamInfo = lastStreamInfo ?: return
        if (_renderSurfaceType.value != PlayerRenderSurfaceType.TEXTURE_VIEW) return
        if (textureViewSessionFallbackAttempted) return

        textureViewSessionFallbackAttempted = true
        sessionSurfaceModeOverride = PlayerSurfaceMode.SURFACE_VIEW
        updateRenderSurfaceForMode()
        recordCompatibilityFailure("TEXTURE_VIEW_$reason")

        val wasPlaying = exoPlayer?.playWhenReady ?: true
        val seekPosition = exoPlayer?.currentPosition?.takeIf {
            currentStreamPreservesPositionOnReprepare() && it > 0L
        }
        Log.w(
            TAG,
            "texture-view fallback reason=$reason decoder=$selectedVideoDecoderName policy=$activeVideoDecoderPolicy target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
        )

        viewBinder.attachPlayer(null)
        prepareInternal(
            streamInfo = streamInfo,
            preserveRetryState = true,
            seekPositionMs = seekPosition,
            autoPlay = wasPlaying
        )
    }

    private fun currentStreamPreservesPositionOnReprepare(): Boolean = preservesPositionOnReprepare(
        currentResolvedStreamType,
        lastStreamInfo?.playbackContentKind ?: PlaybackContentKind.UNKNOWN
    )

    private fun isCurrentStreamLive(): Boolean = isLivePlayback(
        lastStreamInfo?.playbackContentKind ?: PlaybackContentKind.UNKNOWN,
        currentResolvedStreamType
    )

    private fun handleAudioRendererIssue(error: Exception, source: String) {
        if (source == "audio-sink") {
            // Media3 retries AudioTrack writes and recovers from underruns (e.g. after an HDMI route change)
            // on its own; recreating here would re-prepare and jump live to the edge. Only recreate if
            // playback has not progressed shortly after the sink error.
            if (audioSinkCheckPending) {
                audioSinkErrorsDuringCheck++
                return
            }
            val playerAtError = exoPlayer ?: return
            val mediaIdAtError = lastMediaId
            val generationAtError = retryGeneration
            val positionAtError = playerAtError.currentPosition
            audioSinkCheckPending = true
            audioSinkErrorsDuringCheck = 0
            Log.w(
                TAG,
                "audio-sink-error deferred-check message=${PlaybackLogSanitizer.sanitizeMessage(error.message)}"
            )
            preloadPriorityHandler.postDelayed({
                audioSinkCheckPending = false
                val errorsDuringCheck = audioSinkErrorsDuringCheck
                audioSinkErrorsDuringCheck = 0
                if (isDisposed || exoPlayer !== playerAtError ||
                    retryGeneration != generationAtError || lastMediaId != mediaIdAtError
                ) return@postDelayed
                val progressed = audioSinkPlaybackHealthy(
                    playWhenReady = playerAtError.playWhenReady,
                    isReady = playerAtError.playbackState == Player.STATE_READY,
                    isPlaying = playerAtError.isPlaying,
                    positionDeltaMs = playerAtError.currentPosition - positionAtError,
                    sinkErrorsDuringCheck = errorsDuringCheck
                )
                if (progressed) {
                    Log.i(TAG, "audio-sink-error self-recovered; no recreate")
                } else {
                    Log.w(TAG, "audio-sink-error persisted errorsDuringCheck=$errorsDuringCheck; recreating")
                    handleAudioRendererIssue(error, "audio-sink-confirmed")
                }
            }, AUDIO_SINK_PROGRESS_CHECK_MS)
            return
        }
        val streamInfo = lastStreamInfo ?: return
        val mediaId = lastMediaId ?: return
        if (isDisposed || exoPlayer?.playWhenReady != true) return
        if (!audioRendererRecoveryPolicy.shouldRecover(mediaId, SystemClock.elapsedRealtime())) {
            Log.w(
                TAG,
                "audio-renderer-recovery-suppressed source=$source target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)} " +
                    "message=${PlaybackLogSanitizer.sanitizeMessage(error.message)}"
            )
            return
        }

        Log.w(
            TAG,
            "audio-renderer-recover source=$source target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)} " +
                "message=${PlaybackLogSanitizer.sanitizeMessage(error.message)}"
        )
        val playerAtError = exoPlayer
        val generationAtError = retryGeneration
        preloadPriorityHandler.post {
            if (isDisposed || exoPlayer !== playerAtError ||
                retryGeneration != generationAtError || lastMediaId != mediaId
            ) return@post
            if (source == "audio-codec" && tryFfmpegAudioFallback(
                    trigger = "audio-renderer-$source",
                    mimeTypes = audioMimeTypes(),
                    detail = error.message
                )
            ) return@post
            if (source == "audio-sink-confirmed") {
                val encodedMimes = audioMimeTypes()
                    .filter { it != MimeTypes.AUDIO_RAW }
                    .mapNotNull(SelectivePassthroughAudioOutputProvider::normalizeMimeType)
                if (encodedMimes.isNotEmpty()) {
                    sessionBlockedPassthroughMimeTypes = sessionBlockedPassthroughMimeTypes + encodedMimes
                    if (tryFfmpegAudioFallback(
                            trigger = "audio-renderer-$source",
                            mimeTypes = encodedMimes,
                            detail = error.message
                        )
                    ) return@post
                }
            }

            val seekPosition = exoPlayer?.currentPosition?.takeIf {
                currentStreamPreservesPositionOnReprepare() && it > 0L
            }
            recreatePlayer() // A new sink is required after an AudioTrack failure.
            prepareInternal(
                streamInfo = streamInfo,
                preserveRetryState = true,
                seekPositionMs = seekPosition,
                autoPlay = true
            )
        }
    }

    private fun tryFfmpegAudioFallback(
        trigger: String,
        mimeTypes: List<String>,
        detail: String?
    ): Boolean {
        val streamInfo = lastStreamInfo ?: return false
        val mediaId = lastMediaId ?: return false
        val availability = ffmpegExtensionSupport.availability()
        ffmpegAvailability = availability
        if (!availability.available) {
            compatibilityDecisionSource = "FFMPEG_UNAVAILABLE"
            Log.w(
                TAG,
                "ffmpeg-audio-fallback unavailable trigger=$trigger target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
            )
            return false
        }
        val supportedMimeTypes = ffmpegExtensionSupport.supportedAudioMimeTypes(mimeTypes)
        val effectiveSupportedMimeTypes = if (mimeTypes.isEmpty()) listOf("<unknown>") else supportedMimeTypes
        if (mimeTypes.isNotEmpty() && supportedMimeTypes.isEmpty()) {
            compatibilityDecisionSource = "FFMPEG_UNSUPPORTED_AUDIO"
            Log.w(
                TAG,
                "ffmpeg-audio-fallback unsupported trigger=$trigger mimeTypes=${mimeTypes.joinToString()} target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
            )
            return false
        }
        // Decide without consuming the per-media fallback budget; it is consumed below only once the
        // re-prepare is actually going to start.
        val fallbackMode = DecoderMode.SOFTWARE.takeIf {
            requestedAudioDecoderMode == DecoderMode.AUTO &&
                audioDecoderPreferencePolicy.preferredMode(requestedAudioDecoderMode, mediaId) != DecoderMode.SOFTWARE
        }
        if (
            !shouldAttemptFfmpegAudioFallback(
                FfmpegAudioFallbackRequest(
                    requestedMode = requestedAudioDecoderMode,
                    extensionAvailable = availability.available,
                    supportedMimeTypes = effectiveSupportedMimeTypes,
                    fallbackMode = fallbackMode
                )
            )
        ) {
            return false
        }
        audioDecoderPreferencePolicy.onDecoderInitFailure(requestedAudioDecoderMode, mediaId)
        val blockedMimes = supportedMimeTypes.mapNotNull(SelectivePassthroughAudioOutputProvider::normalizeMimeType)
        if (blockedMimes.isNotEmpty()) {
            sessionBlockedPassthroughMimeTypes = sessionBlockedPassthroughMimeTypes + blockedMimes
        }
        compatibilityDecisionSource = "FFMPEG_RETRY:$trigger"
        pendingLearnedAudioFallback = PendingLearnedAudioFallback(
            mediaId = mediaId,
            streamType = currentResolvedStreamType.name,
            audioMimeTypes = supportedMimeTypes,
            detail = detail
        )
        audioOutputPath = "FFMPEG_RETRY_PENDING"

        val wasPlaying = exoPlayer?.playWhenReady ?: true
        val seekPosition = exoPlayer?.currentPosition
            ?.takeIf { currentStreamPreservesPositionOnReprepare() && it > 0L }
        Log.w(
            TAG,
            "ffmpeg-audio-fallback retry trigger=$trigger supportedMimeTypes=${effectiveSupportedMimeTypes.joinToString()} version=${availability.version ?: "unknown"} target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)} detail=${PlaybackLogSanitizer.sanitizeMessage(detail)}"
        )

        retryJob?.cancel()
        retryJob = null
        clearSourceRetryActions()
        _retryStatus.value = null
        prepareInternal(
            streamInfo = streamInfo,
            preserveRetryState = false,
            seekPositionMs = seekPosition,
            autoPlay = wasPlaying
        )
        return true
    }

    private fun audioMimeTypes(
        tracks: androidx.media3.common.Tracks? = exoPlayer?.currentTracks
    ): List<String> {
        val fromTracks = tracks?.groups
            ?.filter { it.mediaTrackGroup.type == C.TRACK_TYPE_AUDIO }
            ?.flatMap { group ->
                (0 until group.length).mapNotNull { index ->
                    group.mediaTrackGroup.getFormat(index).sampleMimeType
                }
            }
            ?.distinct()
            .orEmpty()
        if (fromTracks.isNotEmpty()) return fromTracks
        val codec = _playerStats.value.audioCodec
        return codec.takeUnless { it.isBlank() || it.equals("Unknown", ignoreCase = true) }
            ?.let(::listOf)
            .orEmpty()
    }

    private fun logFfmpegAvailability() {
        val availability = ffmpegAvailability
        Log.i(
            TAG,
            "ffmpeg-extension available=${availability.available} version=${availability.version ?: "unavailable"}"
        )
    }

    private fun buildPlaybackSupportSnapshot(): String = buildString {
        appendLine("StreamVault Playback Support Snapshot")
        appendLine("requestedAudioDecoderMode=$requestedAudioDecoderMode")
        appendLine("requestedVideoDecoderMode=$requestedVideoDecoderMode")
        appendLine("activeAudioDecoderMode=$activeAudioDecoderMode")
        appendLine("activeVideoDecoderMode=$activeVideoDecoderMode")
        appendLine("activeAudioDecoderPolicy=$activeAudioDecoderPolicy")
        appendLine("activeVideoDecoderPolicy=$activeVideoDecoderPolicy")
        appendLine("audioOutputPreference=$audioOutputPreference")
        appendLine("compatibilityDecisionSource=$compatibilityDecisionSource")
        appendLine("ffmpegAvailable=${ffmpegAvailability.available}")
        appendLine("ffmpegVersion=${ffmpegAvailability.version ?: "unavailable"}")
        appendLine("audioOutputPath=$audioOutputPath")
        appendLine("audioEscalationLevel=${audioPathWatchdog.escalationLevel}")
        appendLine("safePcm16Stereo=$playerSafePcm16StereoActive")
        appendLine("audioSessionId=$currentAudioSessionId")
        appendLine("audioTrackConfig=$lastAudioTrackConfigSummary")
        appendLine("videoDecoderName=$selectedVideoDecoderName")
        appendLine("audioDecoderName=$selectedAudioDecoderName")
        appendLine("videoCodec=${_playerStats.value.videoCodec}")
        appendLine("audioCodec=${_playerStats.value.audioCodec}")
        appendLine("streamType=$currentResolvedStreamType")
        appendLine("target=${PlaybackLogSanitizer.sanitizeUrl(lastStreamInfo?.url)}")
        appendLine("lastError=${PlaybackLogSanitizer.sanitizeMessage(lastSupportErrorMessage)}")
        append(audioDiagnosticLog.formatForSupportSnapshot())
    }

    private fun shouldRefreshPlaybackSupportSnapshot(): Boolean {
        if (!isLowMemoryPlaybackDevice) return true
        return _playbackState.value != PlaybackState.BUFFERING || _playerStats.value.ttffMs > 0L
    }

    private fun resolveStartupAudioOutputPath(): String = when {
        audioOutputPreference == AudioOutputPreference.PREFER_PASSTHROUGH -> "PASSTHROUGH_PREFERRED"
        audioOutputPreference == AudioOutputPreference.DISABLE_PASSTHROUGH -> "PASSTHROUGH_DISABLED"
        activeAudioDecoderMode == DecoderMode.SOFTWARE -> "SOFTWARE_PREFERRED"
        else -> "AUTO"
    }

    private fun classifyAudioOutputPath(decoderName: String): String {
        val normalized = decoderName.lowercase()
        return when {
            "ffmpeg" in normalized -> "FFMPEG_SOFTWARE"
            activeAudioDecoderMode == DecoderMode.SOFTWARE -> "PLATFORM_SOFTWARE"
            else -> "PLATFORM_DECODER"
        }
    }

    private fun buildPlaybackPreparationPlan(
        streamInfo: StreamInfo,
        preload: Boolean,
        playbackStarted: () -> Boolean
    ): PlaybackPreparationPlan {
        val resolvedStreamType = StreamTypeResolver.resolve(streamInfo)
        val timeoutProfile = PlayerTimeoutProfile.resolve(streamInfo, resolvedStreamType, preload = preload)
        val retryContext = PlaybackRetryContext(
            resolvedStreamType = resolvedStreamType,
            timeoutProfile = timeoutProfile,
            playbackContentKind = streamInfo.playbackContentKind
        )
        return PlaybackPreparationPlan(
            resolvedStreamType = resolvedStreamType,
            timeoutProfile = timeoutProfile,
            retryContext = retryContext,
            retryPolicy = PlayerRetryPolicy(
                streamContext = retryContext,
                fastRetryOnTransientFailures = { fastRetryOnTransientFailures },
                onLoadRecoveryChanged = {
                    preloadPriorityHandler.post { updateForegroundPreloadPriority() }
                },
                playbackStarted = { playbackStarted() }
            )
        )
    }

    private fun forceAmbiguousDecoderSoftwareFallback(
        audioFallbackMode: DecoderMode?,
        videoFallbackMode: DecoderMode?
    ): Boolean {
        if (!shouldForceSoftwareForAmbiguousDecoderFallback(audioFallbackMode, videoFallbackMode)) {
            return false
        }
        if (audioFallbackMode == DecoderMode.SOFTWARE) {
            recoveryAudioDecoderModeOverride = DecoderMode.SOFTWARE
            recoveryAudioDecoderPolicyOverride = ActiveDecoderPolicy.SOFTWARE_PREFERRED
        }
        if (videoFallbackMode == DecoderMode.SOFTWARE) {
            recoveryVideoDecoderModeOverride = DecoderMode.SOFTWARE
            recoveryVideoDecoderPolicyOverride = ActiveDecoderPolicy.SOFTWARE_PREFERRED
        }
        return true
    }

    private fun rememberFailedVideoDecoder(error: Throwable) {
        if (requestedVideoDecoderMode != DecoderMode.AUTO) return
        val name = failedVideoDecoderName(error) ?: return
        sessionFailedVideoDecoderNames = sessionFailedVideoDecoderNames + name
        Log.w(TAG, "decoder-avoid video decoder=$name after failure")
    }

    private fun clearDecoderRecoveryOverrides() {
        recoveryAudioDecoderModeOverride = null
        recoveryVideoDecoderModeOverride = null
        recoveryAudioDecoderPolicyOverride = null
        recoveryVideoDecoderPolicyOverride = null
    }

    private fun handlePlaybackSetupFailure(
        error: Exception,
        streamInfo: StreamInfo,
        mediaId: String,
        seekPositionMs: Long?,
        autoPlay: Boolean
    ) {
        val category = PlayerErrorClassifier.classify(error)
        Log.e(
            TAG,
            "prepare-failed category=$category audioDecoderPreference=$activeAudioDecoderMode videoDecoderPreference=$activeVideoDecoderMode audioPolicy=$activeAudioDecoderPolicy videoPolicy=$activeVideoDecoderPolicy target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)} message=${PlaybackLogSanitizer.sanitizeMessage(error.message)}",
            error
        )

        if (category == PlaybackErrorCategory.DECODER || category == PlaybackErrorCategory.FORMAT_UNSUPPORTED) {
            recordCompatibilityFailure("DECODER_INIT")
            rememberFailedVideoDecoder(error)
            val audioFallbackMode = audioDecoderPreferencePolicy.onDecoderInitFailure(
                requestedAudioDecoderMode,
                mediaId
            )
            val videoFallbackMode = videoDecoderPreferencePolicy.onDecoderInitFailure(
                requestedVideoDecoderMode,
                mediaId
            )
            if (forceAmbiguousDecoderSoftwareFallback(audioFallbackMode, videoFallbackMode)) {
                Log.w(
                    TAG,
                    "decoder-setup audioFallback=$audioFallbackMode videoFallback=$videoFallbackMode mediaId=$mediaId target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
                )
                recreatePlayer()
                prepareInternal(streamInfo, preserveRetryState = true, seekPositionMs = seekPositionMs, autoPlay = autoPlay)
                return
            }
        }

        recreatePlayer()
        _retryStatus.value = null
        lastSupportErrorMessage = error.message
        _error.tryEmit(PlayerError.fromException(error, context))
        _playbackState.value = PlaybackState.ERROR
    }

    private fun clearSourceRetryActions() {
        pendingSourceRetryAction = null
        deferredSourceRetryAction = null
    }

    private fun handlePlaybackError(error: PlaybackException) {
        retryJob?.cancel()
        retryJob = null
        clearSourceRetryActions()
        val streamInfo = lastStreamInfo
        val mediaId = lastMediaId
        val retryPolicy = currentRetryPolicy
        val retryContext = currentRetryContext
        val category = PlayerErrorClassifier.classify(error)
        val effectivePlaybackStarted = isEffectivelyPlaybackStarted()

        if (streamInfo == null || mediaId == null || retryPolicy == null || retryContext == null) {
            pendingRetrySeekPositionOverrideMs = null
            _retryStatus.value = null
            lastSupportErrorMessage = error.message
            _error.tryEmit(PlayerError.fromException(error, context))
            _playbackState.value = PlaybackState.ERROR
            return
        }

        if (shouldRetryUnrecognizedSourceAsHls(
                error = error,
                resolvedStreamType = currentResolvedStreamType,
                declaredStreamType = streamInfo.streamType,
                playbackStarted = effectivePlaybackStarted,
                alreadyRetriedAsHls = hlsFormatRetryMediaId == mediaId
            )
        ) {
            hlsFormatRetryMediaId = mediaId
            Log.w(
                TAG,
                "source-unrecognized retry-as-hls resolvedStreamType=$currentResolvedStreamType " +
                    "target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
            )
            prepareInternal(
                streamInfo.copy(streamType = com.streamvault.domain.model.StreamType.HLS),
                preserveRetryState = true,
                seekPositionMs = null,
                autoPlay = exoPlayer?.playWhenReady ?: true
            )
            return
        }

        if (category == PlaybackErrorCategory.DECODER || category == PlaybackErrorCategory.FORMAT_UNSUPPORTED) {
            val keepHardwareForLiveHls = currentResolvedStreamType == ResolvedStreamType.HLS && isCurrentStreamLive()
            val fallbackMode = if (keepHardwareForLiveHls) {
                null
            } else {
                // Fall back only on the side that failed; an unidentified renderer keeps the old both-sides fallback.
                val failedSide = decoderFailureSide(error)
                if (failedSide != DecoderFailureSide.AUDIO) rememberFailedVideoDecoder(error)
                val audioFallbackMode = if (failedSide != DecoderFailureSide.VIDEO) {
                    audioDecoderPreferencePolicy.onDecoderInitFailure(requestedAudioDecoderMode, mediaId)
                } else {
                    null
                }
                val videoFallbackMode = if (failedSide != DecoderFailureSide.AUDIO) {
                    videoDecoderPreferencePolicy.onDecoderInitFailure(requestedVideoDecoderMode, mediaId)
                } else {
                    null
                }
                if (forceAmbiguousDecoderSoftwareFallback(audioFallbackMode, videoFallbackMode)) {
                    DecoderMode.SOFTWARE
                } else {
                    null
                }
            }
            if (fallbackMode != null) {
                Log.w(
                    TAG,
                    "decoder-preference fallback=$fallbackMode mediaId=$mediaId target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
                )
                // Keep the user's pause, and do not seek a re-prepared live window by position
                // (it can land at the window start or raise BehindLiveWindow).
                val resumePosition = exoPlayer?.currentPosition?.takeIf {
                    currentStreamPreservesPositionOnReprepare() && it > 0L
                }
                prepareInternal(
                    streamInfo,
                    preserveRetryState = true,
                    seekPositionMs = resumePosition,
                    autoPlay = enginePlayIntent()
                )
                return
            } else if (keepHardwareForLiveHls) {
                Log.w(
                    TAG,
                    "decoder-preference retained-hardware live-hls target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
                )
            }
        }

        retryPolicy.clearPendingLoadRecovery()
        val nextAttempt = resolveNextAppSourceRetryAttempt(retryAttempt)
        if (retryPolicy.shouldRetryWholeSource(error, effectivePlaybackStarted, nextAttempt)) {
            val mediaRefusalRefresh = retryPolicy.isLiveMediaRefusal(error)
            val delayMs = retryPolicy.retryDelayMs(error, nextAttempt)
            val player = exoPlayer
            val retrySeekPositionMs = resolveRetrySeekPositionMs(
                category = category,
                resolvedStreamType = currentResolvedStreamType,
                currentPositionMs = player?.currentPosition,
                durationMs = player?.duration,
                isCurrentMediaItemLive = player?.isCurrentMediaItemLive == true,
                playbackStarted = effectivePlaybackStarted,
                playbackContentKind = streamInfo.playbackContentKind
            )
            // retryGeneration captured and checked on Main — safe with
            // Dispatchers.Main.immediate. If the scope dispatcher is ever changed
            // (e.g. in tests), convert retryGeneration to AtomicLong.
            val scheduledRetryGeneration = retryGeneration
            retryAttempt = nextAttempt
            _retryStatus.value = PlayerRetryStatus(
                attempt = nextAttempt,
                maxAttempts = retryPolicy.maxWholeSourceRetryAttempts(error, effectivePlaybackStarted),
                delayMs = delayMs
            )
            Log.w(
                TAG,
                "retry scope=source category=$category attempt=$nextAttempt/" +
                    "${retryPolicy.maxWholeSourceRetryAttempts(error, effectivePlaybackStarted)} " +
                    "delayMs=$delayMs reason=${retryPolicy.retryReason(error)} " +
                    "errorCode=${error.errorCodeName} causeChain=${formatErrorCauseChain(error)} " +
                    "target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)}"
            )
            val runSourceRetry: () -> Unit = {
                val scheduledSeekPositionMs = resolveScheduledRetrySeekPositionMs(
                    category = category,
                    plannedPositionMs = retrySeekPositionMs,
                    userSeekOverrideMs = pendingRetrySeekPositionOverrideMs
                )
                pendingRetrySeekPositionOverrideMs = null
                if (category == PlaybackErrorCategory.LIVE_WINDOW &&
                    currentResolvedStreamType != ResolvedStreamType.MPEG_TS_LIVE
                ) {
                    exoPlayer?.seekToDefaultPosition()
                }
                prepareInternal(
                    streamInfo,
                    preserveRetryState = category == PlaybackErrorCategory.LIVE_WINDOW ||
                        shouldPreservePlaybackStateForRetry(
                            category = category,
                            playbackStarted = effectivePlaybackStarted,
                            liveBufferingRecoveryArmed = false
                        ),
                    seekPositionMs = scheduledSeekPositionMs,
                    autoPlay = if (mediaRefusalRefresh) exoPlayer?.playWhenReady == true else true
                )
            }
            pendingSourceRetryAction = runSourceRetry
            retryJob = scope.launch {
                delay(delayMs)
                if (!isScheduledAppSourceRetryCurrent(
                        scheduledGeneration = scheduledRetryGeneration,
                        currentGeneration = retryGeneration,
                        scheduledMediaId = mediaId,
                        currentMediaId = lastMediaId,
                        scheduledAttempt = nextAttempt,
                        currentAttempt = retryAttempt
                    )
                ) {
                    return@launch
                }
                retryJob = null
                pendingSourceRetryAction = null
                runSourceRetry()
            }
            return
        }

        pendingRetrySeekPositionOverrideMs = null
        _retryStatus.value = null
        val failureReason = if (retryPolicy.isLiveMediaRefusal(error)) {
            "live-media-refusal-budget-exhausted"
        } else retryPolicy.retryReason(error)
        Log.e(
            TAG,
            "fatal-error category=$category reason=$failureReason " +
                "errorCode=${error.errorCodeName} causeChain=${formatErrorCauseChain(error)} " +
                "target=${PlaybackLogSanitizer.sanitizeUrl(streamInfo.url)} message=${PlaybackLogSanitizer.sanitizeMessage(error.message)}"
        )
        lastSupportErrorMessage = error.message
        _error.tryEmit(PlayerError.fromException(error, context))
        _playbackState.value = PlaybackState.ERROR
    }

    private fun formatErrorCauseChain(error: Throwable): String {
        return generateSequence(error) { it.cause }
            .take(6)
            .joinToString(" <- ") { cause ->
                val className = cause::class.java.simpleName.ifBlank { cause::class.java.name }
                val message = PlaybackLogSanitizer.sanitizeMessage(cause.message)
                "$className($message)"
            }
            .take(600)
    }
}

/**
 * Whether play() must re-prepare because playback stopped on a fatal error. ExoPlayer reports
 * STATE_IDLE right after onPlayerError, which overwrites ERROR in the engine state, so the player's
 * retained error is the reliable signal; a pending source retry restarts playback by itself.
 */
internal fun shouldRestartAfterFatalError(
    playerHasError: Boolean,
    engineStateIsError: Boolean,
    playerIdle: Boolean,
    retryPending: Boolean
): Boolean = playerIdle && !retryPending && (playerHasError || engineStateIsError)
