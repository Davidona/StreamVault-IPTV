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
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.GoogleApiAvailability
import com.streamvault.feature.playback.api.CastHlsSegmentFormat
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.feature.playback.api.CastTrackPreferences
import com.streamvault.feature.playback.api.CastUrlRewriter
import dagger.hilt.android.qualifiers.ApplicationContext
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
    private val subtitlePreparer: CastSubtitlePreparer
) {

    private val _connectionState = MutableStateFlow(CastConnectionState.UNAVAILABLE)
    val connectionState: StateFlow<CastConnectionState> = _connectionState.asStateFlow()

    private val _playbackEvents = MutableSharedFlow<CastPlaybackEvent>(extraBufferCapacity = 8)
    val playbackEvents: SharedFlow<CastPlaybackEvent> = _playbackEvents.asSharedFlow()

    private var castContext: CastContext? = null
    private var initialized = false
    private var pendingRequest: CastMediaRequest? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val remoteProgress = CastRemoteProgressTracker()
    private var progressClient: RemoteMediaClient? = null
    private val progressListener = RemoteMediaClient.ProgressListener { progress, _ ->
        remoteProgress.onProgress(progress)
    }

    /**
     * Position the receiver reached for the VOD item this app loaded, or null for live or when
     * unknown. Returned once; call after the session ends.
     */
    fun consumeRemotePositionMs(): Long? = remoteProgress.consume()

    private fun attachProgressListener(session: CastSession) {
        val client = session.remoteMediaClient ?: return
        if (progressClient === client) return
        detachProgressListener()
        client.addProgressListener(progressListener, PROGRESS_INTERVAL_MS)
        progressClient = client
    }

    private fun detachProgressListener() {
        progressClient?.removeProgressListener(progressListener)
        progressClient = null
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
        if (client != null) {
            remoteProgress.onProgress(client.approximateStreamPosition)
        }
        detachProgressListener()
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
            detachProgressListener()
            subtitlePreparer.stop()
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

    suspend fun startCasting(request: CastMediaRequest): CastStartResult {
        ensureInitialized()
        val resolvedContext = castContext ?: return CastStartResult.UNAVAILABLE
        if (!isRequestSupported(request)) {
            return CastStartResult.UNSUPPORTED
        }
        val rewrittenUrl = castUrlRewriter.rewrite(request) ?: return CastStartResult.UNSUPPORTED
        val receiverRequest = resolveCastRequest(request, rewrittenUrl) ?: run {
            Log.w(TAG, "Cast request has no receiver-safe URL (rewrite or HLS required)")
            return CastStartResult.UNSUPPORTED
        }
        val resolvedRequest = receiverRequest.copy(
            subtitleTracks = subtitlePreparer.prepare(receiverRequest.subtitleTracks)
        )

        pendingRequest = resolvedRequest
        val activeSession = resolvedContext.sessionManager.currentCastSession
        return if (activeSession?.isConnected == true) {
            if (!loadMedia(activeSession, resolvedRequest)) {
                pendingRequest = null
                return CastStartResult.UNAVAILABLE
            }
            pendingRequest = null
            CastStartResult.STARTED
        } else {
            CastStartResult.ROUTE_SELECTION_REQUIRED
        }
    }

    fun stopCasting() {
        ensureInitialized()
        pendingRequest = null
        subtitlePreparer.stop()
        castContext?.sessionManager?.currentCastSession?.let(::captureFinalPosition)
        castContext?.sessionManager?.endCurrentSession(true)
        _connectionState.value = CastConnectionState.DISCONNECTED
    }

    fun onRouteChooserClosed() {
        val request = pendingRequest ?: return
        mainHandler.postDelayed({
            if (pendingRequest == request && _connectionState.value == CastConnectionState.DISCONNECTED) {
                pendingRequest = null
                subtitlePreparer.stop()
                _playbackEvents.tryEmit(CastPlaybackEvent.RouteSelectionCancelled)
            }
        }, ROUTE_SELECTION_CANCEL_CHECK_DELAY_MS)
    }

    private fun loadPendingRequest(session: CastSession) {
        val request = pendingRequest ?: return
        loadMedia(session, request)
        pendingRequest = null
    }

    private fun loadMedia(session: CastSession, request: CastMediaRequest): Boolean {
        val remoteMediaClient = session.remoteMediaClient ?: run {
            _playbackEvents.tryEmit(CastPlaybackEvent.ReceiverUnavailable(request.title))
            return false
        }
        remoteProgress.onMediaLoaded(request.isLive)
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
            if (result.status.isSuccess) {
                startTrackSelection(remoteMediaClient, request, selectedSideloadedTrackId)
                _playbackEvents.tryEmit(CastPlaybackEvent.MediaLoadSucceeded(request.title))
            } else {
                Log.w(TAG, "Cast media load failed: ${result.status.statusCode}")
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
