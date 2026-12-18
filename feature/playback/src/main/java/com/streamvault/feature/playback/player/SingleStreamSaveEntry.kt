package com.streamvault.feature.playback.player

import com.streamvault.domain.model.ManagedPlaylistEntry
import com.streamvault.domain.model.ManagedPlaylists
import com.streamvault.domain.model.StreamDrmSettings

/**
 * Builds the playlist entry offered by "Add to playlist" from a single-stream session. The name is
 * the request title, or the stream's host when the title is blank; User-Agent and Referer come from
 * [requestHeaders] (header names are case-insensitive), the rest of [requestHeaders] (for example
 * Cookie or Origin) is kept as the entry's other headers, and DRM comes from [drm].
 */
internal fun buildSingleStreamSaveEntry(
    streamUrl: String,
    title: String,
    requestHeaders: Map<String, String>,
    drm: StreamDrmSettings? = null
): ManagedPlaylistEntry {
    val url = streamUrl.trim()
    fun header(name: String): String = requestHeaders.entries
        .firstOrNull { it.key.trim().equals(name, ignoreCase = true) }
        ?.value
        ?.trim()
        .orEmpty()
    return ManagedPlaylistEntry(
        name = title.trim().ifEmpty { singleStreamHostLabel(url).orEmpty() },
        url = url,
        userAgent = header("User-Agent"),
        referer = header("Referer"),
        headers = requestHeaders
            .filterKeys { !it.trim().equals("User-Agent", ignoreCase = true) && !it.trim().equals("Referer", ignoreCase = true) }
            .entries.associate { (name, value) -> name.trim() to value.trim() }
            .filter { (name, value) -> value.isNotEmpty() && ManagedPlaylists.isValidHeaderName(name) && ManagedPlaylists.isValidHeaderValue(value) },
        drmScheme = drm?.scheme,
        drmLicense = drm?.license?.trim().orEmpty()
    )
}
