package com.streamvault.feature.playback.cast

import com.streamvault.domain.model.LivePlaybackIdentity
import com.streamvault.domain.model.StreamInfo
import com.streamvault.player.castbridge.CastBridgeAudioTrack

enum class CastConnectionState {
    UNAVAILABLE,
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

enum class CastStartResult {
    STARTED,
    ROUTE_SELECTION_REQUIRED,
    UNAVAILABLE,
    UNSUPPORTED
}

/** The receiver plays something: [itemKey] names it when this app knows what it is. */
data class CastReceiverMedia(val itemKey: String?, val receiverName: String?)

/** What the receiver is doing with the media this app loaded. [durationMs] is 0 for live or unknown. */
data class CastRemotePlayback(val isPlaying: Boolean, val positionMs: Long, val durationMs: Long)

sealed interface CastPlaybackEvent {
    data class MediaLoadSucceeded(
        val title: String,
        val audioConversion: CastAudioConversion = CastAudioConversion.NONE
    ) : CastPlaybackEvent
    data class MediaLoadFailed(val title: String?, val statusCode: Int? = null) : CastPlaybackEvent
    data class SessionStartFailed(val errorCode: Int) : CastPlaybackEvent
    data class ReceiverUnavailable(val title: String?) : CastPlaybackEvent
    data object RouteSelectionCancelled : CastPlaybackEvent
    /** The phone stopped converting audio for the TV in the middle of a cast. */
    data class AudioConversionStopped(val title: String?) : CastPlaybackEvent
    /** The receiver could not play the converted stream after it was loaded. */
    data class ReceiverPlaybackFailed(val title: String?) : CastPlaybackEvent
}

/** Whether the phone converts the audio for the media it just loaded on the receiver. */
enum class CastAudioConversion {
    /** Sent as it is. */
    NONE,
    /** The phone converts the audio and serves the stream. */
    CONVERTED,
    /** Conversion was wanted but failed, so the stream was sent as it is. */
    FAILED
}

/**
 * Asks [CastManager] to convert the audio on the phone for one cast: the phone plays [streamInfo]
 * without showing it and serves the TV a copy with AAC audio.
 */
class CastAudioBridgeSource(
    val streamInfo: StreamInfo,
    /** VOD duration; a VOD bridge needs it to list the whole timeline. */
    val durationMs: Long?,
    /** The phone's audio language, so the same track is converted. */
    val audioLanguage: String?,
    /** The live channel, so recordings count the connection the conversion holds; null for VOD. */
    val liveIdentity: LivePlaybackIdentity? = null,
    /** See [com.streamvault.player.castbridge.CastBridgeRequest.needsConversion]. */
    val needsConversion: (audioMimeType: String?, videoMimeType: String?) -> Boolean = { _, _ -> true },
    /** The track to convert; [audioLanguage] decides when the stream has no such track. */
    val audioTrack: CastBridgeAudioTrack? = null,
    /** The tracks the phone's player listed, offered until the conversion has listed its own. */
    val phoneAudioTracks: List<CastBridgeAudioTrack> = emptyList(),
    /** Stops the phone's own playback first, so the provider sees a single connection. */
    val releaseLocalPlayback: () -> Unit
) {
    /** The same conversion with [track], which the user chose, so it converts whatever the codec. */
    fun withAudioTrack(track: CastBridgeAudioTrack, releaseLocalPlayback: () -> Unit) = CastAudioBridgeSource(
        streamInfo = streamInfo,
        durationMs = durationMs,
        audioLanguage = track.language ?: audioLanguage,
        liveIdentity = liveIdentity,
        audioTrack = track,
        releaseLocalPlayback = releaseLocalPlayback
    )
}

enum class CastPlaybackReportMode {
    NONE,
    FAILURES_ONLY,
    SUCCESS_AND_FAILURE
}

sealed interface CastUiEvent {
    data object OpenRouteChooser : CastUiEvent
    data class ShowMessage(val messageResId: Int) : CastUiEvent
}
