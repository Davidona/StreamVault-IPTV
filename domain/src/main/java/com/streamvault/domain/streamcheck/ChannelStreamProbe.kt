package com.streamvault.domain.streamcheck

import com.streamvault.domain.model.Channel
import com.streamvault.domain.model.Result
import com.streamvault.domain.model.StreamInfo

/** Turns a channel into the exact stream the player would open, including plugin preparation. */
interface ChannelStreamSource {
    suspend fun resolve(channel: Channel): Result<StreamInfo>

    /** Ends what [resolve] opened for [streamInfo], such as a plugin's playback session. */
    fun release(streamInfo: StreamInfo) = Unit
}

/**
 * Opens one live stream without showing or playing it to the user, and reports what really arrived.
 * Holds one provider connection while it runs and has closed it when [probe] returns or is cancelled.
 */
interface ChannelStreamProbe {
    suspend fun probe(streamInfo: StreamInfo): StreamProbeOutcome
}

/**
 * What was measured, never what the playlist or channel name claims.
 * [width] and [height] come from the decoded picture, [bitrateBps] from the bytes received per second of media, and
 * [framesPerSecond] from the times of the decoded frames, as a whole number (29.97 is 30).
 * Zero size, a null bitrate or a null frame rate means it could not be measured.
 * [efficientCodec] is set for HEVC, VP9 and AV1, which need clearly less bitrate than H.264 for the same picture.
 */
data class StreamQuality(
    val width: Int = 0,
    val height: Int = 0,
    val bitrateBps: Long? = null,
    val framesPerSecond: Int? = null,
    val efficientCodec: Boolean = false
) {
    val hasSize: Boolean get() = width > 0 && height > 0
}

sealed interface StreamProbeOutcome {
    /** Video arrived. [picture] says whether it was more than a black frame. */
    data class Video(val quality: StreamQuality, val picture: StreamPicture) : StreamProbeOutcome

    /** The stream carries sound and no video track (radio). */
    data object AudioOnly : StreamProbeOutcome

    data class Failed(val failure: StreamFailure) : StreamProbeOutcome
}

enum class StreamPicture {
    /** A frame with visible content was decoded. */
    VISIBLE,

    /** Every frame of a long, uninterrupted stretch was uniformly black. */
    BLACK,

    /** Looked black, but this device has not yet shown that it can read this kind of video. Worth another look. */
    BLACK_UNPROVEN,

    /** The frames could not be judged (protected content, a decoder this device lacks). Never a problem by itself. */
    UNVERIFIED
}

enum class StreamFailure {
    NOT_FOUND,
    UNREACHABLE,
    TIMED_OUT,
    NO_DATA,
    BAD_DATA,

    /** Refused (401/403). Providers also answer this when the account's connections are used up. */
    REFUSED,

    /** 5xx answers. Some panels send these for the connection limit too. */
    SERVER_ERROR,

    /** The provider said its connection limit is reached. */
    PROVIDER_BUSY,

    /** The stream arrives but this device cannot decode or decrypt it. */
    DEVICE_UNSUPPORTED,

    /** This device has no network. */
    OFFLINE;

    /** Says nothing about the channel itself, so it can never mark the channel as not working. */
    val isInconclusive: Boolean get() = this == PROVIDER_BUSY || this == DEVICE_UNSUPPORTED || this == OFFLINE

    /** Blames the channel only once another channel of the same provider is known to work. */
    val needsWorkingSibling: Boolean get() = this == REFUSED || this == SERVER_ERROR
}
