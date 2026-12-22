package com.streamvault.feature.playback.cast

import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.feature.playback.api.CastHlsSegmentFormat
import com.streamvault.feature.playback.api.CastMediaRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Keeps only the latest cast load running, so zaps cannot finish out of order. */
class CastLoadJobHolder {
    private var job: Job? = null

    fun launch(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Job {
        job?.cancel()
        return scope.launch(block = block).also { job = it }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}

/** Where the receiver got to, and the item that was loaded on it (null when the loader gave none). */
data class CastRemoteProgress(val positionMs: Long, val item: PlaybackHistory?)

/** Last position reported by the receiver for the media this app loaded; VOD only. */
class CastRemoteProgressTracker {
    @Volatile
    private var positionMs: Long? = null

    @Volatile
    private var tracking = false

    @Volatile
    private var item: PlaybackHistory? = null

    fun onMediaLoaded(isLive: Boolean, item: PlaybackHistory? = null) {
        this.item = item
        positionMs = null
        tracking = !isLive
    }

    fun onProgress(positionMs: Long) {
        // A receiver that finished or was closed reports 0: keep the last real position.
        if (tracking && positionMs > 0L) this.positionMs = positionMs
    }

    /** Returns the last known position and clears it, so it is applied at most once. */
    fun consume(): CastRemoteProgress? {
        val value = positionMs?.let { CastRemoteProgress(it, item) }
        positionMs = null
        item = null
        tracking = false
        return value
    }
}

/**
 * The Default Media Receiver cannot play raw MPEG-TS, so such a request is castable only when
 * the URL rewriter turned it into an HLS URL. Returns null when the request cannot be cast.
 */
internal fun resolveCastRequest(request: CastMediaRequest, rewrittenUrl: String): CastMediaRequest? {
    val unchanged = rewrittenUrl.trim() == request.url.trim()
    if (request.requiresCastRewrite && unchanged) return null
    if (request.mimeType.equals(CastMediaRequestFactory.MIME_MPEG_TS, ignoreCase = true)) {
        val isHls = rewrittenUrl.substringBefore('?').substringBefore('#').trim()
            .endsWith(".m3u8", ignoreCase = true)
        if (unchanged || !isHls) return null
        // The rewriter repackages the transport stream as HLS, so its segments are TS.
        return request.copy(
            url = rewrittenUrl,
            mimeType = CastMediaRequestFactory.MIME_HLS,
            hlsSegmentFormat = request.hlsSegmentFormat ?: CastHlsSegmentFormat.TS
        )
    }
    val isHls = request.mimeType.equals(CastMediaRequestFactory.MIME_HLS, ignoreCase = true)
    // Live IPTV HLS is TS. Without a declared format the receiver may assume another audio segment
    // format and play video with no sound.
    val segmentFormat = request.hlsSegmentFormat
        ?: CastHlsSegmentFormat.TS.takeIf { isHls && request.isLive }
    return request.copy(
        url = rewrittenUrl,
        hlsSegmentFormat = segmentFormat.takeIf { isHls }
    )
}
