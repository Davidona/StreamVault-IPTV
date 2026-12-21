@file:androidx.media3.common.util.UnstableApi

package com.streamvault.app.tvinput

import android.media.tv.TvTrackInfo
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks

/** One selectable audio or subtitle track as the TV framework sees it. */
internal data class TvTrackDescriptor(
    val tifType: Int,
    val id: String,
    val language: String?,
    val label: String?,
    val audioChannelCount: Int,
    val audioSampleRate: Int,
    val selected: Boolean
)

internal data class ParsedTvTrackId(val tifType: Int, val groupIndex: Int, val trackIndex: Int)

private const val AUDIO_PREFIX = "a"
private const val SUBTITLE_PREFIX = "s"

internal fun tifTypeForMedia3(trackType: Int): Int? = when (trackType) {
    C.TRACK_TYPE_AUDIO -> TvTrackInfo.TYPE_AUDIO
    C.TRACK_TYPE_TEXT -> TvTrackInfo.TYPE_SUBTITLE
    else -> null
}

private fun media3TypeForTif(tifType: Int): Int? = when (tifType) {
    TvTrackInfo.TYPE_AUDIO -> C.TRACK_TYPE_AUDIO
    TvTrackInfo.TYPE_SUBTITLE -> C.TRACK_TYPE_TEXT
    else -> null
}

/** Track ids are `<type><groupIndexAmongSameTypeGroups>_<trackIndexInGroup>`. */
internal fun tvTrackId(tifType: Int, groupIndex: Int, trackIndex: Int): String {
    val prefix = if (tifType == TvTrackInfo.TYPE_SUBTITLE) SUBTITLE_PREFIX else AUDIO_PREFIX
    return "$prefix${groupIndex}_$trackIndex"
}

internal fun parseTvTrackId(id: String?): ParsedTvTrackId? {
    if (id.isNullOrEmpty()) return null
    val tifType = when (id[0].toString()) {
        AUDIO_PREFIX -> TvTrackInfo.TYPE_AUDIO
        SUBTITLE_PREFIX -> TvTrackInfo.TYPE_SUBTITLE
        else -> return null
    }
    val parts = id.substring(1).split('_')
    if (parts.size != 2) return null
    val group = parts[0].toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val track = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
    return ParsedTvTrackId(tifType, group, track)
}

/** Supported audio and subtitle tracks of the current media, in player order. */
internal fun describeTvTracks(tracks: Tracks): List<TvTrackDescriptor> {
    val result = ArrayList<TvTrackDescriptor>()
    val indexByType = HashMap<Int, Int>()
    tracks.groups.forEach { group ->
        val tifType = tifTypeForMedia3(group.type) ?: return@forEach
        val groupIndex = indexByType.getOrDefault(group.type, 0)
        indexByType[group.type] = groupIndex + 1
        for (trackIndex in 0 until group.length) {
            if (!group.isTrackSupported(trackIndex)) continue
            val format = group.getTrackFormat(trackIndex)
            result += TvTrackDescriptor(
                tifType = tifType,
                id = tvTrackId(tifType, groupIndex, trackIndex),
                language = format.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED },
                label = format.label?.takeIf { it.isNotBlank() },
                audioChannelCount = if (tifType == TvTrackInfo.TYPE_AUDIO) format.channelCount.takeIf { it > 0 } ?: 0 else 0,
                audioSampleRate = if (tifType == TvTrackInfo.TYPE_AUDIO) format.sampleRate.takeIf { it > 0 } ?: 0 else 0,
                selected = group.isTrackSelected(trackIndex)
            )
        }
    }
    return result
}

internal fun TvTrackDescriptor.toTvTrackInfo(): TvTrackInfo =
    TvTrackInfo.Builder(tifType, id).apply {
        language?.let(::setLanguage)
        label?.let(::setDescription)
        if (tifType == TvTrackInfo.TYPE_AUDIO) {
            if (audioChannelCount > 0) setAudioChannelCount(audioChannelCount)
            if (audioSampleRate > 0) setAudioSampleRate(audioSampleRate)
        }
    }.build()

/** The id of the selected track of [tifType], or null when none is selected. */
internal fun selectedTvTrackId(tracks: List<TvTrackDescriptor>, tifType: Int): String? =
    tracks.firstOrNull { it.tifType == tifType && it.selected }?.id

/**
 * Selection parameters that select [trackId] (a subtitle null id disables subtitles), or null when
 * the request cannot be honoured (unknown id, audio deselect, unsupported type).
 */
internal fun TrackSelectionParameters.withTvTrackSelection(
    tifType: Int,
    trackId: String?,
    tracks: Tracks
): TrackSelectionParameters? {
    val media3Type = media3TypeForTif(tifType) ?: return null
    if (trackId == null) {
        return if (tifType == TvTrackInfo.TYPE_SUBTITLE) {
            buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        } else {
            null
        }
    }
    val parsed = parseTvTrackId(trackId)?.takeIf { it.tifType == tifType } ?: return null
    val group = tracks.groups.filter { it.type == media3Type }.getOrNull(parsed.groupIndex) ?: return null
    if (parsed.trackIndex >= group.length || !group.isTrackSupported(parsed.trackIndex)) return null
    return buildUpon()
        .setTrackTypeDisabled(media3Type, false)
        .clearOverridesOfType(media3Type)
        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, parsed.trackIndex))
        .build()
}
