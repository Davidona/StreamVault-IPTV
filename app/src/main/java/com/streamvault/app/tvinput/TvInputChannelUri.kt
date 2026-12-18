package com.streamvault.app.tvinput

import android.net.Uri
import com.streamvault.domain.model.StreamType

/**
 * Extracts the TvProvider channel row id from a tune URI. Unlike `ContentUris.parseId`, this never throws:
 * opaque URIs, URIs without a path and non-numeric last segments all yield null, and ids <= 0 are rejected.
 */
internal fun parseTvInputChannelId(channelUri: Uri): Long? =
    channelUri.lastPathSegment?.toLongOrNull()?.takeIf { it > 0L }

/**
 * Guesses the stream type of a channel URL whose provider did not say. The extension is read from the
 * URL's path, so a query or fragment (`index.m3u8?token=...`, common on IPTV links) does not hide it.
 */
internal fun inferTvInputStreamType(url: String): StreamType {
    val lower = url.trim().lowercase()
    if (lower.startsWith("rtsp")) return StreamType.RTSP
    val path = lower.substringBefore('#').substringBefore('?')
    return when {
        path.endsWith(".m3u8") -> StreamType.HLS
        path.endsWith(".mpd") -> StreamType.DASH
        path.contains(".isml/manifest") || path.contains(".ism/manifest") ||
            path.endsWith(".ism") || path.endsWith(".isml") -> StreamType.SMOOTH_STREAMING
        path.endsWith(".ts") -> StreamType.MPEG_TS
        else -> StreamType.PROGRESSIVE
    }
}
