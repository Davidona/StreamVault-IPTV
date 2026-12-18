package com.streamvault.domain.model

/** What a pasted link points at, as far as a quick look at its first bytes can tell. */
enum class StreamLinkKind {
    /** An IPTV provider's channel list (an M3U with many entries), not one stream. */
    PROVIDER_PLAYLIST,

    /** One playable stream: HLS, DASH, a media file or a media content type. */
    STREAM,

    /** Anything else (a web page, an error, nothing). Treated like a stream by callers. */
    UNKNOWN
}

private val HLS_MARKERS = listOf(
    "#EXT-X-TARGETDURATION",
    "#EXT-X-STREAM-INF",
    "#EXT-X-MEDIA-SEQUENCE",
    "#EXT-X-VERSION",
    "#EXT-X-KEY",
    "#EXT-X-MAP",
    "#EXT-X-PLAYLIST-TYPE",
    "#EXT-X-INDEPENDENT-SEGMENTS",
    "#EXT-X-MEDIA:",
    "#EXT-X-ENDLIST"
)

private val IPTV_ATTRIBUTES = listOf("tvg-id=", "tvg-name=", "tvg-logo=", "group-title=")

private val SEGMENT_EXTENSIONS = setOf("ts", "m4s", "aac", "mp4", "m4a", "m4v", "cmfv", "cmfa", "vtt", "webvtt", "mp3")

private val ABSOLUTE_URI = Regex("^[A-Za-z][A-Za-z0-9+.-]*://.+")

/**
 * Classifies a link from its response [contentType] and the first bytes of its body ([head],
 * decoded as Latin-1 so binary data survives). Pure: no network, never throws. The head may be
 * cut off anywhere, so a half-read last line is ignored.
 */
fun classifyStreamLinkHead(contentType: String?, head: String): StreamLinkKind {
    val type = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    val text = head.trimStart { it == '\uFEFF' || it == '\u00EF' || it == '\u00BB' || it == '\u00BF' || it.isWhitespace() }

    if (text.startsWith("#EXTM3U", ignoreCase = true)) return classifyM3uText(text)

    if (looksBinaryMedia(head)) return StreamLinkKind.STREAM
    if (type.contains("mpegurl")) {
        // An HLS content type with a body that is not an M3U is still meant to be played.
        return if (type.contains("apple")) StreamLinkKind.STREAM else StreamLinkKind.UNKNOWN
    }
    if (type.startsWith("video/") || type.startsWith("audio/") || type == "application/dash+xml") {
        return StreamLinkKind.STREAM
    }
    if (text.startsWith("<?xml", ignoreCase = true) || text.startsWith("<MPD", ignoreCase = true)) {
        if (text.take(4096).contains("<MPD", ignoreCase = true)) return StreamLinkKind.STREAM
    }
    return StreamLinkKind.UNKNOWN
}

private fun classifyM3uText(text: String): StreamLinkKind {
    val lines = text.lineSequence().map { it.trim() }.toList()
    if (lines.any { line -> HLS_MARKERS.any { line.startsWith(it, ignoreCase = true) } }) return StreamLinkKind.STREAM

    var infCount = 0
    var withAttributes = 0
    var absoluteEntries = 0
    var nonSegmentEntries = 0
    var index = 0
    while (index < lines.size) {
        val line = lines[index]
        if (line.startsWith("#EXTINF", ignoreCase = true)) {
            infCount++
            val lower = line.lowercase()
            if (IPTV_ATTRIBUTES.any { lower.contains(it) }) withAttributes++
            // The URI is the next line that is neither blank nor another tag; the last one may be cut off.
            var next = index + 1
            while (next < lines.size && (lines[next].isEmpty() || lines[next].startsWith("#"))) next++
            if (next < lines.size) {
                val uri = lines[next]
                if (ABSOLUTE_URI.matches(uri)) {
                    absoluteEntries++
                    if (!isSegmentUri(uri)) nonSegmentEntries++
                }
            }
        }
        index++
    }
    return when {
        withAttributes > 0 -> StreamLinkKind.PROVIDER_PLAYLIST
        absoluteEntries >= 2 && nonSegmentEntries > 0 -> StreamLinkKind.PROVIDER_PLAYLIST
        // Media-playlist-like (segments, relative entries) or a one-entry list: not a provider.
        infCount > 0 -> StreamLinkKind.STREAM
        else -> StreamLinkKind.UNKNOWN
    }
}

private fun isSegmentUri(uri: String): Boolean {
    val path = uri.substringBefore('?').substringBefore('#')
    val extension = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return extension in SEGMENT_EXTENSIONS
}

private fun looksBinaryMedia(head: String): Boolean {
    if (head.length > 188 && head[0] == 'G' && head[188] == 'G') return true // MPEG-TS sync bytes 0x47
    if (head.length > 196 && head[4] == 'G' && head[196] == 'G') return true // M2TS (192-byte packets)
    if (head.length >= 8 && head.regionMatches(4, "ftyp", 0, 4)) return true // MP4 / MOV
    if (head.startsWith("FLV\u0001") || head.startsWith("OggS") || head.startsWith("ID3")) return true
    if (head.startsWith("\u001A\u0045\u00DF\u00A3")) return true // Matroska / WebM (EBML)
    return head.take(512).contains('\u0000')
}
