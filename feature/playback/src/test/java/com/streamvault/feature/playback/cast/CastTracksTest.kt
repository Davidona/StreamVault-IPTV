package com.streamvault.feature.playback.cast

import com.google.common.truth.Truth.assertThat
import com.streamvault.domain.model.CastAudioConversionPreference
import com.streamvault.feature.playback.api.CastSubtitleTrack
import com.streamvault.feature.playback.api.CastTrackPreferences
import org.junit.Test

class CastTracksTest {

    private val englishAudio = CastReceiverTrack(1, CastReceiverTrackType.AUDIO, "en")
    private val frenchAudio = CastReceiverTrack(2, CastReceiverTrackType.AUDIO, "fr")
    private val video = CastReceiverTrack(3, CastReceiverTrackType.VIDEO, null)
    private val englishText = CastReceiverTrack(4, CastReceiverTrackType.TEXT, "en")
    private val germanText = CastReceiverTrack(5, CastReceiverTrackType.TEXT, "de")

    @Test
    fun `switches the receiver to the phone's audio language and subtitle`() {
        val ids = chooseCastActiveTrackIds(
            tracks = listOf(englishAudio, frenchAudio, video, englishText, germanText),
            activeTrackIds = listOf(1L, 3L),
            preferences = CastTrackPreferences(audioLanguage = "fra", subtitlesEnabled = true, subtitleLanguage = "ger"),
            selectedSideloadedTrackId = null
        )
        assertThat(ids).containsExactly(3L, 2L, 5L)
    }

    @Test
    fun `keeps an audio track active when the phone's language is not offered`() {
        val ids = chooseCastActiveTrackIds(
            tracks = listOf(englishAudio, frenchAudio, englishText),
            activeTrackIds = emptyList(),
            preferences = CastTrackPreferences(audioLanguage = "es", subtitlesEnabled = true, subtitleLanguage = "en"),
            selectedSideloadedTrackId = null
        )
        assertThat(ids).containsExactly(1L, 4L)
    }

    @Test
    fun `keeps the receiver's active audio when no language preference matches`() {
        val ids = chooseCastActiveTrackIds(
            tracks = listOf(englishAudio, frenchAudio, englishText),
            activeTrackIds = listOf(2L),
            preferences = CastTrackPreferences(subtitlesEnabled = true, subtitleLanguage = "en"),
            selectedSideloadedTrackId = null
        )
        assertThat(ids).containsExactly(2L, 4L)
    }

    @Test
    fun `turns receiver subtitles off when the phone shows none`() {
        val ids = chooseCastActiveTrackIds(
            tracks = listOf(englishAudio, englishText),
            activeTrackIds = listOf(1L, 4L),
            preferences = CastTrackPreferences(subtitlesEnabled = false),
            selectedSideloadedTrackId = null
        )
        assertThat(ids).containsExactly(1L)
    }

    @Test
    fun `returns null when the receiver already plays the right tracks`() {
        val ids = chooseCastActiveTrackIds(
            tracks = listOf(englishAudio, englishText),
            activeTrackIds = listOf(4L, 1L),
            preferences = CastTrackPreferences(audioLanguage = "en", subtitlesEnabled = true, subtitleLanguage = "en"),
            selectedSideloadedTrackId = null
        )
        assertThat(ids).isNull()
    }

    @Test
    fun `a side-loaded subtitle the phone shows wins over an embedded one`() {
        val sideloaded = CastReceiverTrack(sideloadedSubtitleTrackId(0), CastReceiverTrackType.TEXT, "en")
        val ids = chooseCastActiveTrackIds(
            tracks = listOf(englishAudio, englishText, sideloaded),
            activeTrackIds = listOf(1L),
            preferences = CastTrackPreferences(subtitlesEnabled = true, subtitleLanguage = "en"),
            selectedSideloadedTrackId = sideloaded.id
        )
        assertThat(ids).containsExactly(1L, sideloaded.id)
    }

    @Test
    fun `an unlabelled phone subtitle picks the first receiver subtitle, a missing language picks none`() {
        val tracks = listOf(englishAudio, germanText, englishText)
        assertThat(
            chooseCastActiveTrackIds(tracks, listOf(1L), CastTrackPreferences(subtitlesEnabled = true), null)
        ).containsExactly(1L, 5L)
        assertThat(
            chooseCastActiveTrackIds(
                tracks,
                listOf(1L),
                CastTrackPreferences(subtitlesEnabled = true, subtitleLanguage = "ja"),
                null
            )
        ).isNull()
    }

    @Test
    fun `language tags match across code forms`() {
        assertThat(castLanguagesMatch("en", "eng")).isTrue()
        assertThat(castLanguagesMatch("en-US", "en_GB")).isTrue()
        assertThat(castLanguagesMatch("ger", "de")).isTrue()
        assertThat(castLanguagesMatch("fre", "fra")).isTrue()
        assertThat(castLanguagesMatch("en", "fr")).isFalse()
        assertThat(castLanguagesMatch("und", "und")).isFalse()
        assertThat(castLanguagesMatch(null, "en")).isFalse()
    }

    @Test
    fun `only http subtitles in WebVTT or TTML are sent to the receiver`() {
        assertThat(castSubtitleMimeType("https://subs.test/a.vtt", null)).isEqualTo(CAST_MIME_VTT)
        assertThat(castSubtitleMimeType("https://subs.test/a?id=1", "text/vtt")).isEqualTo(CAST_MIME_VTT)
        assertThat(castSubtitleMimeType("http://subs.test/a.ttml", "")).isEqualTo(CAST_MIME_TTML)
        assertThat(castSubtitleMimeType("https://subs.test/a.srt", "application/x-subrip")).isNull()
        assertThat(castSubtitleMimeType("file:///data/a.vtt", "text/vtt")).isNull()
        assertThat(castSubtitleMimeType("content://subs/a.vtt", null)).isNull()
    }

    @Test
    fun `castable subtitles mark the phone's language when none is marked`() {
        val tracks = castableSubtitleTracks(
            tracks = listOf(
                CastSubtitleTrack("https://subs.test/en.vtt", "text/vtt", language = "en"),
                CastSubtitleTrack("https://subs.test/de.srt", "application/x-subrip", language = "de"),
                CastSubtitleTrack("https://subs.test/fr.vtt", "", language = "fr")
            ),
            preferences = CastTrackPreferences(subtitlesEnabled = true, subtitleLanguage = "fra")
        )
        assertThat(tracks.map { it.url }).containsExactly("https://subs.test/en.vtt", "https://subs.test/fr.vtt").inOrder()
        assertThat(tracks.map { it.selected }).containsExactly(false, true).inOrder()
        assertThat(tracks.map { it.mimeType }).containsExactly(CAST_MIME_VTT, CAST_MIME_VTT)
    }

    @Test
    fun `castable subtitles keep an explicit selection and clear it when subtitles are off`() {
        val input = listOf(
            CastSubtitleTrack("https://subs.test/en.vtt", "text/vtt", language = "en"),
            CastSubtitleTrack("https://subs.test/addon.vtt", "", language = "en", selected = true)
        )
        assertThat(
            castableSubtitleTracks(input, CastTrackPreferences(subtitlesEnabled = true, subtitleLanguage = "en"))
                .map { it.selected }
        ).containsExactly(false, true).inOrder()
        assertThat(castableSubtitleTracks(input, CastTrackPreferences()).none { it.selected }).isTrue()
    }

    @Test
    fun `audio formats most receivers cannot decode are named for the warning`() {
        assertThat(castUnsupportedAudioFormatName("audio/mpeg-L2")).isEqualTo("MP2")
        assertThat(castUnsupportedAudioFormatName("audio/ac3")).isEqualTo("Dolby Digital (AC-3)")
        assertThat(castUnsupportedAudioFormatName("audio/eac3-joc")).isEqualTo("Dolby Digital Plus (E-AC-3)")
        assertThat(castUnsupportedAudioFormatName("audio/vnd.dts.hd")).isEqualTo("DTS")
        assertThat(castUnsupportedAudioFormatName("audio/mp4a-latm")).isNull()
        assertThat(castUnsupportedAudioFormatName("audio/mpeg")).isNull()
        assertThat(castUnsupportedAudioFormatName("Unknown")).isNull()
    }

    private fun convert(
        audio: String?,
        video: String? = "video/avc",
        preference: CastAudioConversionPreference = CastAudioConversionPreference.CONVERT_UNSUPPORTED,
        isLive: Boolean = true,
        durationMs: Long? = null,
        previous: Boolean = false
    ) = shouldConvertCastAudio(preference, audio, video, isLive, durationMs, previous)

    @Test
    fun `audio the receiver cannot decode is converted when the video can pass through`() {
        assertThat(convert("audio/mpeg-L2")).isTrue()
        assertThat(convert("audio/vnd.dts")).isTrue()
        assertThat(convert("audio/ac3", video = "video/hevc")).isTrue()
        assertThat(convert("audio/mp4a-latm")).isFalse()
        assertThat(convert("audio/mpeg")).isFalse()
        // MPEG-2 video cannot pass through, so the stream is sent as it is.
        assertThat(convert("audio/mpeg-L2", video = "video/mpeg2")).isFalse()
    }

    @Test
    fun `the setting can keep dolby audio or turn conversion off`() {
        val keepDolby = CastAudioConversionPreference.KEEP_DOLBY
        assertThat(convert("audio/ac3", preference = keepDolby)).isFalse()
        assertThat(convert("audio/eac3", preference = keepDolby)).isFalse()
        assertThat(convert("audio/mpeg-L2", preference = keepDolby)).isTrue()
        assertThat(convert("audio/mpeg-L2", preference = CastAudioConversionPreference.OFF)).isFalse()
        assertThat(convert(null, preference = CastAudioConversionPreference.OFF, previous = true)).isFalse()
    }

    @Test
    fun `unknown audio after a zap follows the previous cast`() {
        assertThat(convert(null, video = null, previous = true)).isTrue()
        assertThat(convert("Unknown", video = "Unknown", previous = true)).isTrue()
        assertThat(convert(null, video = null, previous = false)).isFalse()
    }

    @Test
    fun `vod is converted only with a known duration`() {
        assertThat(convert("audio/vnd.dts", isLive = false, durationMs = null)).isFalse()
        assertThat(convert("audio/vnd.dts", isLive = false, durationMs = 0L)).isFalse()
        assertThat(convert("audio/vnd.dts", isLive = false, durationMs = 5_400_000L)).isTrue()
    }
}
