package com.streamvault.player.timeshift

import java.io.IOException
import java.net.URI
import java.util.Locale

/*
 * HLS live rewind: playlist parsing, capture dedupe, and snapshot playlist generation.
 * Pure functions so the rules are unit-testable without a network or a player.
 */

internal data class HlsByteRange(val length: Long, val offset: Long) {
    val rangeHeader: String get() = "bytes=$offset-${offset + length - 1}"
}

/** An `EXT-X-KEY` in effect for a segment. [uri] is absolute; [iv] is the explicit IV if one was given. */
internal data class HlsKeyInfo(
    val method: String,
    val uri: String?,
    val iv: String?,
    val keyFormat: String?,
    val keyFormatVersions: String?
) {
    /** Identity-format keys are plain bytes we can fetch once and serve locally. */
    val isLocalizable: Boolean
        get() = uri != null && !method.equals("NONE", ignoreCase = true) &&
            (keyFormat == null || keyFormat.equals("identity", ignoreCase = true))
}

internal data class HlsMapInfo(val uri: String, val byteRange: HlsByteRange?) {
    val dedupeKey: String get() = "$uri|${byteRange?.rangeHeader.orEmpty()}"
}

internal data class RemoteHlsSegment(
    val uri: String,
    val durationMs: Long,
    val mediaSequence: Long = 0L,
    /** Absolute discontinuity sequence number of this segment. */
    val discontinuitySequence: Long = 0L,
    val key: HlsKeyInfo? = null,
    val map: HlsMapInfo? = null,
    val byteRange: HlsByteRange? = null
) {
    val dedupeKey: String get() = "$uri|${byteRange?.rangeHeader.orEmpty()}"

    /** Byte range as the player's request (DataSpec position/length) sees it; -1 is "to the end". */
    val rangeStart: Long get() = byteRange?.offset ?: 0L
    val rangeLength: Long get() = byteRange?.length ?: -1L
}

internal data class HlsAudioRendition(
    val uri: String,
    val name: String?,
    val language: String?,
    val channels: String?,
    val groupId: String? = null
)

/** One `EXT-X-STREAM-INF` variant of a master playlist. */
internal data class HlsVariant(val url: String, val attributes: Map<String, String>)

internal sealed interface ParsedHlsPlaylist {
    data class Master(
        val variantUrl: String,
        /** Attributes of the chosen `EXT-X-STREAM-INF` that describe the variant (BANDWIDTH, CODECS, ...). */
        val variantAttributes: Map<String, String>,
        /** The variant's separate (demuxed) default audio rendition, if it has one with its own playlist. */
        val audio: HlsAudioRendition?,
        /** Every variant, so capture can follow the one the player is loading. */
        val variants: List<HlsVariant> = emptyList(),
        /** Every audio rendition that has its own playlist. */
        val audioRenditions: List<HlsAudioRendition> = emptyList()
    ) : ParsedHlsPlaylist {
        /** Audio renditions (with their own playlist) of [variant]'s audio group. */
        fun audioRenditionsFor(variant: HlsVariant): List<HlsAudioRendition> {
            val group = variant.attributes["AUDIO"] ?: return emptyList()
            return audioRenditions.filter { it.groupId == group }
        }
    }

    data class Media(
        val targetDurationSeconds: Int,
        val endList: Boolean,
        val mediaSequence: Long,
        val discontinuitySequence: Long,
        val segments: List<RemoteHlsSegment>
    ) : ParsedHlsPlaylist
}

private val HLS_ATTRIBUTE = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

internal fun parseHlsAttributes(line: String): Map<String, String> {
    val list = line.substringAfter(':', "")
    return HLS_ATTRIBUTE.findAll(list).associate { match ->
        match.groupValues[1] to match.groupValues[2].removeSurrounding("\"")
    }
}

private fun resolveHlsUri(baseUrl: String, value: String): String =
    runCatching { URI(baseUrl).resolve(value).toString() }.getOrDefault(value)

private fun parseByteRange(value: String, nextImplicitOffset: Long?): HlsByteRange? {
    val length = value.substringBefore('@').trim().toLongOrNull() ?: return null
    val offset = if (value.contains('@')) value.substringAfter('@').trim().toLongOrNull() else nextImplicitOffset
    return HlsByteRange(length, offset ?: 0L)
}

internal fun parseHlsTimeshiftPlaylist(baseUrl: String, rawText: String): ParsedHlsPlaylist {
    val lines = rawText.lineSequence().map(String::trim).filter { it.isNotEmpty() }.toList()
    if (lines.any { it.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) }) {
        return parseHlsMaster(baseUrl, lines)
    }

    var targetDurationSeconds = 6
    var endList = false
    var mediaSequence = 0L
    var discontinuitySequence = 0L
    var discontinuitiesSeen = 0L
    val segments = mutableListOf<RemoteHlsSegment>()
    var currentDurationMs = 6_000L
    var nextSequence = 0L
    var currentKey: HlsKeyInfo? = null
    var currentMap: HlsMapInfo? = null
    var pendingByteRange: String? = null
    val nextByteRangeOffset = HashMap<String, Long>()
    lines.forEach { line ->
        when {
            line.startsWith("#EXT-X-TARGETDURATION", ignoreCase = true) ->
                targetDurationSeconds = line.substringAfter(':', "6").trim().toIntOrNull() ?: 6

            line.startsWith("#EXT-X-MEDIA-SEQUENCE", ignoreCase = true) -> {
                mediaSequence = line.substringAfter(':', "0").trim().toLongOrNull() ?: 0L
                nextSequence = mediaSequence
            }

            line.startsWith("#EXT-X-DISCONTINUITY-SEQUENCE", ignoreCase = true) ->
                discontinuitySequence = line.substringAfter(':', "0").trim().toLongOrNull() ?: 0L

            line.equals("#EXT-X-DISCONTINUITY", ignoreCase = true) -> discontinuitiesSeen++

            line.startsWith("#EXT-X-KEY", ignoreCase = true) -> {
                val attributes = parseHlsAttributes(line)
                val method = attributes["METHOD"] ?: "NONE"
                currentKey = if (method.equals("NONE", ignoreCase = true)) {
                    null
                } else {
                    HlsKeyInfo(
                        method = method,
                        uri = attributes["URI"]?.let { resolveHlsUri(baseUrl, it) },
                        iv = attributes["IV"],
                        keyFormat = attributes["KEYFORMAT"],
                        keyFormatVersions = attributes["KEYFORMATVERSIONS"]
                    )
                }
            }

            line.startsWith("#EXT-X-MAP", ignoreCase = true) -> {
                val attributes = parseHlsAttributes(line)
                currentMap = attributes["URI"]?.let { uri ->
                    HlsMapInfo(
                        uri = resolveHlsUri(baseUrl, uri),
                        byteRange = attributes["BYTERANGE"]?.let { parseByteRange(it, nextImplicitOffset = 0L) }
                    )
                }
            }

            line.startsWith("#EXT-X-BYTERANGE", ignoreCase = true) -> pendingByteRange = line.substringAfter(':', "")

            line.startsWith("#EXTINF", ignoreCase = true) ->
                currentDurationMs = ((line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 6.0) * 1000.0).toLong()

            line.startsWith("#EXT-X-ENDLIST", ignoreCase = true) -> endList = true
            line.startsWith("#") -> Unit
            else -> {
                val uri = resolveHlsUri(baseUrl, line)
                val byteRange = pendingByteRange?.let { parseByteRange(it, nextByteRangeOffset[uri]) }
                byteRange?.let { nextByteRangeOffset[uri] = it.offset + it.length }
                pendingByteRange = null
                segments += RemoteHlsSegment(
                    uri = uri,
                    durationMs = currentDurationMs.coerceAtLeast(1L),
                    mediaSequence = nextSequence,
                    discontinuitySequence = discontinuitySequence + discontinuitiesSeen,
                    key = currentKey,
                    map = currentMap,
                    byteRange = byteRange
                )
                nextSequence++
            }
        }
    }
    return ParsedHlsPlaylist.Media(
        targetDurationSeconds = targetDurationSeconds,
        endList = endList,
        mediaSequence = mediaSequence,
        discontinuitySequence = discontinuitySequence,
        segments = segments
    )
}

private fun parseHlsMaster(baseUrl: String, lines: List<String>): ParsedHlsPlaylist.Master {
    data class Variant(val bandwidth: Long, val url: String, val attributes: Map<String, String>)
    val variants = mutableListOf<Variant>()
    val audioRenditions = mutableListOf<Map<String, String>>()
    lines.forEachIndexed { index, line ->
        when {
            line.startsWith("#EXT-X-MEDIA:", ignoreCase = true) -> {
                val attributes = parseHlsAttributes(line)
                if (attributes["TYPE"].equals("AUDIO", ignoreCase = true)) audioRenditions += attributes
            }

            line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true) -> {
                val next = lines.getOrNull(index + 1)?.takeIf { !it.startsWith("#") } ?: return@forEachIndexed
                val attributes = parseHlsAttributes(line)
                variants += Variant(
                    bandwidth = attributes["BANDWIDTH"]?.toLongOrNull() ?: 0L,
                    url = resolveHlsUri(baseUrl, next),
                    attributes = attributes
                )
            }
        }
    }
    // Middle-bandwidth variant: balances quality against storage.
    val variant = variants.sortedBy { it.bandwidth }.getOrNull(variants.size / 2)
        ?: throw IOException("No playable HLS variants were available.")
    val audioGroup = variant.attributes["AUDIO"]
    val audio = audioGroup?.let { group ->
        val inGroup = audioRenditions.filter { it["GROUP-ID"] == group }
        val chosen = inGroup.firstOrNull { it["DEFAULT"].equals("YES", ignoreCase = true) }
            ?: inGroup.firstOrNull { it["AUTOSELECT"].equals("YES", ignoreCase = true) }
            ?: inGroup.firstOrNull()
        // A rendition without URI is muxed into the variant: nothing separate to capture.
        chosen?.get("URI")?.let { uri ->
            HlsAudioRendition(
                uri = resolveHlsUri(baseUrl, uri),
                name = chosen["NAME"],
                language = chosen["LANGUAGE"],
                channels = chosen["CHANNELS"]
            )
        }
    }
    val renditionsWithPlaylist = audioRenditions.mapNotNull { attributes ->
        attributes["URI"]?.let { uri ->
            HlsAudioRendition(
                uri = resolveHlsUri(baseUrl, uri),
                name = attributes["NAME"],
                language = attributes["LANGUAGE"],
                channels = attributes["CHANNELS"],
                groupId = attributes["GROUP-ID"]
            )
        }
    }
    return ParsedHlsPlaylist.Master(
        variantUrl = variant.url,
        variantAttributes = variant.attributes,
        audio = audio,
        variants = variants.map { HlsVariant(it.url, it.attributes) },
        audioRenditions = renditionsWithPlaylist
    )
}

/**
 * Decides which segments of a polled media playlist are new.
 *
 * - Dedupe is by media sequence plus the segment URI (and byte range): an
 *   `EXT-X-DISCONTINUITY-SEQUENCE` change never re-fetches the window.
 * - The first pass (and the first pass after a detected stream restart) starts near the live
 *   edge, the last [firstPassTargetDurations] target durations, instead of the whole DVR window.
 */
internal class HlsCaptureCursor(
    private val firstPassTargetDurations: Int = HLS_FIRST_PASS_TARGET_DURATIONS,
    private val maxRememberedSegments: Int = 4_096
) {
    var lastMediaSequence: Long = -1L
        private set
    private val captured = LinkedHashSet<String>()
    private var restartPending = false

    fun selectNew(playlist: ParsedHlsPlaylist.Media): List<RemoteHlsSegment> {
        val segments = playlist.segments
        if (segments.isEmpty()) return emptyList()
        val maxSequence = segments.last().mediaSequence
        if (lastMediaSequence >= 0L && maxSequence < lastMediaSequence && segments.none { it.dedupeKey in captured }) {
            // The media sequence went backwards and nothing is familiar: the stream restarted.
            lastMediaSequence = -1L
            restartPending = true
        }
        val fresh = segments.filter { it.mediaSequence > lastMediaSequence && it.dedupeKey !in captured }
        if (lastMediaSequence >= 0L) return fresh
        val edgeBudgetMs = playlist.targetDurationSeconds.coerceAtLeast(1) * 1_000L * firstPassTargetDurations
        val tail = ArrayDeque<RemoteHlsSegment>()
        var accumulatedMs = 0L
        for (segment in fresh.asReversed()) {
            if (tail.isNotEmpty() && accumulatedMs + segment.durationMs > edgeBudgetMs) break
            tail.addFirst(segment)
            accumulatedMs += segment.durationMs
        }
        return tail.toList()
    }

    /** Records [segment] as captured; returns true when it starts after a detected stream restart. */
    fun markCaptured(segment: RemoteHlsSegment): Boolean {
        lastMediaSequence = maxOf(lastMediaSequence, segment.mediaSequence)
        captured += segment.dedupeKey
        while (captured.size > maxRememberedSegments) captured.remove(captured.first())
        val restarted = restartPending
        restartPending = false
        return restarted
    }
}

internal const val HLS_FIRST_PASS_TARGET_DURATIONS = 3

/** One segment of a generated (static) HLS snapshot playlist. URIs point at local files. */
internal data class HlsSnapshotSegment(
    val uri: String,
    val durationMs: Long,
    val mediaSequence: Long,
    val discontinuitySequence: Long,
    /** Set when capture knows there is a break before this segment (stream restart, missed segments). */
    val forceDiscontinuity: Boolean = false,
    val key: HlsKeyInfo? = null,
    val mapUri: String? = null
)

/**
 * Builds a static media playlist over captured segments, keeping the boundaries Media3 needs:
 * `EXT-X-DISCONTINUITY` at timestamp breaks, `EXT-X-KEY` (with an explicit IV, because the
 * snapshot renumbers media sequences and the implicit IV is the original sequence number) and
 * `EXT-X-MAP` whenever the init segment changes.
 */
internal fun buildHlsSnapshotMediaPlaylist(segments: List<HlsSnapshotSegment>): String = buildString {
    val targetDurationSeconds = segments.maxOfOrNull { ((it.durationMs + 999L) / 1000L).toInt() }?.coerceAtLeast(1) ?: 1
    appendLine("#EXTM3U")
    appendLine("#EXT-X-VERSION:6")
    appendLine("#EXT-X-TARGETDURATION:$targetDurationSeconds")
    appendLine("#EXT-X-MEDIA-SEQUENCE:0")
    var lastKeyLine: String? = null
    var lastMapUri: String? = null
    segments.forEachIndexed { index, segment ->
        val previous = segments.getOrNull(index - 1)
        if (previous != null && (
                segment.forceDiscontinuity ||
                    segment.discontinuitySequence != previous.discontinuitySequence ||
                    segment.mediaSequence != previous.mediaSequence + 1
                )
        ) {
            appendLine("#EXT-X-DISCONTINUITY")
        }
        val keyLine = segment.key?.let { hlsSnapshotKeyLine(it, segment.mediaSequence) }
            ?: if (lastKeyLine != null) "#EXT-X-KEY:METHOD=NONE" else null
        if (keyLine != null && keyLine != lastKeyLine) {
            appendLine(keyLine)
            lastKeyLine = keyLine.takeUnless { segment.key == null }
        }
        if (segment.mapUri != null && segment.mapUri != lastMapUri) {
            appendLine("#EXT-X-MAP:URI=\"${segment.mapUri}\"")
            lastMapUri = segment.mapUri
        }
        appendLine("#EXTINF:${"%.3f".format(Locale.US, segment.durationMs / 1000.0)},")
        appendLine(segment.uri)
    }
    appendLine("#EXT-X-ENDLIST")
}

private fun hlsSnapshotKeyLine(key: HlsKeyInfo, mediaSequence: Long): String = buildString {
    append("#EXT-X-KEY:METHOD=").append(key.method)
    key.uri?.let { append(",URI=\"").append(it).append('"') }
    append(",IV=").append(key.iv ?: implicitHlsIv(mediaSequence))
    key.keyFormat?.let { append(",KEYFORMAT=\"").append(it).append('"') }
    key.keyFormatVersions?.let { append(",KEYFORMATVERSIONS=\"").append(it).append('"') }
}

/** RFC 8216 4.3.2.4: without an IV attribute the IV is the media sequence number, 128-bit big-endian. */
internal fun implicitHlsIv(mediaSequence: Long): String =
    "0x" + java.lang.Long.toHexString(mediaSequence).padStart(32, '0')

/**
 * Master playlist for a snapshot whose variant has a separate audio rendition: the captured video
 * playlist plus the captured audio playlist in one rendition group.
 */
internal fun buildHlsSnapshotMasterPlaylist(
    videoPlaylistUri: String,
    audioPlaylistUri: String,
    variantAttributes: Map<String, String>,
    audio: HlsAudioRendition
): String = buildString {
    fun quoted(value: String) = "\"" + value.replace("\"", "").replace("\n", " ").replace("\r", " ") + "\""
    appendLine("#EXTM3U")
    appendLine("#EXT-X-VERSION:6")
    append("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"$SNAPSHOT_AUDIO_GROUP\",NAME=")
    append(quoted(audio.name?.takeIf { it.isNotBlank() } ?: audio.language ?: "audio"))
    audio.language?.takeIf { it.isNotBlank() }?.let { append(",LANGUAGE=").append(quoted(it)) }
    audio.channels?.takeIf { it.isNotBlank() }?.let { append(",CHANNELS=").append(quoted(it)) }
    appendLine(",DEFAULT=YES,AUTOSELECT=YES,URI=${quoted(audioPlaylistUri)}")
    append("#EXT-X-STREAM-INF:BANDWIDTH=").append(variantAttributes["BANDWIDTH"]?.toLongOrNull() ?: 1L)
    variantAttributes["CODECS"]?.let { append(",CODECS=").append(quoted(it)) }
    variantAttributes["RESOLUTION"]?.let { append(",RESOLUTION=").append(it) }
    variantAttributes["FRAME-RATE"]?.let { append(",FRAME-RATE=").append(it) }
    appendLine(",AUDIO=\"$SNAPSHOT_AUDIO_GROUP\"")
    appendLine(videoPlaylistUri)
}

private const val SNAPSHOT_AUDIO_GROUP = "timeshift-audio"

/** Keeps the remote extension (`.ts`, `.aac`, `.m4s`, `.mp4`...) so Media3 picks the right extractor first. */
internal fun hlsLocalFileExtension(remoteUri: String, fallback: String = "ts"): String {
    val path = runCatching { URI(remoteUri).path }.getOrNull().orEmpty()
    val extension = path.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)
    return extension.takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isLetterOrDigit) } ?: fallback
}
