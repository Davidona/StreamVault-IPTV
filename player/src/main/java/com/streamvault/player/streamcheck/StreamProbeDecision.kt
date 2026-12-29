package com.streamvault.player.streamcheck

import com.streamvault.domain.streamcheck.StreamFailure
import com.streamvault.domain.streamcheck.StreamPicture
import com.streamvault.domain.streamcheck.StreamProbeOutcome
import com.streamvault.domain.streamcheck.StreamQuality

/** Everything the probe knows at one moment. Times are since the stream was opened unless noted. */
internal data class StreamProbeSnapshot(
    val elapsedMs: Long,
    val hasVideoTrack: Boolean = false,
    val hasAudioTrack: Boolean = false,
    /** This device has a decoder for the video track. Without one the player "ends" at once. */
    val videoSupported: Boolean = true,
    val quality: StreamQuality = StreamQuality(),
    val bitrateMediaMs: Long = 0L,
    val visibleSamples: Int = 0,
    val blackSamples: Int = 0,
    val blackSpanMs: Long = 0L,
    /** When the first frame with content was seen; null before that. */
    val visibleSinceMs: Long? = null,
    /** The decoder produced pictures, whether or not they could be read back. */
    val framesDecoded: Boolean = false,
    /** Black and missing frames mean something: frames can be read, and this device has shown it can read them. */
    val pictureTrusted: Boolean = true,
    val error: StreamFailure? = null,
    /** Last load problem the player is still retrying, and how often in a row it came back. */
    val pendingFailure: StreamFailure? = null,
    val failedLoads: Int = 0,
    val ended: Boolean = false
)

/** The probe's result, or null to keep watching. */
internal fun decideStreamProbe(now: StreamProbeSnapshot): StreamProbeOutcome? {
    val sawPicture = now.visibleSamples >= VISIBLE_SAMPLES
    val sawFrames = now.visibleSamples + now.blackSamples > 0
    fun video(picture: StreamPicture) = StreamProbeOutcome.Video(now.quality, picture)

    // Before "ended": with sound switched off, a radio channel gives the player nothing to play.
    if (now.hasAudioTrack && !now.hasVideoTrack) return StreamProbeOutcome.AudioOnly
    if (now.error != null || now.ended) {
        return when {
            sawPicture -> video(StreamPicture.VISIBLE)
            sawFrames -> video(StreamPicture.UNVERIFIED)
            now.error != null -> StreamProbeOutcome.Failed(now.error)
            now.hasVideoTrack && !now.videoSupported -> StreamProbeOutcome.Failed(StreamFailure.DEVICE_UNSUPPORTED)
            else -> StreamProbeOutcome.Failed(StreamFailure.NO_DATA)
        }
    }
    if (!sawFrames && now.pendingFailure != null && now.failedLoads >= MAX_FAILED_LOADS) {
        return StreamProbeOutcome.Failed(now.pendingFailure)
    }

    if (sawPicture) {
        val waitedMs = now.elapsedMs - (now.visibleSinceMs ?: now.elapsedMs)
        // Usually known within half a second; a stream with uneven frame times is not held up for it.
        val frameRateDone = now.quality.framesPerSecond != null || waitedMs >= MAX_FRAME_RATE_WAIT_MS
        val measured = now.quality.hasSize && now.bitrateMediaMs >= BITRATE_MEDIA_MS && frameRateDone
        val done = measured || waitedMs >= MAX_BITRATE_WAIT_MS
        return if (done) video(StreamPicture.VISIBLE) else null
    }
    if (now.visibleSamples == 0 && now.blackSpanMs >= BLACK_SPAN_MS && now.blackSamples >= BLACK_SAMPLES) {
        return video(if (now.pictureTrusted) StreamPicture.BLACK else StreamPicture.BLACK_UNPROVEN)
    }
    if (!sawFrames && now.elapsedMs >= START_LIMIT_MS) {
        return when {
            now.framesDecoded -> video(StreamPicture.UNVERIFIED)
            !now.hasVideoTrack -> StreamProbeOutcome.Failed(now.pendingFailure ?: StreamFailure.TIMED_OUT)
            now.pictureTrusted -> StreamProbeOutcome.Failed(now.pendingFailure ?: StreamFailure.NO_DATA)
            // Could be this device as well as the channel.
            else -> StreamProbeOutcome.Failed(now.pendingFailure ?: StreamFailure.DEVICE_UNSUPPORTED)
        }
    }
    return if (now.elapsedMs >= TOTAL_LIMIT_MS) video(StreamPicture.UNVERIFIED) else null
}

internal const val VISIBLE_SAMPLES = 2
internal const val BITRATE_MEDIA_MS = 6_000L
internal const val MAX_BITRATE_WAIT_MS = 10_000L
internal const val MAX_FRAME_RATE_WAIT_MS = 3_000L

/** Longer than any fade, scene change or gap between adverts. */
internal const val BLACK_SPAN_MS = 10_000L
internal const val BLACK_SAMPLES = 20
internal const val MAX_FAILED_LOADS = 3
internal const val START_LIMIT_MS = 20_000L
internal const val TOTAL_LIMIT_MS = 40_000L
