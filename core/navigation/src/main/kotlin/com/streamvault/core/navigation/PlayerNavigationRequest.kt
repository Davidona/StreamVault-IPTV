package com.streamvault.core.navigation

import java.io.Serializable

data class PlayerNavigationRequest(
    val streamUrl: String,
    val title: String,
    val channelId: String? = null,
    val internalId: Long = -1L,
    val categoryId: Long? = null,
    val providerId: Long? = null,
    val isVirtual: Boolean = false,
    val combinedProfileId: Long? = null,
    val combinedSourceFilterProviderId: Long? = null,
    val contentType: String = "LIVE",
    val artworkUrl: String? = null,
    val archiveStartMs: Long? = null,
    val archiveEndMs: Long? = null,
    val archiveTitle: String? = null,
    val returnDestination: AppDestination? = null,
    val seriesId: Long? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeId: Long? = null,
    /** Stable provider supplied content identity; never a local catalog row id. */
    val remoteContentId: String? = null,
    /** Stable provider supplied parent-series identity for series-wide preferences. */
    val remoteSeriesId: String? = null,
    val stremioPlaybackReference: StremioPlaybackReference? = null,
    val stremioMediaRequestHeaders: Map<String, String> = emptyMap(),
    val stremioInlineSubtitles: List<StremioSubtitlePlaybackSource> = emptyList(),
    val startMode: PlaybackStartMode = PlaybackStartMode.PROMPT,
    /** Distinguishes repeated external launches of the same item in a running player. */
    val externalLaunchId: Long? = null,
    /**
     * A play-only session started from the Single stream dialog: no provider or channel behind
     * it, so the player hides provider-only actions and offers "Add to playlist".
     */
    val isSingleStream: Boolean = false,
    /**
     * HTTP headers (User-Agent, Referer) the user gave for a single stream. Applied only to the
     * stream's own origin, through the same validation as add-on request headers.
     */
    val requestHeaders: Map<String, String> = emptyMap(),
    /**
     * DRM for a single stream: a DrmScheme name and its license (a license server URL, or ClearKey
     * `KID:KEY` pairs). Null without DRM.
     */
    val drmScheme: String? = null,
    val drmLicense: String? = null
) : Serializable {
    /** Data class output with the DRM license left out: for ClearKey it is the keys themselves. */
    override fun toString(): String =
        "PlayerNavigationRequest(streamUrl=$streamUrl, title=$title, channelId=$channelId, internalId=$internalId, " +
            "providerId=$providerId, contentType=$contentType, isSingleStream=$isSingleStream, " +
            "requestHeaders=${requestHeaders.keys}, drmScheme=$drmScheme, " +
            "drmLicense=${if (drmLicense.isNullOrEmpty()) "" else "<redacted>"})"
}
