package com.streamvault.feature.playback.cast

import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.feature.playback.api.CastSubtitleTrack
import com.streamvault.feature.playback.api.CastTrackPreferences
import java.util.Locale

internal enum class CastReceiverTrackType { AUDIO, TEXT, VIDEO, OTHER }

/** A track as the receiver reports it, kept free of Cast SDK types so the choice can be unit tested. */
internal data class CastReceiverTrack(
    val id: Long,
    val type: CastReceiverTrackType,
    val language: String?
)

/** Side-loaded subtitle ids start here, well above the ids the receiver gives embedded tracks. */
internal const val SIDELOADED_SUBTITLE_TRACK_ID_BASE = 10_000L

internal fun sideloadedSubtitleTrackId(index: Int): Long = SIDELOADED_SUBTITLE_TRACK_ID_BASE + index

internal const val CAST_MIME_VTT = "text/vtt"
internal const val CAST_MIME_TTML = "application/ttml+xml"

/**
 * The Default Media Receiver renders WebVTT and TTML text tracks. Returns the MIME type to send,
 * or null when the receiver cannot render the file (SRT, ASS) or cannot fetch it (not http/https).
 */
internal fun castSubtitleMimeType(url: String, declaredMimeType: String?): String? {
    val scheme = url.trim().substringBefore("://", missingDelimiterValue = "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    when (declaredMimeType?.trim()?.lowercase()?.substringBefore(';')) {
        "text/vtt", "text/webvtt" -> return CAST_MIME_VTT
        "application/ttml+xml", "application/ttml", "application/dfxp+xml" -> return CAST_MIME_TTML
    }
    val extension = url.substringBefore('?').substringBefore('#')
        .substringAfterLast('/')
        .substringAfterLast('.', missingDelimiterValue = "")
        .lowercase()
    return when (extension) {
        "vtt", "webvtt" -> CAST_MIME_VTT
        "ttml", "dfxp" -> CAST_MIME_TTML
        else -> null
    }
}

/**
 * Keeps the subtitles the receiver can use, with their receiver MIME types, and marks the one that
 * matches what the phone shows. At most one is selected.
 */
internal fun castableSubtitleTracks(
    tracks: List<CastSubtitleTrack>,
    preferences: CastTrackPreferences
): List<CastSubtitleTrack> {
    val castable = tracks.mapNotNull { track ->
        castSubtitleMimeType(track.url, track.mimeType)?.let { mimeType -> track.copy(mimeType = mimeType) }
    }.distinctBy { it.url.trim() }
    if (!preferences.subtitlesEnabled) return castable.map { it.copy(selected = false) }
    val selectedIndex = castable.indexOfFirst { it.selected }.takeIf { it >= 0 }
        ?: castable.indexOfFirst { castLanguagesMatch(it.language, preferences.subtitleLanguage) }
    return castable.mapIndexed { index, track -> track.copy(selected = index == selectedIndex) }
}

/**
 * Picks the receiver tracks that match what the phone plays: the audio in the phone's language,
 * and the subtitle the phone shows (or none when the phone shows none). Video tracks stay as they
 * are. Returns null when nothing needs to change.
 */
internal fun chooseCastActiveTrackIds(
    tracks: List<CastReceiverTrack>,
    activeTrackIds: List<Long>,
    preferences: CastTrackPreferences,
    selectedSideloadedTrackId: Long?
): List<Long>? {
    if (tracks.isEmpty()) return null
    val byId = tracks.associateBy { it.id }
    val active = activeTrackIds.filter { it in byId }
    val audioTracks = tracks.filter { it.type == CastReceiverTrackType.AUDIO }
    val textTracks = tracks.filter { it.type == CastReceiverTrackType.TEXT }

    val keptOthers = active.filter {
        val type = byId.getValue(it).type
        type != CastReceiverTrackType.AUDIO && type != CastReceiverTrackType.TEXT
    }
    // Never leave a listed audio track unselected: an active set with no audio can mute the receiver.
    val audio = audioTracks.firstOrNull { castLanguagesMatch(it.language, preferences.audioLanguage) }
        ?.let { listOf(it.id) }
        ?: active.filter { byId.getValue(it).type == CastReceiverTrackType.AUDIO }.takeIf { it.isNotEmpty() }
        ?: listOfNotNull(audioTracks.firstOrNull()?.id)
    val text = when {
        !preferences.subtitlesEnabled -> null
        selectedSideloadedTrackId != null && selectedSideloadedTrackId in byId -> selectedSideloadedTrackId
        else -> textTracks.firstOrNull { castLanguagesMatch(it.language, preferences.subtitleLanguage) }?.id
            ?: textTracks.firstOrNull()?.takeIf { normalizedLanguage(preferences.subtitleLanguage) == null }?.id
    }

    val chosen = keptOthers + audio + listOfNotNull(text)
    return chosen.takeIf { it.toSet() != active.toSet() }
}

/** True when both tags name the same language, whatever code form they use (en, eng, en-US, ger/deu). */
internal fun castLanguagesMatch(first: String?, second: String?): Boolean {
    val a = normalizedLanguage(first) ?: return false
    return a == normalizedLanguage(second)
}

private fun normalizedLanguage(tag: String?): String? {
    val primary = tag?.trim()?.replace('_', '-')?.substringBefore('-')?.lowercase()
        ?.takeIf { it.isNotEmpty() && it !in UNDETERMINED_LANGUAGES }
        ?: return null
    val terminology = BIBLIOGRAPHIC_TO_TERMINOLOGY[primary] ?: primary
    return runCatching { Locale(terminology).isO3Language }.getOrNull()
        ?.takeIf { it.isNotEmpty() }
        ?: terminology
}

private val UNDETERMINED_LANGUAGES = setOf("und", "mul", "zxx", "mis", "qaa")

private val BIBLIOGRAPHIC_TO_TERMINOLOGY = mapOf(
    "alb" to "sqi", "arm" to "hye", "baq" to "eus", "bur" to "mya", "chi" to "zho",
    "cze" to "ces", "dut" to "nld", "fre" to "fra", "geo" to "kat", "ger" to "deu",
    "gre" to "ell", "ice" to "isl", "mac" to "mkd", "mao" to "mri", "may" to "msa",
    "per" to "fas", "rum" to "ron", "slo" to "slk", "tib" to "bod", "wel" to "cym"
)

/**
 * Display name of an audio format most Cast receivers cannot decode (Dolby formats play only
 * when the TV takes them over HDMI), or null when the receiver can play it or it is unknown.
 */
internal fun castUnsupportedAudioFormatName(sampleMimeType: String?): String? {
    val mime = sampleMimeType?.trim()?.lowercase() ?: return null
    return when {
        mime == "audio/mpeg-l2" -> "MP2"
        mime == "audio/mpeg-l1" -> "MP1"
        mime == "audio/ac3" -> "Dolby Digital (AC-3)"
        mime.startsWith("audio/eac3") -> "Dolby Digital Plus (E-AC-3)"
        mime == "audio/ac4" -> "Dolby AC-4"
        mime == "audio/true-hd" -> "Dolby TrueHD"
        mime.startsWith("audio/vnd.dts") -> "DTS"
        else -> null
    }
}

/** Dolby formats, which a TV may pass over HDMI to a soundbar or AV receiver instead of decoding. */
internal fun isDolbyAudioMimeType(sampleMimeType: String?): Boolean {
    val mime = sampleMimeType?.trim()?.lowercase() ?: return false
    return mime == "audio/ac3" || mime.startsWith("audio/eac3") || mime == "audio/ac4" || mime == "audio/true-hd"
}

/**
 * Whether the phone should convert the audio for this cast.
 *
 * [audioMimeType] and [videoMimeType] are what the phone plays now, or null when unknown (a zap
 * made while casting does not play on the phone). Unknown audio is converted only when the cast
 * it replaces was converted: channels of one provider usually share their audio format.
 * Only H.264 and H.265 video can be passed through; a VOD item needs a known duration.
 */
internal fun shouldConvertCastAudio(
    preference: CastAudioConversionPreference,
    audioMimeType: String?,
    videoMimeType: String?,
    isLive: Boolean,
    vodDurationMs: Long?,
    previousCastConverted: Boolean
): Boolean {
    if (preference == CastAudioConversionPreference.OFF) return false
    if (!isLive && (vodDurationMs == null || vodDurationMs <= 0L)) return false
    val video = videoMimeType?.trim()?.lowercase()?.takeIf { it.startsWith("video/") }
    if (video != null && video != "video/avc" && video != "video/hevc") return false
    val audio = audioMimeType?.trim()?.lowercase()?.takeIf { it.startsWith("audio/") }
        ?: return previousCastConverted
    if (castUnsupportedAudioFormatName(audio) == null) return false
    return !(preference == CastAudioConversionPreference.KEEP_DOLBY && isDolbyAudioMimeType(audio))
}
