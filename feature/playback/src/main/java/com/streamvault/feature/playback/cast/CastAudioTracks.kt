package com.streamvault.feature.playback.cast

import com.streamvault.player.PlayerTrack
import com.streamvault.player.TrackType
import com.streamvault.player.castbridge.CastBridgeAudioTrack
import java.util.Locale

/** A track of the phone's player, to be found again by the conversion. */
internal fun PlayerTrack.toCastBridgeAudioTrack() = CastBridgeAudioTrack(
    id = id,
    formatId = id,
    language = language,
    label = name,
    isSelected = isSelected
)

/**
 * The tracks of a converted cast for the player's audio menu. Names are unique: tracks that would
 * read the same also show their codec and channels, or a count. [numbered] names a track that has
 * neither a label nor a language.
 */
internal fun castAudioMenuTracks(
    tracks: List<CastBridgeAudioTrack>,
    locale: Locale,
    numbered: (Int) -> String
): List<PlayerTrack> {
    val names = tracks.mapIndexed { index, track ->
        track.label?.trim()?.takeIf { it.isNotEmpty() && !it.matches(NUMBERED_LABEL) }
            ?: track.language?.takeIf { it.isNotBlank() && it != "und" }
                ?.let { Locale.forLanguageTag(it).getDisplayLanguage(locale) }
                ?.takeIf { it.isNotBlank() }
                ?.replaceFirstChar { it.titlecase(locale) }
            ?: numbered(index + 1)
    }
    val detailed = names.mapIndexed { index, name ->
        val detail = tracks[index].formatDetail()
        if (detail != null && names.count { it == name } > 1) "$name ($detail)" else name
    }
    return tracks.mapIndexed { index, track ->
        val name = detailed[index]
        val repeat = detailed.take(index).count { it == name } + 1
        PlayerTrack(
            id = track.id,
            name = if (detailed.count { it == name } > 1) "$name $repeat" else name,
            language = track.language,
            type = TrackType.AUDIO,
            isSelected = track.isSelected
        )
    }
}

private val NUMBERED_LABEL = Regex("(?i)^track\\s*\\d+$")

private fun CastBridgeAudioTrack.formatDetail(): String? {
    val codec = when (mimeType) {
        "audio/mp4a-latm" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/mpeg-L2" -> "MP2"
        "audio/ac3" -> "AC-3"
        "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
        "audio/vnd.dts", "audio/vnd.dts.hd" -> "DTS"
        "audio/true-hd" -> "TrueHD"
        else -> null
    }
    val channels = when (channelCount) {
        1 -> "1.0"
        2 -> "2.0"
        6 -> "5.1"
        8 -> "7.1"
        else -> null
    }
    return listOfNotNull(codec, channels).joinToString(" ").ifEmpty { null }
}
