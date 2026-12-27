package com.streamvault.feature.playback.cast

import com.google.android.gms.cast.MediaStatus
import com.streamvault.domain.model.PlaybackHistory
import com.streamvault.feature.playback.api.CastHlsSegmentFormat
import com.streamvault.feature.playback.api.CastMediaRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Keeps only the latest cast load running, so zaps cannot finish out of order. */
class CastLoadJobHolder {
    private var job: Job? = null

    val isActive: Boolean get() = job?.isActive == true

    fun launch(scope: CoroutineScope, block: suspend CoroutineScope.() -> Unit): Job {
        job?.cancel()
        return scope.launch(block = block).also { job = it }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }
}

/** Whether the receiver has media on its screen; a finished or stopped item leaves it idle. */
internal fun castReceiverHasMedia(playerState: Int): Boolean = when (playerState) {
    MediaStatus.PLAYER_STATE_PLAYING,
    MediaStatus.PLAYER_STATE_PAUSED,
    MediaStatus.PLAYER_STATE_BUFFERING,
    MediaStatus.PLAYER_STATE_LOADING -> true
    else -> false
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

    fun onProgress(positionMs: Long, durationMs: Long = 0L) {
        // The receiver knows the duration of an item the phone never loaded.
        val loaded = item
        if (tracking && durationMs > 0L && loaded != null && loaded.totalDurationMs <= 0L) {
            item = loaded.copy(totalDurationMs = durationMs)
        }
        // A receiver that finished or was closed reports 0: keep the last real position.
        if (tracking && positionMs > 0L) this.positionMs = positionMs
    }

    /** The last known position, left in place. */
    fun peek(): CastRemoteProgress? = positionMs?.let { CastRemoteProgress(it, item) }

    /** Returns the last known position and clears it, so it is applied at most once. */
    fun consume(): CastRemoteProgress? {
        val value = peek()
        positionMs = null
        item = null
        tracking = false
        return value
    }
}

/** Where a skip by [deltaMs] from [positionMs] lands; [durationMs] is 0 when unknown. */
internal fun castSkipTargetMs(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
    val target = (positionMs + deltaMs).coerceAtLeast(0L)
    return if (durationMs > 0L) target.coerceAtMost(durationMs) else target
}

/**
 * Judges from the receiver's status updates whether it has moved on from the converted stream at
 * [url], so the phone can stop converting. Until the receiver has reported [url], or the load
 * succeeded, the updates still describe what the TV played before. A failed load is not judged here.
 */
internal class CastBridgeReceiverWatch(private val url: String) {
    private var loaded = false

    fun onLoadSucceeded() {
        loaded = true
    }

    /** True when the receiver plays something else, or ended or stopped the converted stream. */
    fun hasMovedOn(contentId: String?, playerState: Int, idleReason: Int): Boolean {
        val idle = playerState == MediaStatus.PLAYER_STATE_IDLE
        // "Interrupted" announces a replacing load: ours over the old media, or another's over ours,
        // and then the next update names the other media.
        if (idle && idleReason == MediaStatus.IDLE_REASON_INTERRUPTED) return false
        if (contentId == url) loaded = true
        if (!loaded) return false
        if (contentId != null && contentId != url) return true
        return idle && idleReason != MediaStatus.IDLE_REASON_NONE
    }

    /** True when the receiver gave up on the converted stream itself, for example it cannot decode it. */
    fun failedToPlay(contentId: String?, playerState: Int, idleReason: Int): Boolean =
        loaded && (contentId == null || contentId == url) &&
            playerState == MediaStatus.PLAYER_STATE_IDLE && idleReason == MediaStatus.IDLE_REASON_ERROR
}

/** Tells whether the receiver played the loaded media to its end. */
internal class CastReplayWatch {
    private var url: String? = null
    private var played = false

    var finished = false
        private set

    fun onLoad(url: String?) {
        this.url = url
        played = false
        finished = false
    }

    fun onStatus(contentId: String?, playerState: Int, idleReason: Int) {
        if (contentId != null && contentId != url) {
            // Someone else's media: its end is not ours.
            played = false
            finished = false
        } else if (playerState != MediaStatus.PLAYER_STATE_IDLE) {
            if (contentId != null) {
                played = true
                finished = false
            }
        } else if (played && idleReason == MediaStatus.IDLE_REASON_FINISHED) {
            finished = true
        }
    }
}

/**
 * Decides when a converted stream has lost its receiver, so the phone stops downloading for nobody.
 *
 * A receiver that plays or buffers asks for a file every few seconds, so [NO_REQUEST_LIMIT_MS] of
 * silence means it is gone or cannot read; the limit leaves room for long stalls and full buffers.
 * A receiver paused while still connected may rightly be silent. Without the address the stream is
 * served on, nothing can read it: [ADDRESS_LOST_LIMIT_MS] still covers a short Wi-Fi drop.
 * The times are on a clock that stands still while the phone sleeps.
 */
internal class CastReceiverReachability(startMs: Long) {
    private var lastSeenMs = startMs
    private var addressLostSinceMs: Long? = null

    fun isGone(nowMs: Long, lastRequestMs: Long?, hasAddress: Boolean, pausedAndConnected: Boolean): Boolean {
        lastSeenMs = maxOf(lastSeenMs, lastRequestMs ?: lastSeenMs, if (pausedAndConnected) nowMs else lastSeenMs)
        addressLostSinceMs = if (hasAddress) null else addressLostSinceMs ?: nowMs
        val silentMs = nowMs - lastSeenMs
        val addressLostMs = addressLostSinceMs?.let { nowMs - it } ?: 0L
        return silentMs >= NO_REQUEST_LIMIT_MS ||
            (addressLostMs >= ADDRESS_LOST_LIMIT_MS && silentMs >= ADDRESS_LOST_LIMIT_MS)
    }

    companion object {
        const val NO_REQUEST_LIMIT_MS = 3 * 60_000L
        const val ADDRESS_LOST_LIMIT_MS = 60_000L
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
