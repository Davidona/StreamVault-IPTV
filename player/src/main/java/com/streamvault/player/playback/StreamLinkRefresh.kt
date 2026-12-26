package com.streamvault.player.playback

import com.streamvault.domain.model.StreamInfo
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** How long a retry waits for a new stream link before it uses the old one. */
internal const val STREAM_LINK_REFRESH_TIMEOUT_MS = 6_000L

/** A new link for [failed], or null when the app has none, fails or takes too long. */
internal suspend fun requestFreshStreamLink(
    failed: StreamInfo,
    refresher: suspend (StreamInfo) -> StreamInfo?
): StreamInfo? = try {
    withTimeoutOrNull(STREAM_LINK_REFRESH_TIMEOUT_MS) { refresher(failed) }
} catch (cancellation: CancellationException) {
    // Only the retry's own cancellation ends it, not one from inside the request.
    currentCoroutineContext().ensureActive()
    null
} catch (_: Exception) {
    null
}
