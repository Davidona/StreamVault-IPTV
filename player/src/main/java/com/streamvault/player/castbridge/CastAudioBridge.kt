package com.streamvault.player.castbridge

import com.streamvault.domain.model.StreamInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * Public, Media3-free surface of the Cast audio bridge, for :feature:playback (which may not
 * import androidx.media3). The bridge plays a stream on the phone without showing it, passes the
 * video through, converts the audio to AAC, and offers the result as fMP4 HLS for a Cast receiver.
 */

/** An audio track of the stream a bridge converts. */
data class CastBridgeAudioTrack(
    /** Tells the tracks of one stream apart, two of one language too, and stays the same when it is opened again. */
    val id: String,
    /** The container's own id of the track, when it has one. */
    val formatId: String?,
    val language: String?,
    val label: String?,
    val mimeType: String? = null,
    val channelCount: Int = 0,
    /** This is the track being converted. */
    val isSelected: Boolean = false
)

data class CastBridgeRequest(
    val streamInfo: StreamInfo,
    val isLive: Boolean,
    /** VOD only: where the receiver will start. */
    val startPositionMs: Long = 0L,
    /** VOD only: total duration; required for a VOD bridge. */
    val durationMs: Long? = null,
    /** Language of the audio track to convert, or null for the stream's default. */
    val audioLanguage: String? = null,
    /** The audio track to convert; when the stream has no such track, [audioLanguage] decides. */
    val audioTrack: CastBridgeAudioTrack? = null,
    /**
     * Asked with the stream's audio and video MIME types once they are known. False ends the
     * bridge with [CastBridgeFailure.NOT_NEEDED], for a caller that never played the stream.
     */
    val needsConversion: (audioMimeType: String?, videoMimeType: String?) -> Boolean = { _, _ -> true }
)

/** A file the receiver asked for. */
class CastBridgeResource(val body: ByteArray, val contentType: String)

enum class CastBridgeFailure {
    /** The stream has no video track the receiver can take as-is (only H.264 and H.265 pass through). */
    UNSUPPORTED_VIDEO,
    /** The stream has no audio track the phone can decode. */
    NO_AUDIO,
    /** The phone's AAC encoder failed. */
    AUDIO_ENCODER,
    /** The source could not be played. */
    SOURCE_ERROR,
    /** Nothing playable arrived in time. */
    TIMEOUT,
    /** The receiver can play the stream as it is, see [CastBridgeRequest.needsConversion]. */
    NOT_NEEDED
}

sealed interface CastBridgeState {
    data object Starting : CastBridgeState
    /** Enough segments exist for the receiver to start. */
    data object Ready : CastBridgeState
    data class Failed(val reason: CastBridgeFailure) : CastBridgeState
    data object Stopped : CastBridgeState
}

interface CastBridgeSession {
    val state: StateFlow<CastBridgeState>
    val isLive: Boolean

    /** The audio tracks the phone can convert, filled once the stream has been opened. */
    val audioTracks: StateFlow<List<CastBridgeAudioTrack>> get() = MutableStateFlow(emptyList())

    /**
     * Returns the playlist, init segment or media segment called [name], waiting a little for a
     * segment that is about to be made. Null when it does not exist. Blocks: call off the main thread.
     */
    fun read(name: String): CastBridgeResource?

    fun stop()
}

interface CastAudioBridge {
    /** Starts converting [request]. Call [CastBridgeSession.stop] when the cast ends. */
    fun start(request: CastBridgeRequest): CastBridgeSession
}

/** Name of the playlist to load on the receiver, relative to the session's base URL. */
const val CAST_BRIDGE_PLAYLIST_NAME: String = BRIDGE_PLAYLIST_NAME
