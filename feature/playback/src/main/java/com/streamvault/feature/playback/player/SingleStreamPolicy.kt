package com.streamvault.feature.playback.player

import com.streamvault.core.navigation.StremioPlaybackReference
import com.streamvault.domain.model.stremio.StremioMediaRequestHeaders
import com.streamvault.domain.model.stremio.originScopedRequestHeaders
import com.streamvault.domain.util.StreamEntryUrlPolicy
import java.net.URI
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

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
 * are scoped, so headers never leave the stream's own http(s) origin.
 */
internal fun resolveRequestHeaderPolicy(
    streamUrl: String,
    stremioPlaybackReference: StremioPlaybackReference?,
    stremioMediaRequestHeaders: Map<String, String>,
    requestHeaders: Map<String, String>
): RequestHeaderResolution {
    if (stremioPlaybackReference == null) {
        return if (requestHeaders.isEmpty()) {
            RequestHeaderResolution.None
        } else {
            typedStreamHeaderPolicy(streamUrl, requestHeaders)
        }
    }
    return when (val policy = stremioMediaHeaderPolicy(streamUrl, stremioMediaRequestHeaders)) {
        StremioMediaHeaderPolicy.NotApplicable -> RequestHeaderResolution.None
        StremioMediaHeaderPolicy.Invalid -> RequestHeaderResolution.Invalid
        is StremioMediaHeaderPolicy.Scoped -> RequestHeaderResolution.Scoped(policy.value)
    }
}

/**
 * Headers for a link the user gave. The origin comes from OkHttp, which also makes the request, so
 * links with a login, a `_` in the host or `{ [ |` in the path keep their headers. The login is
 * not part of the origin.
 */
private fun typedStreamHeaderPolicy(
    streamUrl: String,
    requestHeaders: Map<String, String>
): RequestHeaderResolution {
    val scheme = StreamEntryUrlPolicy.schemeOf(streamUrl)
    if (scheme != "http" && scheme != "https") return RequestHeaderResolution.None
    val url = streamUrl.trim().toHttpUrlOrNull() ?: return RequestHeaderResolution.Invalid
    val host = if (':' in url.host) "[${url.host}]" else url.host
    return originScopedRequestHeaders("${url.scheme}://$host:${url.port}", requestHeaders)
        ?.let { RequestHeaderResolution.Scoped(it) }
        ?: RequestHeaderResolution.Invalid
}

/** The stream's host, shown in place of a channel or provider name for a single-stream session. */
internal fun singleStreamHostLabel(streamUrl: String): String? =
    runCatching {
        val uri = URI(streamUrl.trim())
        // URI reports no host for a name with an underscore, so take it from the authority.
        uri.host ?: uri.rawAuthority?.substringAfterLast('@')?.substringBefore(':')
    }.getOrNull()?.takeIf { it.isNotBlank() }
