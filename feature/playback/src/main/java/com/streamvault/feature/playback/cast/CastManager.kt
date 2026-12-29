package com.streamvault.feature.playback.cast

import com.google.android.gms.common.ConnectionResult
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.HlsSegmentFormat
import com.google.android.gms.cast.HlsVideoSegmentFormat
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.GoogleApiAvailability
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.repository.DownloadManager
import com.streamvault.domain.util.LivePlaybackSessionRegistry
import com.streamvault.feature.playback.api.CastHlsSegmentFormat
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.feature.playback.api.CastTrackPreferences
import com.streamvault.feature.playback.api.CastUrlRewriter
import com.streamvault.player.castbridge.CastAudioBridge
import com.streamvault.player.castbridge.CastBridgeAudioTrack
import com.streamvault.player.castbridge.CastBridgeRequest
import com.streamvault.player.castbridge.CastBridgeState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CastManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val castUrlRewriter: CastUrlRewriter,
    private val subtitlePreparer: CastSubtitlePreparer,
    private val audioBridge: CastAudioBridge,
    private val mediaServer: CastMediaServer,
    private val bridgeForeground: CastBridgeForegroundController,
    liveSessions: LivePlaybackSessionRegistry,
    downloadManager: DownloadManager,
    private val progressSaver: CastProgressSaver
) {

    private val _connectionState = MutableStateFlow(CastConnectionState.UNAVAILABLE)
    val connectionState: StateFlow<CastConnectionState> = _connectionState.asStateFlow()

    private val _playbackEvents = MutableSharedFlow<CastPlaybackEvent>(extraBufferCapacity = 8)
    val playbackEvents: SharedFlow<CastPlaybackEvent> = _playbackEvents.asSharedFlow()

    private var castContext: CastContext? = null
    private var initialized = false
    private var pendingRequest: PendingCast? = null
    /** The item of the newest cast request, which may still be on its way. */
    private var requestedItemKey: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Deferred<Boolean>? = null
    /** Also a cancelled load, which may still be closing its provider connection. */
    private var lastLoadJob: Job? = null
    private val _audioTracks = MutableStateFlow<List<CastBridgeAudioTrack>>(emptyList())
    /** Audio tracks of the item the phone converts, the one being cast marked; empty when it converts none. */
    val audioTracks: StateFlow<List<CastBridgeAudioTrack>> = _audioTracks.asStateFlow()
    /** The newest conversion that was started, which a track choice starts again. */
    private var conversionCast: PendingCast? = null
    /** The track chosen during this session, with the item it belongs to. */
    private var chosenAudio: Pair<String, CastBridgeAudioTrack>? = null
    /** Counts load attempts, so the result of a replaced one is not reported. */
    private var loadGeneration = 0

    /**
     * A cast waiting for its session. [direct] is what the receiver can fetch itself, or null when
     * only the phone can serve it; [bridge] asks the phone to convert the audio.
     */
    private class PendingCast(
        val title: String,
        val direct: CastMediaRequest?,
        val bridged: CastMediaRequest?,
        val bridge: CastAudioBridgeSource?,
        val progressItem: PlaybackHistory?,
        val itemKey: String?,
        /** The same item again with another audio track, from where the receiver was. */
        val audioTrackChange: Boolean = false
    )

    /** The phone's converted-audio stream that the receiver plays now. */
    private class ActiveBridge(val started: CastBridgeStarter.Started, val title: String) {
        val session = started.session
        val url = started.url
        var client: RemoteMediaClient? = null
        val receiver = CastBridgeReceiverWatch(url)
        var watchJob: Job? = null
    }

    private var activeBridge: ActiveBridge? = null
    private val bridgeStarter =
        CastBridgeStarter(audioBridge, mediaServer, bridgeForeground, liveSessions, downloadManager)

    /** True while the phone converts, or starts to convert, a stream for the receiver. */
    val isConverting: Boolean get() = bridgeStarter.isBusy
    private val bridgeStatusCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = checkBridgeStillPlaying()
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    /** What the last load was for, so that Play can start it again once the receiver finished it. */
    private var lastLoaded: PendingCast? = null
    private var lastLoadedConversion = CastAudioConversion.NONE
    private val replayWatch = CastReplayWatch()
    private val remoteProgress = CastRemoteProgressTracker()
    private var progressClient: RemoteMediaClient? = null
    /** The media this app last loaded; positions of other media are not this item's. */
    private var loadedUrl: String? = null
    private var lastProgressSaveMs = 0L
    private val progressListener = RemoteMediaClient.ProgressListener { progress, duration ->
        if (progressClient?.mediaInfo?.contentId == loadedUrl) {
            remoteProgress.onProgress(progress, duration)
            if (System.nanoTime() / 1_000_000L - lastProgressSaveMs >= PROGRESS_SAVE_INTERVAL_MS) {
                saveRemoteProgress()
            }
        }
        publishRemotePlayback()
    }
    private val _remotePlayback = MutableStateFlow<CastRemotePlayback?>(null)
    val remotePlayback: StateFlow<CastRemotePlayback?> = _remotePlayback.asStateFlow()
    private val remoteStateCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            publishRemotePlayback()
            // Ended or stopped from the TV: nothing may load after it, so save how far it got now.
            if (progressClient?.playerState == MediaStatus.PLAYER_STATE_IDLE) saveRemoteProgress()
        }
    }
    /** A seek the receiver has not confirmed yet, so quick skips add up. */
    private var pendingSeekMs: Long? = null

    private fun publishRemotePlayback() {
        val client = progressClient ?: return
        replayWatch.onStatus(client.mediaInfo?.contentId, client.playerState, client.idleReason)
        _remotePlayback.value = CastRemotePlayback(
            isPlaying = !client.isPaused && client.playerState != MediaStatus.PLAYER_STATE_IDLE,
            positionMs = pendingSeekMs ?: client.approximateStreamPosition,
            durationMs = if (client.isLiveStream) 0L else client.streamDuration.coerceAtLeast(0L)
        )
    }

    /** Transport for the media this app loaded; no-ops without a receiver. */
    fun play() {
        val client = progressClient ?: return
        // A finished item is gone from the receiver: Play has to load it again.
        if (replayWatch.finished) replay() else client.play()
    }

    private fun replay() {
        val session = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected } ?: return
        val last = lastLoaded ?: return
        // A second press while this loads must not load again.
        replayWatch.onLoad(null)
        val converted = lastLoadedConversion == CastAudioConversion.CONVERTED
        launchPendingCast(
            session,
            PendingCast(
                title = last.title,
                direct = last.direct?.copy(startPositionMs = 0L),
                bridged = last.bridged?.takeIf { converted }?.copy(startPositionMs = 0L),
                bridge = last.bridge?.takeIf { converted },
                progressItem = last.progressItem,
                itemKey = last.itemKey
            )
        )
    }

    /**
     * Converts the item again with the audio track [trackId] of [audioTracks], from where the
     * receiver is, or from the live edge. False when there is nothing to change: the track is being
     * cast, [itemKey] is not the item being converted, or no receiver is connected.
     * [releaseLocalPlayback] is that of the player asking.
     */
    fun selectAudioTrack(trackId: String, itemKey: String?, releaseLocalPlayback: () -> Unit): Boolean {
        val current = conversionCast?.takeIf { it.itemKey == itemKey } ?: return false
        val bridge = current.bridge ?: return false
        val bridged = current.bridged ?: return false
        val track = _audioTracks.value.firstOrNull { it.id == trackId && !it.isSelected } ?: return false
        val session = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected } ?: return false
        val positionMs = if (bridged.isLive) 0L else receiverPositionMs(bridged.startPositionMs)
        // Ending the old conversion may leave the receiver without a position.
        remoteProgress.onProgress(positionMs)
        saveRemoteProgress()
        chosenAudio = itemKey?.let { it to track }
        launchPendingCast(
            session,
            PendingCast(
                title = current.title,
                // Should the conversion fail, the receiver is asked for that language itself.
                direct = current.direct?.let {
                    it.copy(
                        startPositionMs = positionMs,
                        trackPreferences = it.trackPreferences.copy(
                            audioLanguage = track.language ?: it.trackPreferences.audioLanguage
                        )
                    )
                },
                bridged = bridged.copy(startPositionMs = positionMs),
                bridge = bridge.withAudioTrack(track, releaseLocalPlayback),
                progressItem = current.progressItem,
                itemKey = current.itemKey,
                audioTrackChange = true
            )
        )
        return true
    }

    /** Where the receiver is in the item being converted, which started at [startPositionMs]. */
    private fun receiverPositionMs(startPositionMs: Long): Long {
        // While it is still being converted, the receiver knows nothing newer.
        if (loadJob?.isActive == true) return startPositionMs
        pendingSeekMs?.let { return it }
        val client = progressClient?.takeIf { it.mediaInfo?.contentId == loadedUrl }
        return client?.approximateStreamPosition?.takeIf { it > 0L }
            ?: remoteProgress.peek()?.positionMs
            ?: startPositionMs
    }

    /** The phone converts nothing for the receiver any more. */
    private fun endConversion() {
        conversionCast = null
        _audioTracks.value = emptyList()
    }

    fun pause() {
        progressClient?.pause()
    }

    fun seekTo(positionMs: Long) {
        val client = progressClient ?: return
        val target = positionMs.coerceAtLeast(0L)
        pendingSeekMs = target
        publishRemotePlayback()
        client.seek(MediaSeekOptions.Builder().setPosition(target).build()).setResultCallback {
            if (pendingSeekMs == target) pendingSeekMs = null
            publishRemotePlayback()
        }
    }

    fun seekBy(deltaMs: Long) {
        val client = progressClient ?: return
        val durationMs = if (client.isLiveStream) 0L else client.streamDuration
        seekTo(castSkipTargetMs(pendingSeekMs ?: client.approximateStreamPosition, deltaMs, durationMs))
    }

    fun seekToLiveEdge() {
        progressClient?.seek(MediaSeekOptions.Builder().setIsSeekToInfinite(true).build())
    }

    /** Position of the item on the receiver so far, without ending its tracking. */
    fun peekRemoteProgress(): CastRemoteProgress? = remoteProgress.peek()

    /**
     * Position the receiver reached for the VOD item this app loaded, with that item, or null for
     * live or when unknown. Returned once; call after the session ends.
     */
    fun consumeRemoteProgress(): CastRemoteProgress? = remoteProgress.consume()

    private fun attachProgressListener(session: CastSession) {
        val client = session.remoteMediaClient ?: return
        if (progressClient === client) return
        detachProgressListener()
        client.addProgressListener(progressListener, PROGRESS_INTERVAL_MS)
        client.registerCallback(remoteStateCallback)
        progressClient = client
    }

    private fun detachProgressListener() {
        progressClient?.removeProgressListener(progressListener)
        progressClient?.unregisterCallback(remoteStateCallback)
        progressClient = null
        pendingSeekMs = null
        _remotePlayback.value = null
        clearPendingTrackSelection()
    }

    /**
     * Track choice still to send for the media this app loaded. Embedded HLS renditions and
     * captions are listed only once the receiver has read the stream, so the choice waits for them.
     */
    private class PendingTrackSelection(
        val client: RemoteMediaClient,
        val contentId: String,
        val preferences: CastTrackPreferences,
        val selectedSideloadedTrackId: Long?,
        var statusUpdatesLeft: Int
    )

    private var pendingTrackSelection: PendingTrackSelection? = null
    private val trackSelectionCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = applyPendingTrackSelection()
        override fun onMetadataUpdated() = applyPendingTrackSelection()
    }

    private fun startTrackSelection(
        client: RemoteMediaClient,
        request: CastMediaRequest,
        selectedSideloadedTrackId: Long?
    ) {
        clearPendingTrackSelection()
        pendingTrackSelection = PendingTrackSelection(
            client = client,
            contentId = request.url,
            preferences = request.trackPreferences,
            selectedSideloadedTrackId = selectedSideloadedTrackId,
            statusUpdatesLeft = TRACK_SELECTION_STATUS_UPDATES
        )
        client.registerCallback(trackSelectionCallback)
        applyPendingTrackSelection()
    }

    private fun clearPendingTrackSelection() {
        pendingTrackSelection?.client?.unregisterCallback(trackSelectionCallback)
        pendingTrackSelection = null
    }

    private fun applyPendingTrackSelection() {
        val pending = pendingTrackSelection ?: return
        val status = pending.client.mediaStatus ?: return
        val mediaInfo = status.mediaInfo ?: return
        if (mediaInfo.contentId != pending.contentId) {
            // The receiver now plays something else: this choice no longer applies.
            clearPendingTrackSelection()
            return
        }
        val tracks = mediaInfo.mediaTracks.orEmpty().map { it.toReceiverTrack() }
        val hasEmbeddedTracks = tracks.any { it.id < SIDELOADED_SUBTITLE_TRACK_ID_BASE }
        pending.statusUpdatesLeft -= 1
        if (!hasEmbeddedTracks && pending.statusUpdatesLeft > 0) return
        clearPendingTrackSelection()
        val activeIds = chooseCastActiveTrackIds(
            tracks = tracks,
            activeTrackIds = status.activeTrackIds?.toList().orEmpty(),
            preferences = pending.preferences,
            selectedSideloadedTrackId = pending.selectedSideloadedTrackId
        ) ?: return
        pending.client.setActiveMediaTracks(activeIds.toLongArray()).setResultCallback { result ->
            if (!result.status.isSuccess) {
                Log.w(TAG, "Cast track selection failed: ${result.status.statusCode}")
            }
        }
    }

    private fun captureFinalPosition(session: CastSession) {
        val client = session.remoteMediaClient ?: progressClient
        if (client != null && client.mediaInfo?.contentId == loadedUrl) {
            remoteProgress.onProgress(client.approximateStreamPosition)
        }
        saveRemoteProgress()
        detachProgressListener()
    }

    private fun saveRemoteProgress() {
        lastProgressSaveMs = System.nanoTime() / 1_000_000L
        val history = castProgressToSave(remoteProgress.peek(), System.currentTimeMillis()) ?: return
        scope.launch { progressSaver.save(history) }
    }

    private val sessionManagerListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            _connectionState.value = CastConnectionState.CONNECTING
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            _connectionState.value = CastConnectionState.CONNECTED
            loadPendingRequest(session)
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _connectionState.value = CastConnectionState.DISCONNECTED
            subtitlePreparer.stop()
            cancelLoad()
            stopBridge()
            endConversion()
            chosenAudio = null
            val request = pendingRequest
            pendingRequest = null
            if (request != null) {
                _playbackEvents.tryEmit(CastPlaybackEvent.SessionStartFailed(error))
            }
            Log.w(TAG, "Cast session failed to start: $error")
        }

        override fun onSessionEnding(session: CastSession) {
            captureFinalPosition(session)
            _connectionState.value = CastConnectionState.DISCONNECTED
        }

        override fun onSessionEnded(session: CastSession, error: Int) {
            // A session can end without onSessionEnding, when the network is lost for example.
            saveRemoteProgress()
            detachProgressListener()
            subtitlePreparer.stop()
            cancelLoad()
            stopBridge()
            endConversion()
            chosenAudio = null
            _connectionState.value = CastConnectionState.DISCONNECTED
            pendingRequest = null
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {
            _connectionState.value = CastConnectionState.CONNECTING
        }

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            _connectionState.value = CastConnectionState.CONNECTED
            loadPendingRequest(session)
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            _connectionState.value = CastConnectionState.DISCONNECTED
            subtitlePreparer.stop()
            cancelLoad()
            stopBridge()
            endConversion()
            chosenAudio = null
            val request = pendingRequest
            pendingRequest = null
            if (request != null) {
                _playbackEvents.tryEmit(CastPlaybackEvent.SessionStartFailed(error))
            }
        }

        override fun onSessionSuspended(session: CastSession, reason: Int) {
            _connectionState.value = CastConnectionState.CONNECTING
        }
    }

    /**
     * True when Cast can start on this device: Google Play services present and current, and the Cast framework
     * loads. Many Android TV boxes have no Play services; Cast buttons are hidden there. Call on the main thread.
     */
    fun isSupported(): Boolean {
        val playServicesReady = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
        if (!playServicesReady) return false
        ensureInitialized()
        return castContext != null
    }

    fun ensureInitialized() {
        if (initialized) return
        initialized = true
        runCatching {
            CastContext.getSharedInstance(context)
        }.onSuccess { resolvedContext ->
            castContext = resolvedContext
            resolvedContext.sessionManager.addSessionManagerListener(sessionManagerListener, CastSession::class.java)
            _connectionState.value = currentConnectionState(resolvedContext)
        }.onFailure { throwable ->
            _connectionState.value = CastConnectionState.UNAVAILABLE
            Log.w(TAG, "Google Cast is unavailable on this device", throwable)
        }
    }

    fun buildRouteSelector(): MediaRouteSelector = MediaRouteSelector.Builder()
        .addControlCategory(
            CastMediaControlIntent.categoryForCast(
                CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
            )
        )
        .build()

    /**
     * Sends [request] to the receiver. With [bridge], the phone converts the audio and serves the
     * stream; when that fails it falls back to sending the stream as it is, if the receiver can fetch it.
     */
    suspend fun startCasting(
        request: CastMediaRequest,
        bridge: CastAudioBridgeSource? = null,
        progressItem: PlaybackHistory? = null,
        itemKey: String? = null
    ): CastStartResult {
        ensureInitialized()
        val resolvedContext = castContext ?: return CastStartResult.UNAVAILABLE
        if (!isRequestSupported(request)) {
            return CastStartResult.UNSUPPORTED
        }
        cancelLoad()
        val rewrittenUrl = castUrlRewriter.rewrite(request)
        if (rewrittenUrl == null && bridge == null) return CastStartResult.UNSUPPORTED
        val receiverRequest = rewrittenUrl?.let { resolveCastRequest(request, it) }
        if (receiverRequest == null && bridge == null) {
            Log.w(TAG, "Cast request has no receiver-safe URL (rewrite or HLS required)")
            return CastStartResult.UNSUPPORTED
        }
        val subtitleTracks = subtitlePreparer.prepare((receiverRequest ?: request).subtitleTracks)
        val key = itemKey ?: progressItem?.let { castItemKey(it) }
        // The same item again from a phone that no longer plays it keeps the track chosen for it.
        val chosen = chosenAudio?.takeIf { it.first == key }?.second
        val source = if (bridge != null && chosen != null && bridge.audioTrack == null && bridge.audioLanguage == null) {
            bridge.withAudioTrack(chosen, bridge.releaseLocalPlayback)
        } else {
            bridge
        }
        val pending = PendingCast(
            title = request.title,
            direct = receiverRequest?.copy(subtitleTracks = subtitleTracks),
            bridged = bridge?.let { request.copy(subtitleTracks = subtitleTracks) },
            bridge = source,
            progressItem = progressItem,
            itemKey = key
        )

        requestedItemKey = pending.itemKey
        pendingRequest = pending
        val activeSession = resolvedContext.sessionManager.currentCastSession
        return if (activeSession?.isConnected == true) {
            pendingRequest = null
            val loaded = launchPendingCast(activeSession, pending).await()
            when {
                loaded -> CastStartResult.STARTED
                activeSession.remoteMediaClient == null -> CastStartResult.UNAVAILABLE
                else -> CastStartResult.UNSUPPORTED
            }
        } else {
            CastStartResult.ROUTE_SELECTION_REQUIRED
        }
    }

    /** What the connected receiver plays, or is about to; null when it plays nothing. */
    fun receiverMedia(): CastReceiverMedia? {
        val session = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected } ?: return null
        val client = session.remoteMediaClient ?: return null
        val loading = isConverting || loadJob?.isActive == true
        if (!loading && !castReceiverHasMedia(client.playerState)) return null
        val itemKey = when {
            loading -> requestedItemKey
            client.mediaInfo?.contentId == loadedUrl -> lastLoaded?.itemKey
            else -> null
        }
        return CastReceiverMedia(itemKey, session.castDevice?.friendlyName)
    }

    fun stopCasting() {
        ensureInitialized()
        pendingRequest = null
        subtitlePreparer.stop()
        cancelLoad()
        stopBridge()
        endConversion()
        chosenAudio = null
        castContext?.sessionManager?.currentCastSession?.let(::captureFinalPosition)
        castContext?.sessionManager?.endCurrentSession(true)
        _connectionState.value = CastConnectionState.DISCONNECTED
    }

    /** Ends the media on the receiver, and any conversion for it, but keeps the session. */
    fun stopMedia() {
        saveRemoteProgress()
        pendingRequest = null
        subtitlePreparer.stop()
        cancelLoad()
        // A late answer to the last load must not report anything.
        loadGeneration++
        stopBridge()
        endConversion()
        clearPendingTrackSelection()
        // Nothing to save or play again from here on.
        loadedUrl = null
        lastLoaded = null
        progressClient?.stop()
    }

    fun onRouteChooserClosed() {
        val request = pendingRequest ?: return
        mainHandler.postDelayed({
            if (pendingRequest == request && _connectionState.value == CastConnectionState.DISCONNECTED) {
                pendingRequest = null
                subtitlePreparer.stop()
                stopBridge()
                _playbackEvents.tryEmit(CastPlaybackEvent.RouteSelectionCancelled)
            }
        }, ROUTE_SELECTION_CANCEL_CHECK_DELAY_MS)
    }

    private fun loadPendingRequest(session: CastSession) {
        val pending = pendingRequest ?: return
        pendingRequest = null
        launchPendingCast(session, pending)
    }

    private fun launchPendingCast(session: CastSession, pending: PendingCast): Deferred<Boolean> {
        cancelLoad()
        loadGeneration++
        if (pending.bridge == null) {
            endConversion()
        } else {
            conversionCast = pending
            val track = pending.bridge.audioTrack
            _audioTracks.value = if (pending.audioTrackChange) {
                _audioTracks.value.map { it.copy(isSelected = it.id == track?.id) }
            } else {
                pending.bridge.phoneAudioTracks
            }
        }
        val previous = lastLoadJob
        return scope.async {
            // The replaced load has to end its conversion before this one opens the provider.
            withContext(NonCancellable) { previous?.join() }
            ensureActive()
            loadPendingCast(session, pending)
        }.also {
            loadJob = it
            lastLoadJob = it
        }
    }

    private fun cancelLoad() {
        loadJob?.cancel()
        loadJob = null
    }

    private suspend fun loadPendingCast(session: CastSession, pending: PendingCast): Boolean {
        val bridge = pending.bridge
        val bridged = pending.bridged
        if (bridge != null && bridged != null) {
            var notNeeded = false
            val playlistUrl = startBridge(session, bridged, bridge, canSendDirect = pending.direct != null) {
                notNeeded = true
            }
            if (playlistUrl != null) {
                val converted = bridged.copy(
                    url = playlistUrl,
                    mimeType = CastMediaRequestFactory.MIME_HLS,
                    hlsSegmentFormat = CastHlsSegmentFormat.FMP4,
                    rewriteRequiredReason = null,
                    headers = emptyMap()
                )
                return loadMedia(session, converted, pending, CastAudioConversion.CONVERTED)
            }
            val direct = pending.direct
            stopBridge()
            endConversion()
            if (direct == null) {
                _playbackEvents.tryEmit(CastPlaybackEvent.MediaLoadFailed(pending.title))
                return false
            }
            val conversion = if (notNeeded) CastAudioConversion.NONE else CastAudioConversion.FAILED
            return loadMedia(session, direct, pending, conversion)
        }
        val direct = pending.direct ?: return false
        stopBridge()
        return loadMedia(session, direct, pending, CastAudioConversion.NONE)
    }

    /**
     * Starts converting [request]'s audio on the phone and returns the playlist URL to load, or
     * null when the stream cannot be converted. Stops the phone's own playback first.
     */
    private suspend fun startBridge(
        castSession: CastSession,
        request: CastMediaRequest,
        source: CastAudioBridgeSource,
        canSendDirect: Boolean,
        onNotNeeded: () -> Unit
    ): String? {
        stopBridge()
        source.releaseLocalPlayback()
        val started = bridgeStarter.start(
            CastBridgeRequest(
                streamInfo = source.streamInfo,
                isLive = request.isLive,
                startPositionMs = request.startPositionMs,
                durationMs = source.durationMs,
                audioLanguage = source.audioLanguage,
                audioTrack = source.audioTrack,
                // Without a URL the receiver can play, the conversion is also what repackages it.
                needsConversion = source.needsConversion.takeIf { canSendDirect } ?: { _, _ -> true }
            ),
            receiverName = castSession.castDevice?.friendlyName,
            liveIdentity = source.liveIdentity,
            onNotNeeded = onNotNeeded
        ) ?: return null
        val active = ActiveBridge(started, request.title)
        activeBridge = active
        active.watchJob = scope.launch {
            launch { stopWhenReceiverGone(active) }
            launch {
                active.session.audioTracks.collect { tracks ->
                    if (activeBridge === active && tracks.isNotEmpty()) _audioTracks.value = tracks
                }
            }
            val failed = active.session.state.first { it is CastBridgeState.Failed }
            if (activeBridge === active) {
                Log.w(TAG, "Cast audio bridge stopped during the cast: $failed")
                stopBridge()
                endConversion()
                _playbackEvents.tryEmit(CastPlaybackEvent.AudioConversionStopped(active.title))
            }
        }
        return active.url
    }

    private suspend fun stopWhenReceiverGone(active: ActiveBridge) {
        val reachability = CastReceiverReachability(System.nanoTime() / 1_000_000L)
        while (true) {
            delay(RECEIVER_CHECK_INTERVAL_MS)
            val hasAddress = withContext(Dispatchers.IO) { mediaServer.isCurrentAddress(active.url) }
            if (activeBridge !== active) return
            val gone = reachability.isGone(
                nowMs = System.nanoTime() / 1_000_000L,
                lastRequestMs = mediaServer.lastBridgeRequestMs(active.session),
                hasAddress = hasAddress,
                pausedAndConnected = active.client?.isPaused == true &&
                    _connectionState.value == CastConnectionState.CONNECTED
            )
            if (gone) {
                Log.w(TAG, "The receiver no longer reads the converted stream; stopping the audio bridge")
                stopBridge()
                endConversion()
                _playbackEvents.tryEmit(CastPlaybackEvent.AudioConversionStopped(active.title))
                return
            }
        }
    }

    private fun stopBridge() {
        val active = activeBridge ?: return
        activeBridge = null
        active.watchJob?.cancel()
        active.client?.unregisterCallback(bridgeStatusCallback)
        bridgeStarter.release(active.started)
    }

    /** Stops converting once the receiver has moved on: other media, the end, or an error. */
    private fun checkBridgeStillPlaying() {
        val active = activeBridge ?: return
        val status = active.client?.mediaStatus ?: return
        val contentId = status.mediaInfo?.contentId
        if (active.receiver.hasMovedOn(contentId, status.playerState, status.idleReason)) {
            val failed = active.receiver.failedToPlay(contentId, status.playerState, status.idleReason)
            Log.i(TAG, "Receiver no longer plays the converted stream (failed=$failed); stopping the audio bridge")
            saveRemoteProgress()
            stopBridge()
            endConversion()
            if (failed) _playbackEvents.tryEmit(CastPlaybackEvent.ReceiverPlaybackFailed(active.title))
        }
    }

    private fun loadMedia(
        session: CastSession,
        request: CastMediaRequest,
        pending: PendingCast,
        conversion: CastAudioConversion
    ): Boolean {
        val remoteMediaClient = session.remoteMediaClient ?: run {
            _playbackEvents.tryEmit(CastPlaybackEvent.ReceiverUnavailable(request.title))
            return false
        }
        // The item being replaced, before its position is forgotten.
        saveRemoteProgress()
        loadedUrl = request.url
        lastLoaded = pending
        lastLoadedConversion = conversion
        replayWatch.onLoad(request.url)
        remoteProgress.onMediaLoaded(request.isLive, pending.progressItem)
        // Should the receiver not take this load, the item is still where it was.
        if (pending.audioTrackChange) remoteProgress.onProgress(request.startPositionMs)
        pendingSeekMs = null
        attachProgressListener(session)
        val metadataType = if (request.isLive) MediaMetadata.MEDIA_TYPE_TV_SHOW else MediaMetadata.MEDIA_TYPE_MOVIE
        val metadata = MediaMetadata(metadataType).apply {
            putString(MediaMetadata.KEY_TITLE, request.title)
            request.subtitle?.takeIf { it.isNotBlank() }?.let {
                putString(MediaMetadata.KEY_SUBTITLE, it)
            }
            request.artworkUrl?.takeIf { it.isNotBlank() }?.let {
                addImage(com.google.android.gms.common.images.WebImage(Uri.parse(it)))
            }
        }

        val subtitleTracks = castableSubtitleTracks(request.subtitleTracks, request.trackPreferences)
        val mediaTracks = subtitleTracks.mapIndexed { index, track ->
            MediaTrack.Builder(sideloadedSubtitleTrackId(index), MediaTrack.TYPE_TEXT)
                .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                .setContentId(track.url)
                .setContentType(track.mimeType)
                .apply {
                    track.language?.takeIf { it.isNotBlank() }?.let(::setLanguage)
                    (track.label ?: track.language)?.takeIf { it.isNotBlank() }?.let(::setName)
                }
                .build()
        }
        val selectedSideloadedTrackId = subtitleTracks.indexOfFirst { it.selected }
            .takeIf { it >= 0 }
            ?.let(::sideloadedSubtitleTrackId)

        val mediaInfo = MediaInfo.Builder(request.url)
            .setContentType(request.mimeType ?: DEFAULT_CONTENT_TYPE)
            .setStreamType(if (request.isLive) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setMetadata(metadata)
            .apply {
                if (mediaTracks.isNotEmpty()) setMediaTracks(mediaTracks)
                when (request.hlsSegmentFormat) {
                    CastHlsSegmentFormat.TS -> {
                        setHlsSegmentFormat(HlsSegmentFormat.TS)
                        setHlsVideoSegmentFormat(HlsVideoSegmentFormat.MPEG2_TS)
                    }
                    CastHlsSegmentFormat.FMP4 -> {
                        setHlsSegmentFormat(HlsSegmentFormat.FMP4)
                        setHlsVideoSegmentFormat(HlsVideoSegmentFormat.FMP4)
                    }
                    null -> Unit
                }
            }
            .build()

        clearPendingTrackSelection()
        activeBridge?.takeIf { conversion == CastAudioConversion.CONVERTED && it.url == request.url }?.let { active ->
            active.client = remoteMediaClient
            remoteMediaClient.registerCallback(bridgeStatusCallback)
        }
        val generation = loadGeneration
        remoteMediaClient.load(
            MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .setCurrentTime(request.startPositionMs)
                .apply {
                    selectedSideloadedTrackId?.let { setActiveTrackIds(longArrayOf(it)) }
                }
                .build()
        ).setResultCallback { result ->
            // A newer load replaced this one: its failure must not send playback back to the phone.
            if (generation != loadGeneration) return@setResultCallback
            if (result.status.isSuccess) {
                activeBridge?.takeIf { it.url == request.url }?.receiver?.onLoadSucceeded()
                startTrackSelection(remoteMediaClient, request, selectedSideloadedTrackId)
                _playbackEvents.tryEmit(CastPlaybackEvent.MediaLoadSucceeded(request.title, conversion))
            } else {
                Log.w(TAG, "Cast media load failed: ${result.status.statusCode}")
                if (activeBridge?.url == request.url) {
                    stopBridge()
                    endConversion()
                }
                _playbackEvents.tryEmit(
                    CastPlaybackEvent.MediaLoadFailed(
                        title = request.title,
                        statusCode = result.status.statusCode
                    )
                )
            }
        }
        return true
    }

    private fun currentConnectionState(castContext: CastContext): CastConnectionState {
        val activeSession = castContext.sessionManager.currentCastSession
        return when {
            activeSession?.isConnected == true -> CastConnectionState.CONNECTED
            activeSession != null -> CastConnectionState.CONNECTING
            else -> CastConnectionState.DISCONNECTED
        }
    }

    private fun isRequestSupported(request: CastMediaRequest): Boolean {
        val normalizedUrl = request.url.trim().lowercase()
        val mimeType = request.mimeType.orEmpty().lowercase()
        if (
            normalizedUrl.startsWith("rtsp://") ||
            normalizedUrl.startsWith("rtsps://") ||
            normalizedUrl.startsWith("rtmp://") ||
            normalizedUrl.startsWith("rtmps://")
        ) {
            return false
        }
        return mimeType.isBlank() || mimeType != "application/x-rtsp"
    }

    private companion object {
        const val TAG = "CastManager"
        const val DEFAULT_CONTENT_TYPE = "application/x-mpegURL"
        const val PROGRESS_INTERVAL_MS = 1_000L
        const val ROUTE_SELECTION_CANCEL_CHECK_DELAY_MS = 1_000L

        const val RECEIVER_CHECK_INTERVAL_MS = 15_000L
        const val PROGRESS_SAVE_INTERVAL_MS = 30_000L

        /** Status updates to wait for embedded tracks before choosing among the side-loaded ones. */
        const val TRACK_SELECTION_STATUS_UPDATES = 10
    }
}

private fun MediaTrack.toReceiverTrack(): CastReceiverTrack = CastReceiverTrack(
    id = id,
    type = when (type) {
        MediaTrack.TYPE_AUDIO -> CastReceiverTrackType.AUDIO
        MediaTrack.TYPE_TEXT -> CastReceiverTrackType.TEXT
        MediaTrack.TYPE_VIDEO -> CastReceiverTrackType.VIDEO
        else -> CastReceiverTrackType.OTHER
    },
    language = language
)
