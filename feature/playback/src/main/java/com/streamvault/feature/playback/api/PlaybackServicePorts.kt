package com.streamvault.feature.playback.api

import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.domain.model.PlaybackTransportPolicy
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo

data class CastMediaRequest(
    val url: String,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val mimeType: String? = null,
    val isLive: Boolean = false,
    val startPositionMs: Long = 0L,
    val rewriteRequiredReason: CastRewriteRequiredReason? = null,
    val headers: Map<String, String> = emptyMap(),
    val userAgent: String? = null,
    val playbackTransportPolicy: PlaybackTransportPolicy? = null,
    val allowInvalidSsl: Boolean = false,
    val proxyHost: String = "",
    val proxyPort: Int? = null,
    /** Subtitle files to send as side-loaded text tracks; the phone converts and serves them when it can. */
    val subtitleTracks: List<CastSubtitleTrack> = emptyList(),
    /** What the phone is playing, so the receiver can switch to the same audio and subtitles. */
    val trackPreferences: CastTrackPreferences = CastTrackPreferences(),
    /** Container of the HLS segments; the receiver can play HLS with no audio when it guesses wrong. */
    val hlsSegmentFormat: CastHlsSegmentFormat? = null
) {
    val requiresCastRewrite: Boolean
        get() = rewriteRequiredReason != null
}

data class CastSubtitleTrack(
    /** http(s) URL, or a file:// URI in this app's storage. */
    val url: String,
    val mimeType: String,
    val language: String? = null,
    val label: String? = null,
    /** True when the phone is showing this subtitle now. */
    val selected: Boolean = false,
    /** Headers the phone sends when it fetches the file; the receiver cannot send them. */
    val headers: Map<String, String> = emptyMap()
)

data class CastTrackPreferences(
    /** Language of the audio track the phone plays, or null to keep the receiver's default. */
    val audioLanguage: String? = null,
    /** True when the phone shows subtitles. */
    val subtitlesEnabled: Boolean = false,
    /** Language of the subtitle the phone shows, or null when unknown. */
    val subtitleLanguage: String? = null
)

enum class CastHlsSegmentFormat { TS, FMP4 }

enum class CastRewriteRequiredReason {
    LOCAL_URI,
    CUSTOM_HEADERS,
    CUSTOM_USER_AGENT,
    PROXY,
    INVALID_SSL,
    SCOPED_TRANSPORT
}

interface PlaybackStreamPreparer {
    suspend fun prepare(streamInfo: StreamInfo): Result<StreamInfo>

    /** Gives the owning plugin a chance to release resources for a prepared stream. */
    fun stop(streamInfo: StreamInfo) = Unit
}

interface CastUrlRewriter {
    suspend fun rewrite(request: CastMediaRequest): String?
}

interface PlaybackSurfaceRefreshPort {
    suspend fun updateWatchNextProgress(history: PlaybackHistory)

    suspend fun refreshWatchNext()

    suspend fun refreshRecommendations()
}
