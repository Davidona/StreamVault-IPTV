package com.streamvault.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist

/** The container of the HLS media segments being played. */
enum class HlsSegmentContainer {
    /** MPEG-2 transport stream segments. */
    TS,

    /** Fragmented MP4 (CMAF) segments, announced by EXT-X-MAP. */
    FMP4
}

private val FMP4_SEGMENT_EXTENSIONS = setOf("mp4", "m4s", "m4v", "m4a", "cmfv", "cmfa")

@UnstableApi
internal fun HlsManifest.segmentContainer(): HlsSegmentContainer? = mediaPlaylist.segmentContainer()

@UnstableApi
internal fun HlsMediaPlaylist.segmentContainer(): HlsSegmentContainer? {
    val segment = segments.firstOrNull() ?: return null
    if (segment.initializationSegment != null) return HlsSegmentContainer.FMP4
    return hlsSegmentContainerForUrl(segment.url)
}

/** Guesses the container from a segment URL; TS unless the extension says fragmented MP4. */
internal fun hlsSegmentContainerForUrl(url: String): HlsSegmentContainer {
    val extension = url.substringBefore('?').substringBefore('#')
        .substringAfterLast('/')
        .substringAfterLast('.', missingDelimiterValue = "")
        .lowercase()
    return if (extension in FMP4_SEGMENT_EXTENSIONS) HlsSegmentContainer.FMP4 else HlsSegmentContainer.TS
}
