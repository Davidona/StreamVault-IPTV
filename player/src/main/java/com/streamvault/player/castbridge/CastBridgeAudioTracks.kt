@file:androidx.media3.common.util.UnstableApi

package com.streamvault.player.castbridge

import android.content.Context
import android.util.Pair
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector

/** [formats] as the tracks offered to the user, in the same order. */
internal fun describeAudioFormats(formats: List<Format>): List<CastBridgeAudioTrack> {
    val seen = HashMap<String, Int>()
    return formats.map { format ->
        val key = listOf(format.id, format.language, format.label, format.sampleMimeType, format.channelCount)
            .joinToString("|") { it?.toString().orEmpty() }
        val repeat = (seen[key] ?: 0) + 1
        seen[key] = repeat
        CastBridgeAudioTrack(
            id = "$key#$repeat",
            formatId = format.id,
            language = format.language,
            label = format.label,
            mimeType = format.sampleMimeType,
            channelCount = format.channelCount.coerceAtLeast(0)
        )
    }
}

/**
 * Index in [tracks] of the track [wanted] names, or null when none is it. [wanted] may come from an
 * earlier conversion of the stream, or from the phone's player, whose ids differ.
 */
internal fun matchAudioTrack(wanted: CastBridgeAudioTrack, tracks: List<CastBridgeAudioTrack>): Int? {
    val index = tracks.indexOfFirst { it.id == wanted.id }.takeIf { it >= 0 }
        ?: tracks.indexOfFirst { wanted.formatId != null && it.formatId == wanted.formatId && it.language == wanted.language }
            .takeIf { it >= 0 }
        ?: tracks.indexOfFirst { wanted.label != null && it.label == wanted.label && it.language == wanted.language }
    return index.takeIf { it >= 0 }
}

/** The tracks of the audio [groups] of a player that the phone can decode, the playing one marked. */
internal fun castBridgeAudioTracks(groups: List<Tracks.Group>): List<CastBridgeAudioTrack> {
    val supported = groups.flatMap { group ->
        (0 until group.length).filter { group.isTrackSupported(it, true) }.map { group to it }
    }
    return describeAudioFormats(supported.map { (group, index) -> group.getTrackFormat(index) })
        .mapIndexed { position, track ->
            val (group, index) = supported[position]
            track.copy(isSelected = group.isTrackSelected(index))
        }
}

/**
 * Selects the [wanted] audio track from the start, so no sound of another track is ever converted.
 * Without one, or when the stream has no such track, the usual rules choose.
 */
internal class CastBridgeTrackSelector(
    context: Context,
    private val wanted: CastBridgeAudioTrack?
) : DefaultTrackSelector(context) {

    private class Candidate(val renderer: Int, val definition: ExoTrackSelection.Definition, val format: Format)

    override fun selectAudioTrack(
        mappedTrackInfo: MappingTrackSelector.MappedTrackInfo,
        rendererFormatSupports: Array<out Array<IntArray>>,
        rendererMixedMimeTypeAdaptationSupports: IntArray,
        params: DefaultTrackSelector.Parameters
    ): Pair<ExoTrackSelection.Definition, Int>? {
        val chosen = wanted?.let { track ->
            val candidates = candidates(mappedTrackInfo, rendererFormatSupports)
            matchAudioTrack(track, describeAudioFormats(candidates.map { it.format }))?.let(candidates::get)
        }
        return if (chosen != null) {
            Pair.create(chosen.definition, chosen.renderer)
        } else {
            super.selectAudioTrack(
                mappedTrackInfo,
                rendererFormatSupports,
                rendererMixedMimeTypeAdaptationSupports,
                params
            )
        }
    }

    private fun candidates(
        info: MappingTrackSelector.MappedTrackInfo,
        supports: Array<out Array<IntArray>>
    ): List<Candidate> = buildList {
        for (renderer in 0 until info.rendererCount) {
            if (info.getRendererType(renderer) != C.TRACK_TYPE_AUDIO) continue
            val groups = info.getTrackGroups(renderer)
            for (groupIndex in 0 until groups.length) {
                val group = groups[groupIndex]
                for (index in 0 until group.length) {
                    val support = RendererCapabilities.getFormatSupport(supports[renderer][groupIndex][index])
                    if (support != C.FORMAT_HANDLED && support != C.FORMAT_EXCEEDS_CAPABILITIES) continue
                    add(Candidate(renderer, ExoTrackSelection.Definition(group, index), group.getFormat(index)))
                }
            }
        }
    }
}
