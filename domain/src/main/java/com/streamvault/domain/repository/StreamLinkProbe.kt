package com.streamvault.domain.repository

import com.streamvault.domain.model.StreamLinkKind

/**
 * One cheap look at a pasted link (its content type and first bytes) to tell an IPTV provider's
 * channel list from a single stream. Used only when the user saves a link, never before Play.
 */
interface StreamLinkProbe {
    /**
     * Never throws. Returns [StreamLinkKind.STREAM] without touching the network for anything but
     * http/https, and [StreamLinkKind.UNKNOWN] when the server is unreachable or answers an error.
     * Blank [userAgent] / [referer] are not sent.
     */
    suspend fun probe(url: String, userAgent: String, referer: String): StreamLinkKind
}
