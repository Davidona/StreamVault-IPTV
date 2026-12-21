@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.playback

import androidx.media3.common.C
import androidx.media3.common.Tracks

/** What the renderers can do with every track of one type in a loaded stream. */
internal enum class TrackTypeSupport {
    /** No track of this type is present, or the stream's tracks are not known yet. Never an error. */
    ABSENT,

    /** At least one track of this type can be played. */
    PLAYABLE,

    /** Tracks exist, none is playable, and at least one is encrypted without usable DRM support/keys. */
    UNPLAYABLE_DRM,

    /** Tracks exist and none is playable because no decoder supports the codec/format. */
    UNPLAYABLE_CODEC
}

/**
 * Classifies [trackType] in [tracks]. [FORMAT_UNSUPPORTED_DRM] is kept apart from a plain codec
 * mismatch: an encrypted AAC track without keys is not an unsupported codec.
 *
 * With [allowExceedsCapabilities] a track the device can decode only beyond its advertised limits still
 * counts as playable, so a heavy-but-decodable video is never reported as broken.
 */
internal fun analyzeTrackTypeSupport(
    tracks: Tracks,
    trackType: Int,
    allowExceedsCapabilities: Boolean = false
): TrackTypeSupport {
    val groups = tracks.groups.filter { it.type == trackType && it.length > 0 }
    if (groups.isEmpty()) return TrackTypeSupport.ABSENT
    var sawDrm = false
    for (group in groups) {
        for (index in 0 until group.length) {
            if (group.isTrackSupported(index, allowExceedsCapabilities)) return TrackTypeSupport.PLAYABLE
            if (group.getTrackSupport(index) == C.FORMAT_UNSUPPORTED_DRM) sawDrm = true
        }
    }
    return if (sawDrm) TrackTypeSupport.UNPLAYABLE_DRM else TrackTypeSupport.UNPLAYABLE_CODEC
}

/** Distinct sample MIME types of every track of [trackType], for diagnostics and error text. */
internal fun trackMimeTypes(tracks: Tracks, trackType: Int): List<String> =
    tracks.groups
        .filter { it.type == trackType }
        .flatMap { group ->
            (0 until group.length).mapNotNull { group.getTrackFormat(it).sampleMimeType }
        }
        .distinct()
