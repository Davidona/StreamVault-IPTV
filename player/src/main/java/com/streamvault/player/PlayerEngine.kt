package com.streamvault.player

import android.content.Context
import androidx.annotation.StringRes
import android.view.View
import com.streamvault.domain.model.AudioOutputPreference
import com.streamvault.domain.model.DecoderMode
import com.streamvault.domain.model.PlaybackBufferMode
import com.streamvault.domain.model.VodHttpProtocolMode
import com.streamvault.domain.model.PlayerSurfaceMode
import com.streamvault.domain.model.DrmScheme
import com.streamvault.domain.model.StreamInfo
import com.streamvault.domain.model.VideoFormat
import com.streamvault.domain.settings.VodTrackPreferences
import com.streamvault.domain.settings.PlaybackQualityPreferences
import com.streamvault.domain.settings.PlaybackQualityLimit
import com.streamvault.domain.settings.PlaybackQualityConstraintSource
import com.streamvault.domain.settings.ScopedPlaybackQualityPreference
import com.streamvault.domain.settings.VideoQualityIssue
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.streamvault.player.playback.PlaybackErrorCategory
import com.streamvault.player.playback.PlayerErrorClassifier
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import com.streamvault.player.timeshift.LiveTimeshiftState
import com.streamvault.player.timeshift.TimeshiftConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The stream plays above the user's limit because it offers nothing lower. */
data class PlaybackQualityNotice(
    val videoHeight: Int?,
    val videoBitrateBps: Long?,
    val limit: PlaybackQualityLimit,
    val exceeded: VideoQualityIssue,
    /** The setting that holds the exceeded limit. */
    val source: PlaybackQualityConstraintSource
)

private val emptyPlaybackQualityNotice = MutableStateFlow<PlaybackQualityNotice?>(null)

const val AUDIO_VIDEO_OFFSET_MIN_MS = -2_000
const val AUDIO_VIDEO_OFFSET_MAX_MS = 2_000
const val AUDIO_VIDEO_OFFSET_STEP_MS = 50
const val SUBTITLE_OFFSET_MIN_MS = -5_000
const val SUBTITLE_OFFSET_MAX_MS = 5_000
const val SUBTITLE_OFFSET_STEP_MS = 100

const val PLAYER_TRACK_AUTO_ID = "__auto__"

enum class PlayerRenderSurfaceType {
    AUTO,
    SURFACE_VIEW,
    TEXTURE_VIEW
}

enum class VideoRenditionCapability {
    ADAPTIVE_RENDITIONS,
    SINGLE_RENDITION,
    UNKNOWN
}

/**
 * Abstraction over the underlying media player.
 * UI layer talks to this interface, never to ExoPlayer directly.
 */
interface PlayerEngine {
    val playbackState: StateFlow<PlaybackState>
    val isPlaying: StateFlow<Boolean>
    val currentPosition: StateFlow<Long>
    val duration: StateFlow<Long>
    val chapters: StateFlow<List<PlayerChapter>>
    val videoFormat: StateFlow<VideoFormat>
    val error: Flow<PlayerError?>
    val retryStatus: StateFlow<PlayerRetryStatus?>
    /** Paused by a call or another short audio interruption, after which playback resumes by itself. */
    val isResumePendingAfterFocusLoss: StateFlow<Boolean> get() = NoResumePending
    val playerStats: StateFlow<PlayerStats>

    // Tracks
    val availableAudioTracks: StateFlow<List<PlayerTrack>>
    val availableSubtitleTracks: StateFlow<List<PlayerTrack>>
    val availableVideoTracks: StateFlow<List<PlayerTrack>>
    val playbackQualityNotice: StateFlow<PlaybackQualityNotice?>
        get() = emptyPlaybackQualityNotice.asStateFlow()
    val playbackSpeed: StateFlow<Float>
    val audioVideoOffsetMs: StateFlow<Int>
    val audioVideoSyncEnabled: StateFlow<Boolean>
    val subtitleOffsetMs: StateFlow<Int>
    val timeshiftState: StateFlow<LiveTimeshiftState>
    val renderSurfaceType: StateFlow<PlayerRenderSurfaceType>

    /** In-stream metadata title (ICY / HLS). Null when the stream sends nothing. */
    val mediaTitle: StateFlow<String?>

    fun prepare(streamInfo: StreamInfo)
    fun renewStreamUrl(streamInfo: StreamInfo)

    /**
     * Asked before the engine retries a failed source by itself, for a new link to the same item.
     * A null answer retries the link the engine already has.
     */
    fun setStreamLinkRefresher(refresher: (suspend (StreamInfo) -> StreamInfo?)?) = Unit
    fun play()
    fun pause()

    /** Stop playback and release the active media source/network connection. */
    fun stop()
    fun seekTo(positionMs: Long)
    fun seekForward(ms: Long = 10_000)
    fun seekBackward(ms: Long = 10_000)
    fun setDecoderModes(audioMode: DecoderMode, videoMode: DecoderMode)
    fun setPlaybackBufferMode(mode: PlaybackBufferMode)
    fun setSurfaceMode(mode: PlayerSurfaceMode)
    fun setVodHttpProtocolMode(mode: VodHttpProtocolMode)
    fun setMediaSessionEnabled(enabled: Boolean)
    /** Fullscreen display owner only. Null releases refresh matching for this engine. */
    fun setDisplayFrameRate(frameRate: Float?) {}
    fun setAudioFocusBypassed(bypassed: Boolean) {}
    fun setResolutionConstrainedForMultiView(constrained: Boolean) {}
    fun setFastRetryOnTransientFailures(enabled: Boolean)
    fun setVolume(volume: Float)
    fun setMuted(muted: Boolean)
    fun setPlaybackSpeed(speed: Float)
    fun setAudioVideoSyncEnabled(enabled: Boolean)
    fun setAudioVideoOffsetMs(offsetMs: Int)
    fun setSubtitleOffsetMs(offsetMs: Int)
    fun setAudioOutputPreference(preference: AudioOutputPreference)
    /** Every sound plays as stereo: no passthrough, and more channels are mixed down. */
    fun setForceStereoAudio(enabled: Boolean)
    /** What the audio menu can offer when a track of [mimeType] plays silently, or null for nothing. */
    fun soundFallback(mimeType: String?): SoundFallback?
    /** Saves or removes the choice on this device and restarts the current item where it was. */
    fun setSoundFallback(format: AppDecodedAudioFormat, enabled: Boolean)
    fun setCompatibilityMemoryEnabled(enabled: Boolean)
    fun clearLearnedPlaybackCompatibility()
    fun startLiveTimeshift(streamInfo: StreamInfo, channelKey: String, config: TimeshiftConfig)
    fun stopLiveTimeshift()
    fun seekToLiveEdge()
    fun pauseTimeshift()
    fun resumeTimeshift()
    fun setPreferredAudioLanguage(languageTag: String?)
    fun setPinnedSubtitleLanguages(languages: List<String>) {}
    fun setVodTrackPreferences(preferences: VodTrackPreferences?)
    fun setSubtitleStyle(style: PlayerSubtitleStyle)
    fun setNetworkQualityPreferences(wifiMaxHeight: Int?, ethernetMaxHeight: Int?)
    fun setPlaybackQualityPreferences(preferences: PlaybackQualityPreferences) {
        setNetworkQualityPreferences(
            wifiMaxHeight = preferences.wifiLimit.maxVideoHeight,
            ethernetMaxHeight = preferences.ethernetLimit.maxVideoHeight
        )
    }
    fun setScopedPlaybackQualityPreferences(
        providerDefault: ScopedPlaybackQualityPreference?,
        contentPreference: ScopedPlaybackQualityPreference?,
        temporarySelection: ScopedPlaybackQualityPreference? = null
    ) {}
    fun selectAudioTrack(trackId: String)
    fun selectVideoTrack(trackId: String)
    /** Returns false when the requested rendition is unavailable or violates an active limit. */
    fun trySelectVideoTrack(trackId: String): Boolean {
        selectVideoTrack(trackId)
        return true
    }
    fun selectSubtitleTrack(trackId: String?) // null to disable subtitles
    fun addExternalSubtitle(
        subtitleUri: android.net.Uri,
        language: String,
        label: String? = null,
        subtitleSource: SubtitleTrackSource? = null
    )
    fun setInjectedSubtitleText(text: String?)

    /** Container of the HLS segments now playing, or null when not playing HLS. Call on the main thread. */
    fun currentHlsSegmentContainer(): HlsSegmentContainer? = null

    /** The added subtitle file now on the player (device, online or add-on), or null. Call on the main thread. */
    fun currentExternalSubtitle(): PlayerExternalSubtitle? = null

    /** Emits when an added subtitle could not be downloaded or read. */
    val externalSubtitleFailures: Flow<Unit> get() = kotlinx.coroutines.flow.emptyFlow()
    fun setLiveAudioTap(tap: LiveAudioTap?)
    fun clearLiveAudioTap() = setLiveAudioTap(null)
    fun release()
    fun resetForReuse() = release()

    /** Toggle mute without losing the remembered volume level. */
    fun toggleMute()
    val isMuted: StateFlow<Boolean>

    /** Emits when audio focus is denied (e.g., device muted at OS level). */
    val audioFocusDenied: Flow<Unit>

    /**
     * Enable scrubbing mode for rapid switching (channel zapping).
     * While enabled, the player skips re-buffering and favours lowest-latency
     * key-frame-only decoding so each channel appears on screen faster.
     */
    fun setScrubbingMode(enabled: Boolean)


    /**
     * Preload a bounded VOD or catch-up navigation window. Implementations that
     * do not support sliding-window preloading may safely ignore this request.
     */
    fun preloadWindow(window: PlayerPreloadWindow) {}

    /** Clears any sliding-window preload state. */
    fun clearPreloadWindow() = Unit

    fun createRenderView(
        context: Context,
        resizeMode: PlayerSurfaceResizeMode,
        surfaceType: PlayerRenderSurfaceType = PlayerRenderSurfaceType.AUTO
    ): View
    fun bindRenderView(renderView: View, resizeMode: PlayerSurfaceResizeMode)
    fun clearRenderBinding()
    fun releaseRenderView(renderView: View)
    fun resetLiveHandoffGrace() {}

    /**
     * Whether this player is what the viewer watches full screen, as opposed to a preview or a tile.
     * Changing it moves the player's provider connection over, so it stays counted exactly once.
     */
    fun setForegroundPlayback(foreground: Boolean) {}

    /**
     * Makes this player a preview that may be stopped for a recording: [onYield] is called, possibly
     * off the main thread, when its connection is needed. Null takes that back.
     */
    fun setConnectionYield(onYield: (() -> Unit)?) {}
}

private val NoResumePending: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)

data class PlayerRetryStatus(
    val attempt: Int,
    val maxAttempts: Int,
    val delayMs: Long
)

enum class PlayerSurfaceResizeMode {
    FIT,
    FILL,
    ZOOM
}

enum class PlaybackState {
    IDLE,
    BUFFERING,
    READY,
    ENDED,
    ERROR
}

/** A subtitle file added to the player from outside the stream. */
data class PlayerExternalSubtitle(
    /** A file:// URI for downloaded or device files, an http(s) URL for add-on subtitles. */
    val uri: String,
    val language: String?,
    val label: String?,
    val source: SubtitleTrackSource
)

data class PlayerStats(
    val videoCodec: String = "Unknown",
    val audioCodec: String = "Unknown",
    val videoDecoderName: String = "Unknown",
    val audioDecoderName: String = "Unknown",
    val ffmpegAvailable: Boolean = false,
    val ffmpegVersion: String? = null,
    val audioOutputPath: String = "UNKNOWN",
    val compatibilityDecisionSource: String = "DEFAULT",
    val activeDecoderPolicy: String = "AUTO",
    val renderSurfaceType: String = "SURFACE_VIEW",
    val audioVideoSyncEnabled: Boolean = false,
    val audioVideoSyncSinkActive: Boolean = false,
    val videoStallCount: Int = 0,
    val lastVideoFrameAgoMs: Long = 0,
    val videoBitrate: Int = 0,
    /** Frame rate declared by the stream/container; 0 when not declared (common for MPEG-TS). */
    val frameRate: Float = 0f,
    /** Nominal frame rate detected once from frame timestamps and then locked; 0 until detected. */
    val measuredFrameRate: Float = 0f,
    /** Running average of the whole-stream network bitrate in bps, rounded to 0.1 Mbps; 0 until measured. */
    val measuredBitrate: Long = 0L,
    /** Cumulative drops reported by Media3 callbacks; can trail its immediate decoder counter. */
    val droppedFrames: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val bandwidthEstimate: Long = 0,
    val qualityLimitHeight: Int? = null,
    val qualityLimitBitrateBps: Long? = null,
    val qualityPolicySources: Set<PlaybackQualityConstraintSource> = emptySet(),
    val decoderPressureHeight: Int? = null,
    val decoderPressureBitrateBps: Int? = null,
    val videoRenditionCapability: VideoRenditionCapability = VideoRenditionCapability.UNKNOWN,
    val isTimeshiftPlayback: Boolean = false,
    val isVideoTrackFixed: Boolean = false,
    val bufferedDurationMs: Long = 0,
    /** Distance behind the live edge in ms; null when not live or unknown. */
    val liveOffsetMs: Long? = null,
    val rebufferCount: Int = 0,
    val ttffMs: Long = 0
) {
    @Suppress("LongParameterList")
    constructor(
        videoCodec: String,
        audioCodec: String,
        videoDecoderName: String,
        audioDecoderName: String,
        activeDecoderPolicy: String,
        renderSurfaceType: String,
        audioVideoSyncEnabled: Boolean,
        audioVideoSyncSinkActive: Boolean,
        videoStallCount: Int,
        lastVideoFrameAgoMs: Long,
        videoBitrate: Int,
        droppedFrames: Int,
        width: Int,
        height: Int,
        bandwidthEstimate: Long,
        bufferedDurationMs: Long,
        rebufferCount: Int,
        ttffMs: Long
    ) : this(
        videoCodec = videoCodec,
        audioCodec = audioCodec,
        videoDecoderName = videoDecoderName,
        audioDecoderName = audioDecoderName,
        ffmpegAvailable = false,
        ffmpegVersion = null,
        audioOutputPath = "UNKNOWN",
        compatibilityDecisionSource = "DEFAULT",
        activeDecoderPolicy = activeDecoderPolicy,
        renderSurfaceType = renderSurfaceType,
        audioVideoSyncEnabled = audioVideoSyncEnabled,
        audioVideoSyncSinkActive = audioVideoSyncSinkActive,
        videoStallCount = videoStallCount,
        lastVideoFrameAgoMs = lastVideoFrameAgoMs,
        videoBitrate = videoBitrate,
        droppedFrames = droppedFrames,
        width = width,
        height = height,
        bandwidthEstimate = bandwidthEstimate,
        bufferedDurationMs = bufferedDurationMs,
        rebufferCount = rebufferCount,
        ttffMs = ttffMs
    )
}

/**
 * Why the engine reported an error, so callers never need to match on (possibly localized) message text.
 *
 * Who must act:
 * - [VIDEO_STALL]: the engine has stopped the stalled source and owns ONE delayed whole-source re-prepare
 *   (bounded; a second stall ends in `PlaybackState.ERROR`). The caller must NOT re-prepare or call
 *   `prepare`/`play` for the same source; it may only switch to an alternate stream or decoder mode
 *   (which supersedes the engine's pending retry) or surface the notice/retry CTA on `PlaybackState.ERROR`.
 * - [VIDEO_STALL_DEFERRED]: informational. The engine kept the current provider connection and did not
 *   re-prepare; the caller must not reconnect either (it would open a second provider connection).
 * - All other reasons accompany `PlaybackState.ERROR` (or an engine-owned retry shown via `retryStatus`);
 *   the caller owns alternate-stream, fallback-channel and notice decisions.
 */
enum class PlayerErrorReason {
    TIMEOUT,
    SERVER_NOT_FOUND,
    CONNECT_FAILED,
    NETWORK,
    ACCESS_DENIED,
    NOT_FOUND,
    SERVER_ERROR,
    PROVIDER_LIMIT,
    EMPTY_RESPONSE,
    SSL,
    CLEAR_TEXT_BLOCKED,
    SOURCE_MALFORMED,
    LIVE_WINDOW,
    CODEC,
    DRM,
    VIDEO_STALL,
    VIDEO_STALL_DEFERRED,
    NO_AUDIO_DECODER,
    NO_VIDEO_DECODER,
    UNKNOWN
}

/**
 * [message] is what the user sees: localized when the engine could resolve it, English otherwise.
 * Decide behaviour from [reason] (or the error subclass), never from message wording.
 */
sealed class PlayerError(val message: String, val reason: PlayerErrorReason? = null) {
    class NetworkError(message: String, reason: PlayerErrorReason? = null) : PlayerError(message, reason)
    class SourceError(message: String, reason: PlayerErrorReason? = null) : PlayerError(message, reason)
    class DecoderError(message: String, reason: PlayerErrorReason? = null) : PlayerError(message, reason) {
        /** Stall signal emitted when opening another provider connection is intentionally suppressed. */
        val isDeferredLiveStall: Boolean
            get() = reason == PlayerErrorReason.VIDEO_STALL_DEFERRED || message.contains(
                "Automatic recovery was not attempted to avoid opening another provider connection.",
                ignoreCase = true
            )
    }
    class DrmError(message: String, val scheme: DrmScheme? = null, reason: PlayerErrorReason? = null) :
        PlayerError(message, reason)
    class UnknownError(message: String, reason: PlayerErrorReason? = null) : PlayerError(message, reason)

    /** A message with its English fallback and, when available, the string resource that localizes it. */
    internal class Described(
        val reason: PlayerErrorReason,
        val english: String,
        @StringRes val res: Int = 0,
        val args: List<Any> = emptyList()
    ) {
        fun text(context: Context?): String =
            if (context != null && res != 0) context.getLocalizedPlayerString(res, *args.toTypedArray()) else english
    }

    companion object {
        /**
         * Pass [context] to get a user-facing [message] in the current UI language; without it the
         * message stays English (used by tests and non-UI callers).
         */
        fun fromException(e: Throwable, context: Context? = null): PlayerError {
            val category = PlayerErrorClassifier.classify(e)
            val chain = generateSequence(e) { it.cause }.toList()
            val described = when (category) {
                PlaybackErrorCategory.DECODER,
                PlaybackErrorCategory.FORMAT_UNSUPPORTED -> describeCodecError(e)
                PlaybackErrorCategory.NETWORK -> describeNetworkError(chain)
                PlaybackErrorCategory.HTTP_AUTH -> describeHttpError(
                    chain,
                    PlayerErrorReason.ACCESS_DENIED,
                    "Access denied",
                    R.string.player_error_access_denied,
                    R.string.player_error_access_denied_http
                )
                PlaybackErrorCategory.HTTP_NOT_FOUND -> Described(
                    PlayerErrorReason.NOT_FOUND, "Stream resource not found (HTTP 404).", R.string.player_error_http_404
                )
                PlaybackErrorCategory.HTTP_SERVER -> describeHttpError(
                    chain,
                    PlayerErrorReason.SERVER_ERROR,
                    "Server error",
                    R.string.player_error_server_error,
                    R.string.player_error_server_error_http
                )
                PlaybackErrorCategory.PROVIDER_LIMIT -> Described(
                    PlayerErrorReason.PROVIDER_LIMIT,
                    "Provider rejected playback, likely max connections or bandwidth limit (HTTP 509).",
                    R.string.player_error_provider_limit
                )
                PlaybackErrorCategory.EMPTY_RESPONSE -> Described(
                    PlayerErrorReason.EMPTY_RESPONSE,
                    "Provider returned an empty stream response (HTTP 204).",
                    R.string.player_error_empty_response
                )
                PlaybackErrorCategory.SSL -> Described(
                    PlayerErrorReason.SSL, "Secure connection failed (SSL/TLS error).", R.string.player_error_ssl
                )
                PlaybackErrorCategory.CLEAR_TEXT_BLOCKED -> Described(
                    PlayerErrorReason.CLEAR_TEXT_BLOCKED,
                    "This stream requires a secure (HTTPS) connection.",
                    R.string.player_error_cleartext_blocked
                )
                PlaybackErrorCategory.SOURCE_MALFORMED -> Described(
                    PlayerErrorReason.SOURCE_MALFORMED,
                    "Unable to parse this stream format.",
                    R.string.player_error_source_malformed
                )
                PlaybackErrorCategory.LIVE_WINDOW -> Described(
                    PlayerErrorReason.LIVE_WINDOW, "Live stream position expired.", R.string.player_error_live_window
                )
                PlaybackErrorCategory.DRM -> describeDrmError(chain)
                PlaybackErrorCategory.UNKNOWN -> {
                    // Raw exception text is technical and not localizable; show it as-is when present.
                    val raw = chain.firstNotNullOfOrNull { it.takeIf { it !is PlaybackException }?.message }
                    if (raw != null) {
                        Described(PlayerErrorReason.UNKNOWN, raw)
                    } else {
                        Described(
                            PlayerErrorReason.UNKNOWN, "Unknown playback error", R.string.player_error_unknown_playback
                        )
                    }
                }
            }
            val msg = described.text(context)
            val reason = described.reason
            return when (category) {
                PlaybackErrorCategory.NETWORK,
                PlaybackErrorCategory.HTTP_SERVER,
                PlaybackErrorCategory.HTTP_AUTH,
                PlaybackErrorCategory.CLEAR_TEXT_BLOCKED,
                PlaybackErrorCategory.SSL -> NetworkError(msg, reason)

                PlaybackErrorCategory.PROVIDER_LIMIT,
                PlaybackErrorCategory.EMPTY_RESPONSE,
                PlaybackErrorCategory.SOURCE_MALFORMED,
                PlaybackErrorCategory.HTTP_NOT_FOUND,
                PlaybackErrorCategory.LIVE_WINDOW -> SourceError(msg, reason)

                PlaybackErrorCategory.DECODER,
                PlaybackErrorCategory.FORMAT_UNSUPPORTED -> DecoderError(msg, reason)

                PlaybackErrorCategory.DRM -> DrmError(msg, reason = reason)
                PlaybackErrorCategory.UNKNOWN -> UnknownError(msg, reason)
            }
        }

        private fun describeCodecError(e: Throwable): Described {
            val chain = generateSequence(e) { it.cause }.toList()
            val decoderEx = chain
                .filterIsInstance<androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException>()
                .firstOrNull()
            if (decoderEx != null) {
                val mime = decoderEx.mimeType
                // Without a mime type there is no codec to name; use the generic (localized) message
                // rather than printing "codec null".
                val codecLabel = when (mime) {
                    "video/hevc" -> "H.265/HEVC"
                    "video/av01" -> "AV1"
                    "video/avc" -> "H.264/AVC"
                    "video/x-vnd.on2.vp9", "video/vp9" -> "VP9"
                    "audio/ac3" -> "AC-3 (Dolby Digital)"
                    "audio/eac3" -> "E-AC-3 (Dolby Digital Plus)"
                    "audio/mp4a-latm", "audio/mp4a" -> "AAC"
                    else -> mime?.takeIf { it.isNotBlank() }
                } ?: return Described(PlayerErrorReason.CODEC, "Unsupported media format.", R.string.player_error_unsupported_format)
                val codecInfo = decoderEx.codecInfo
                return if (codecInfo != null) {
                    Described(
                        PlayerErrorReason.CODEC,
                        "Codec $codecLabel is not supported by decoder ${codecInfo.name} on this device.",
                        R.string.player_error_codec_unsupported_by_decoder,
                        listOf<Any>(codecLabel.orEmpty(), codecInfo.name.orEmpty())
                    )
                } else {
                    Described(
                        PlayerErrorReason.CODEC,
                        "No decoder available for codec $codecLabel on this device.",
                        R.string.player_error_no_decoder,
                        listOf<Any>(codecLabel.orEmpty())
                    )
                }
            }
            val raw = e.message
            return if (raw != null) {
                Described(PlayerErrorReason.CODEC, raw)
            } else {
                Described(PlayerErrorReason.CODEC, "Unsupported media format.", R.string.player_error_unsupported_format)
            }
        }

        private fun describeNetworkError(chain: List<Throwable>): Described = when {
            chain.any { it is SocketTimeoutException } -> Described(
                PlayerErrorReason.TIMEOUT, "Connection timed out.", R.string.player_error_timeout
            )
            chain.any { it is UnknownHostException } -> Described(
                PlayerErrorReason.SERVER_NOT_FOUND,
                "Server not found \u2014 check your network connection.",
                R.string.player_error_server_not_found
            )
            chain.any { it is ConnectException } -> Described(
                PlayerErrorReason.CONNECT_FAILED, "Could not connect to server.", R.string.player_error_connect_failed
            )
            else -> Described(
                PlayerErrorReason.NETWORK,
                "Network error \u2014 check your internet connection.",
                R.string.player_error_network_generic
            )
        }

        private fun describeHttpError(
            chain: List<Throwable>,
            reason: PlayerErrorReason,
            label: String,
            @StringRes plainRes: Int,
            @StringRes codeRes: Int
        ): Described {
            val httpCode = chain
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()?.responseCode
            return if (httpCode != null) {
                Described(reason, "$label (HTTP $httpCode).", codeRes, listOf(httpCode))
            } else {
                Described(reason, "$label.", plainRes)
            }
        }

        private fun describeDrmError(chain: List<Throwable>): Described {
            val playbackEx = chain.filterIsInstance<PlaybackException>().firstOrNull()
            return when (playbackEx?.errorCode) {
                PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED -> Described(
                    PlayerErrorReason.DRM, "DRM license could not be obtained.", R.string.player_error_drm_license_failed
                )
                PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED -> Described(
                    PlayerErrorReason.DRM, "DRM license has expired.", R.string.player_error_drm_license_expired
                )
                PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED -> Described(
                    PlayerErrorReason.DRM,
                    "DRM scheme is not supported on this device.",
                    R.string.player_error_drm_scheme_unsupported
                )
                PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED -> Described(
                    PlayerErrorReason.DRM,
                    "This device has been revoked for DRM playback.",
                    R.string.player_error_drm_device_revoked
                )
                PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED -> Described(
                    PlayerErrorReason.DRM, "DRM provisioning failed.", R.string.player_error_drm_provisioning_failed
                )
                else -> Described(
                    PlayerErrorReason.DRM,
                    "DRM error \u2014 this content may require a license.",
                    R.string.player_error_drm_generic
                )
            }
        }
    }
}
