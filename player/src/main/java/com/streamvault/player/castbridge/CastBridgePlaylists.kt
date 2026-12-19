package com.streamvault.player.castbridge

import java.util.Locale
import kotlin.math.roundToLong

internal const val BRIDGE_PLAYLIST_NAME = "index.m3u8"
internal const val BRIDGE_VOD_INIT_NAME = "init.mp4"

internal fun liveInitName(initId: Int): String = "init-$initId.mp4"

internal fun liveSegmentName(sequence: Long): String = "live-$sequence.m4s"

internal fun vodSegmentName(index: Int): String = "vod-$index.m4s"

/** A segment in the live window. */
internal class LivePlaylistEntry(
    val sequence: Long,
    val initId: Int,
    val durationUs: Long,
    /** True when the timeline or codec setup changed just before this segment. */
    val discontinuity: Boolean
)

/** EXTINF rounded to the nearest second must not exceed the target duration (RFC 8216 4.4.3.1). */
internal fun hlsTargetDurationSeconds(durationUs: Long): Int =
    (durationUs / 1_000_000.0).roundToLong().toInt().coerceAtLeast(1)

internal fun buildLivePlaylist(
    entries: List<LivePlaylistEntry>,
    discontinuitySequence: Long,
    targetDurationSeconds: Int
): String = buildString {
    append("#EXTM3U\n")
    append("#EXT-X-VERSION:7\n")
    append("#EXT-X-TARGETDURATION:").append(targetDurationSeconds).append('\n')
    append("#EXT-X-MEDIA-SEQUENCE:").append(entries.firstOrNull()?.sequence ?: 0L).append('\n')
    append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(discontinuitySequence).append('\n')
    append("#EXT-X-INDEPENDENT-SEGMENTS\n")
    var currentInit: Int? = null
    for (entry in entries) {
        if (entry.discontinuity && currentInit != null) append("#EXT-X-DISCONTINUITY\n")
        if (entry.initId != currentInit) {
            append("#EXT-X-MAP:URI=\"").append(liveInitName(entry.initId)).append("\"\n")
            currentInit = entry.initId
        }
        append("#EXTINF:").append(formatSeconds(entry.durationUs)).append(",\n")
        append(liveSegmentName(entry.sequence)).append('\n')
    }
}

/** Number of segments in a VOD playlist of [totalDurationUs] cut every [segmentDurationUs]. */
internal fun vodSegmentCount(totalDurationUs: Long, segmentDurationUs: Long): Int =
    ((totalDurationUs + segmentDurationUs - 1) / segmentDurationUs).toInt().coerceAtLeast(1)

internal fun vodSegmentDurationUs(index: Int, totalDurationUs: Long, segmentDurationUs: Long): Long {
    val start = index * segmentDurationUs
    return (totalDurationUs - start).coerceIn(1L, segmentDurationUs)
}

/** A complete VOD playlist; segments are made when the receiver asks for them. */
internal fun buildVodPlaylist(totalDurationUs: Long, segmentDurationUs: Long): String = buildString {
    append("#EXTM3U\n")
    append("#EXT-X-VERSION:7\n")
    append("#EXT-X-TARGETDURATION:").append(hlsTargetDurationSeconds(segmentDurationUs)).append('\n')
    append("#EXT-X-MEDIA-SEQUENCE:0\n")
    append("#EXT-X-PLAYLIST-TYPE:VOD\n")
    append("#EXT-X-MAP:URI=\"").append(BRIDGE_VOD_INIT_NAME).append("\"\n")
    val count = vodSegmentCount(totalDurationUs, segmentDurationUs)
    for (index in 0 until count) {
        append("#EXTINF:").append(formatSeconds(vodSegmentDurationUs(index, totalDurationUs, segmentDurationUs))).append(",\n")
        append(vodSegmentName(index)).append('\n')
    }
    append("#EXT-X-ENDLIST\n")
}

private fun formatSeconds(durationUs: Long): String =
    String.format(Locale.US, "%.3f", durationUs / 1_000_000.0)
