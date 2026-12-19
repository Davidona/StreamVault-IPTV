package com.streamvault.feature.playback.cast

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

/** Last position reported by the receiver for the media this app loaded; VOD only. */
class CastRemoteProgressTracker {
    @Volatile
    private var positionMs: Long? = null

    @Volatile
    private var tracking = false

    fun onMediaLoaded(isLive: Boolean) {
        positionMs = null
        tracking = !isLive
    }

    fun onProgress(positionMs: Long) {
        if (tracking && positionMs >= 0L) this.positionMs = positionMs
    }

    /** Returns the last known position and clears it, so it is applied at most once. */
    fun consume(): Long? {
        val value = positionMs
        positionMs = null
        tracking = false
        return value?.takeIf { it > 0L }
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
