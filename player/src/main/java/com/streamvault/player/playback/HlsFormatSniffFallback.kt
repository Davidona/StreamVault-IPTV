package com.streamvault.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import com.streamvault.domain.model.StreamType

/**
 * HLS behind an extensionless or redirecting URL (`http://host/play/abc`) is not recognized by the URL
 * resolver and is opened as a progressive source, where no extractor recognizes the playlist text. Before
 * the first frame, retry such a source once as HLS. A real TS or MP4 stream never fails this way.
 */
@OptIn(UnstableApi::class)
internal fun shouldRetryUnrecognizedSourceAsHls(
    error: Throwable,
    resolvedStreamType: ResolvedStreamType,
    declaredStreamType: StreamType,
    playbackStarted: Boolean,
    alreadyRetriedAsHls: Boolean
): Boolean {
    if (playbackStarted || alreadyRetriedAsHls) return false
    if (declaredStreamType != StreamType.UNKNOWN) return false
    if (resolvedStreamType != ResolvedStreamType.UNKNOWN &&
        resolvedStreamType != ResolvedStreamType.MPEG_TS_LIVE
    ) return false
    return generateSequence(error) { it.cause }.any { it is UnrecognizedInputFormatException }
}
