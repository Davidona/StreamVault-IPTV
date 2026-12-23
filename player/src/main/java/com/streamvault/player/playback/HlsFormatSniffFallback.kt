package com.streamvault.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.ParserException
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

/**
 * Remembers the extensionless sources that played only after being re-prepared as HLS, so the next
 * open prepares them as HLS straight away. A session is one explicit prepare of the engine; within it
 * the sniffing retry is allowed once, so a broken stream still ends in an error.
 */
internal class HlsSniffMemory(private val maxEntries: Int = 64) {
    private val knownHls = LinkedHashSet<String>()
    private var retriedMediaId: String? = null
    private var hintedMediaId: String? = null

    /** Starts a session and returns the stream type to prepare it with. */
    fun beginSession(mediaId: String, declaredStreamType: StreamType): StreamType {
        retriedMediaId = null
        hintedMediaId = mediaId.takeIf { declaredStreamType == StreamType.UNKNOWN && it in knownHls }
        return if (hintedMediaId != null) StreamType.HLS else declaredStreamType
    }

    /** The type to prepare a source with again within its session: one that played as HLS stays HLS. */
    fun knownStreamType(mediaId: String, declaredStreamType: StreamType): StreamType =
        if (declaredStreamType == StreamType.UNKNOWN && mediaId in knownHls) StreamType.HLS else declaredStreamType

    fun hasRetried(mediaId: String): Boolean = retriedMediaId == mediaId

    fun onRetriedAsHls(mediaId: String) {
        retriedMediaId = mediaId
    }

    /** Only a source that actually got ready as HLS is worth remembering. */
    fun onReady(mediaId: String?, streamType: StreamType?) {
        if (mediaId == null || streamType != StreamType.HLS) return
        if (retriedMediaId != mediaId && hintedMediaId != mediaId) return
        // Re-insert so the most recently played entry is evicted last.
        knownHls.remove(mediaId)
        knownHls.add(mediaId)
        while (knownHls.size > maxEntries) knownHls.remove(knownHls.first())
    }

    /**
     * True when a remembered source no longer parses as HLS before playback started: it is forgotten
     * and the caller should prepare it again with its declared type.
     */
    fun forgetIfStale(mediaId: String, error: Throwable, playbackStarted: Boolean): Boolean {
        if (playbackStarted || hintedMediaId != mediaId) return false
        if (generateSequence(error) { it.cause }.none { it is ParserException }) return false
        knownHls.remove(mediaId)
        hintedMediaId = null
        return true
    }

    fun renewedStreamType(currentStreamType: StreamType?, renewedStreamType: StreamType): StreamType {
        val sniffed = retriedMediaId != null || hintedMediaId != null
        return if (sniffed && currentStreamType == StreamType.HLS && renewedStreamType == StreamType.UNKNOWN) {
            StreamType.HLS
        } else {
            renewedStreamType
        }
    }
}
