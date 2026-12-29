package com.streamvault.feature.playback.cast

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.api.CastHlsSegmentFormat
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.feature.playback.api.CastRewriteRequiredReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CastSupportTest {

    @Test
    fun `new cast load cancels the previous one so it cannot finish later`() = runTest {
        val holder = CastLoadJobHolder()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val finished = mutableListOf<String>()
        val first = holder.launch(scope) { gate.await(); finished += "first" }
        scope.testScheduler.runCurrent()
        val second = holder.launch(scope) { finished += "second" }
        gate.complete(Unit)
        scope.testScheduler.advanceUntilIdle()

        assertThat(first.isCancelled).isTrue()
        assertThat(second.isCompleted).isTrue()
        assertThat(finished).containsExactly("second")
    }

    @Test
    fun `cancel stops the running load`() = runTest {
        val holder = CastLoadJobHolder()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val job = holder.launch(scope) { CompletableDeferred<Unit>().await() }
        scope.testScheduler.runCurrent()
        holder.cancel()
        assertThat(job.isCancelled).isTrue()
    }

    @Test
    fun `a receiver that stops asking is gone only after the full limit`() {
        val reachability = CastReceiverReachability(startMs = 0L)
        val limit = CastReceiverReachability.NO_REQUEST_LIMIT_MS
        fun gone(now: Long, lastRequest: Long?) =
            reachability.isGone(now, lastRequest, hasAddress = true, pausedAndConnected = false)

        assertThat(gone(limit - 1, lastRequest = null)).isFalse()
        // Each request starts the limit again.
        assertThat(gone(limit + 10_000L, lastRequest = limit - 1)).isFalse()
        assertThat(gone(2 * limit - 1, lastRequest = limit - 1)).isTrue()
    }

    @Test
    fun `a paused receiver that is still connected is not gone`() {
        val reachability = CastReceiverReachability(startMs = 0L)
        val hour = 60 * 60_000L

        assertThat(reachability.isGone(hour, null, hasAddress = true, pausedAndConnected = true)).isFalse()
        // Resumed: the limit counts from the end of the pause.
        assertThat(reachability.isGone(hour + 60_000L, null, hasAddress = true, pausedAndConnected = false)).isFalse()
    }

    @Test
    fun `losing the served address stops sooner but survives a short Wi-Fi drop`() {
        val reachability = CastReceiverReachability(startMs = 0L)
        fun gone(now: Long, hasAddress: Boolean) =
            reachability.isGone(now, lastRequestMs = null, hasAddress = hasAddress, pausedAndConnected = false)

        assertThat(gone(15_000L, hasAddress = false)).isFalse()
        assertThat(gone(45_000L, hasAddress = true)).isFalse()
        assertThat(gone(70_000L, hasAddress = false)).isFalse()
        assertThat(gone(70_000L + CastReceiverReachability.ADDRESS_LOST_LIMIT_MS, hasAddress = false)).isTrue()
    }

    @Test
    fun `progress tracker keeps latest VOD position and consumes it once`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false)
        tracker.onProgress(5_000L)
        tracker.onProgress(42_000L)
        assertThat(tracker.consume()?.positionMs).isEqualTo(42_000L)
        assertThat(tracker.consume()).isNull()
    }

    @Test
    fun `progress tracker ignores live content and unloaded state`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onProgress(9_000L)
        assertThat(tracker.consume()).isNull()
        tracker.onMediaLoaded(isLive = true)
        tracker.onProgress(9_000L)
        assertThat(tracker.consume()).isNull()
    }

    @Test
    fun `loading new media drops the previous position`() {
        val tracker = CastRemoteProgressTracker()
        tracker.onMediaLoaded(isLive = false)
        tracker.onProgress(30_000L)
        tracker.onMediaLoaded(isLive = false)
        assertThat(tracker.consume()).isNull()
    }

    @Test
    fun `raw MPEG-TS without an HLS rewrite is unsupported`() {
        val request = tsRequest("https://example.test/live/1.ts")
        assertThat(resolveCastRequest(request, request.url)).isNull()
        assertThat(resolveCastRequest(request, "https://proxy.test/stream/1.ts")).isNull()
    }

    @Test
    fun `MPEG-TS rewritten to HLS is castable as HLS`() {
        val request = tsRequest("https://example.test/live/1.ts")
        val resolved = resolveCastRequest(request, "https://proxy.test/hls/1.m3u8?token=a")
        assertThat(resolved?.url).isEqualTo("https://proxy.test/hls/1.m3u8?token=a")
        assertThat(resolved?.mimeType).isEqualTo(CastMediaRequestFactory.MIME_HLS)
    }

    @Test
    fun `non transport-stream requests keep existing rewrite rules`() {
        val hls = CastMediaRequest(
            url = "https://example.test/a.m3u8",
            title = "t",
            mimeType = CastMediaRequestFactory.MIME_HLS
        )
        assertThat(resolveCastRequest(hls, hls.url)?.url).isEqualTo(hls.url)
        val needsRewrite = hls.copy(rewriteRequiredReason = CastRewriteRequiredReason.CUSTOM_HEADERS)
        assertThat(resolveCastRequest(needsRewrite, needsRewrite.url)).isNull()
        assertThat(resolveCastRequest(needsRewrite, "https://proxy.test/a.m3u8")?.url)
            .isEqualTo("https://proxy.test/a.m3u8")
    }

    @Test
    fun `MPEG-TS rewritten to HLS declares TS segments`() {
        val resolved = resolveCastRequest(tsRequest("https://example.test/live/1.ts"), "https://proxy.test/hls/1.m3u8")
        assertThat(resolved?.hlsSegmentFormat).isEqualTo(CastHlsSegmentFormat.TS)
    }

    @Test
    fun `live HLS defaults to TS segments, VOD HLS keeps the receiver default`() {
        val live = CastMediaRequest(
            url = "https://example.test/live.m3u8",
            title = "t",
            mimeType = CastMediaRequestFactory.MIME_HLS,
            isLive = true
        )
        assertThat(resolveCastRequest(live, live.url)?.hlsSegmentFormat).isEqualTo(CastHlsSegmentFormat.TS)
        val vod = live.copy(isLive = false)
        assertThat(resolveCastRequest(vod, vod.url)?.hlsSegmentFormat).isNull()
    }

    @Test
    fun `segment format seen on the phone wins and is dropped for non-HLS media`() {
        val live = CastMediaRequest(
            url = "https://example.test/live.m3u8",
            title = "t",
            mimeType = CastMediaRequestFactory.MIME_HLS,
            isLive = true,
            hlsSegmentFormat = CastHlsSegmentFormat.FMP4
        )
        assertThat(resolveCastRequest(live, live.url)?.hlsSegmentFormat).isEqualTo(CastHlsSegmentFormat.FMP4)
        val mp4 = live.copy(url = "https://example.test/movie.mp4", mimeType = CastMediaRequestFactory.MIME_VIDEO)
        assertThat(resolveCastRequest(mp4, mp4.url)?.hlsSegmentFormat).isNull()
    }

    private fun tsRequest(url: String) = CastMediaRequest(
        url = url,
        title = "Live",
        mimeType = CastMediaRequestFactory.MIME_MPEG_TS,
        isLive = true
    )
}
