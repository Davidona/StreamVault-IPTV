@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.common.C
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.upstream.ParsingLoadable
import java.io.ByteArrayInputStream

/**
 * Works around HLS master playlists that omit the required NAME attribute on EXT-X-MEDIA.
 * Media3 rejects those playlists, while other HLS clients commonly accept them. Also drops
 * video-only CODECS from variants so muxed audio is discovered from segments (GitHub #384).
 */
internal class LenientHlsPlaylistParserFactory(
    private val stabilityTargetOffsetMs: Long? = null
) : HlsPlaylistParserFactory {
    private val delegateFactory = DefaultHlsPlaylistParserFactory()

    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> =
        wrap(delegateFactory.createPlaylistParser())

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        previousMediaPlaylist: HlsMediaPlaylist?
    ): ParsingLoadable.Parser<HlsPlaylist> =
        wrap(delegateFactory.createPlaylistParser(multivariantPlaylist, previousMediaPlaylist))

    private fun wrap(delegate: ParsingLoadable.Parser<HlsPlaylist>) =
        ParsingLoadable.Parser<HlsPlaylist> { uri, inputStream ->
            val manifest = inputStream.readBytes().toString(Charsets.UTF_8)
            val compatibleManifest = dropVideoOnlyVariantCodecs(addMissingMediaNames(manifest))
            val playlist = delegate.parse(uri, ByteArrayInputStream(compatibleManifest.toByteArray(Charsets.UTF_8)))
            if (playlist is HlsMediaPlaylist) applyStabilityTarget(playlist) else playlist
        }

    private fun applyStabilityTarget(playlist: HlsMediaPlaylist): HlsMediaPlaylist {
        val targetMs = stabilityTargetOffsetMs ?: return playlist
        if (targetMs <= 0 || targetMs > Long.MAX_VALUE / 1_000L) return playlist
        // Preserve finite/event intent and explicit provider starts.
        if (playlist.hasEndTag || playlist.playlistType != HlsMediaPlaylist.PLAYLIST_TYPE_UNKNOWN ||
            playlist.startOffsetUs != C.TIME_UNSET || playlist.targetDurationUs <= 0L
        ) return playlist
        // A window shorter than the request still gets as far back as it safely allows: a full
        // target-duration segment must remain before the start position, or the first load can
        // fall out of the window on the next playlist refresh.
        val targetUs = minOf(targetMs * 1_000L, playlist.durationUs - playlist.targetDurationUs)
        val control = playlist.serverControl
        val sourceTargetUs = when {
            control.partHoldBackUs != C.TIME_UNSET && playlist.partTargetDurationUs != C.TIME_UNSET ->
                control.partHoldBackUs
            control.holdBackUs != C.TIME_UNSET -> control.holdBackUs
            else -> 3L * playlist.targetDurationUs
        }
        if (sourceTargetUs >= targetUs) return playlist

        // Client-side equivalent of EXT-X-START:TIME-OFFSET=-target. Retaining the
        // original server control leaves Media3's speed-adjustment gate untouched.
        // Copy every unrelated field, including keys/maps, parts and interstitials.
        return HlsMediaPlaylist(
            playlist.playlistType, playlist.baseUri, playlist.tags, -targetUs, false,
            playlist.startTimeUs, playlist.hasDiscontinuitySequence, playlist.discontinuitySequence,
            playlist.mediaSequence, playlist.version, playlist.targetDurationUs, playlist.partTargetDurationUs,
            playlist.hasIndependentSegments, playlist.hasEndTag, playlist.hasProgramDateTime,
            playlist.protectionSchemes, playlist.segments, playlist.trailingParts, playlist.serverControl,
            playlist.renditionReports, playlist.interstitials, playlist.lastSeenInitSegment
        )
    }

    private fun addMissingMediaNames(manifest: String): String {
        var fallbackNameIndex = 0
        return manifest.lineSequence().joinToString("\n") { line ->
            val trimmedLine = line.trimStart()
            if (!trimmedLine.startsWith(MEDIA_TAG, ignoreCase = true)) {
                line
            } else {
                val attributes = trimmedLine.substringAfter(':', missingDelimiterValue = "")
                if (NAME_ATTRIBUTE.containsMatchIn(attributes)) {
                    line
                } else {
                    fallbackNameIndex += 1
                    "${line.trimEnd()},NAME=\"streamvault-rendition-$fallbackNameIndex\""
                }
            }
        }
    }

    /**
     * Many IPTV multivariant playlists declare only the video codec in a variant's CODECS
     * (`CODECS="avc1.4d401e"`) while the segments also carry muxed audio, often MP2. With
     * chunkless preparation Media3 builds the track list from that attribute alone, so the
     * muxed audio track never exists and the stream plays silently whatever decoder is used
     * (GitHub #384). Dropping CODECS from those variants makes Media3 read the first segment
     * to discover the real tracks. Variants that declare an audio codec, and playlists that
     * carry audio in separate EXT-X-MEDIA renditions, keep chunkless preparation.
     */
    private fun dropVideoOnlyVariantCodecs(manifest: String): String {
        val lines = manifest.lines()
        val hasSeparateAudioRendition = lines.any { line ->
            val trimmedLine = line.trimStart()
            if (!trimmedLine.startsWith(MEDIA_TAG, ignoreCase = true)) return@any false
            val attributes = trimmedLine.substringAfter(':')
            AUDIO_TYPE_ATTRIBUTE.containsMatchIn(attributes) && URI_ATTRIBUTE.containsMatchIn(attributes)
        }
        if (hasSeparateAudioRendition) return manifest
        var droppedCount = 0
        val rewritten = lines.joinToString("\n") { line ->
            val trimmedLine = line.trimStart()
            if (!trimmedLine.startsWith(STREAM_INF_TAG, ignoreCase = true)) return@joinToString line
            val attributes = trimmedLine.substringAfter(':')
            val codecs = CODECS_ATTRIBUTE.find(attributes)?.groupValues?.get(1) ?: return@joinToString line
            if (Util.getCodecCountOfType(codecs, C.TRACK_TYPE_VIDEO) == 0 ||
                Util.getCodecCountOfType(codecs, C.TRACK_TYPE_AUDIO) > 0
            ) return@joinToString line
            droppedCount += 1
            val strippedAttributes = attributes
                .replace(CODECS_ATTRIBUTE_WITH_SEPARATOR, "")
                .replace(SUPPLEMENTAL_CODECS_ATTRIBUTE_WITH_SEPARATOR, "")
                .trimEnd()
                .trimEnd(',')
            "${trimmedLine.substringBefore(':')}:$strippedAttributes"
        }
        if (droppedCount == 0) return manifest
        Log.i(TAG, "hls-codecs dropped video-only CODECS on $droppedCount variant(s); preparing from segments")
        return rewritten
    }

    private companion object {
        const val TAG = "LenientHlsParser"
        const val MEDIA_TAG = "#EXT-X-MEDIA:"
        const val STREAM_INF_TAG = "#EXT-X-STREAM-INF:"
        val NAME_ATTRIBUTE = Regex("(?:^|,)\\s*NAME\\s*=", RegexOption.IGNORE_CASE)
        val AUDIO_TYPE_ATTRIBUTE = Regex("(?:^|,)\\s*TYPE\\s*=\\s*AUDIO\\s*(?:,|$)")
        val URI_ATTRIBUTE = Regex("(?:^|,)\\s*URI\\s*=\\s*\"")
        val CODECS_ATTRIBUTE = Regex("(?:^|,)\\s*CODECS\\s*=\\s*\"([^\"]*)\"")
        val CODECS_ATTRIBUTE_WITH_SEPARATOR = Regex("(?<=^|,)\\s*CODECS\\s*=\\s*\"[^\"]*\"\\s*(?:,|$)")
        val SUPPLEMENTAL_CODECS_ATTRIBUTE_WITH_SEPARATOR =
            Regex("(?<=^|,)\\s*SUPPLEMENTAL-CODECS\\s*=\\s*\"[^\"]*\"\\s*(?:,|$)")
    }
}
