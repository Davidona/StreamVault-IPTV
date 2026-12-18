package com.streamvault.feature.playback.player

import com.streamvault.core.navigation.StremioPlaybackReference
import com.streamvault.domain.model.stremio.StremioMediaRequestHeaders
import java.net.URI

/** Outcome of deciding which caller-supplied request headers a prepared stream may carry. */
internal sealed interface RequestHeaderResolution {
    /** The stream carries no request headers. */
    data object None : RequestHeaderResolution

    /** The supplied headers are malformed or unsafe; playback must fail instead of dropping them. */
    data object Invalid : RequestHeaderResolution

    /** Headers validated and scoped to the stream's own http(s) origin. */
    data class Scoped(val value: StremioMediaRequestHeaders) : RequestHeaderResolution
}

/**
 * Picks the header source for a stream. A Stremio playback uses its add-on headers; a single-stream
 * (or any other) session without a Stremio reference uses [requestHeaders] when it has any. Both
 * go through [stremioMediaHeaderPolicy], so headers never leave the stream's own http(s) origin.
 */
internal fun resolveRequestHeaderPolicy(
    streamUrl: String,
    stremioPlaybackReference: StremioPlaybackReference?,
    stremioMediaRequestHeaders: Map<String, String>,
    requestHeaders: Map<String, String>
): RequestHeaderResolution {
    val supplied = when {
        stremioPlaybackReference != null -> stremioMediaRequestHeaders
        requestHeaders.isNotEmpty() -> requestHeaders
        else -> return RequestHeaderResolution.None
    }
    return when (val policy = stremioMediaHeaderPolicy(streamUrl, supplied)) {
        StremioMediaHeaderPolicy.NotApplicable -> RequestHeaderResolution.None
        StremioMediaHeaderPolicy.Invalid -> RequestHeaderResolution.Invalid
        is StremioMediaHeaderPolicy.Scoped -> RequestHeaderResolution.Scoped(policy.value)
    }
}

/** The stream's host, shown in place of a channel or provider name for a single-stream session. */
internal fun singleStreamHostLabel(streamUrl: String): String? =
    runCatching { URI(streamUrl.trim()).host }.getOrNull()?.takeIf { it.isNotBlank() }
