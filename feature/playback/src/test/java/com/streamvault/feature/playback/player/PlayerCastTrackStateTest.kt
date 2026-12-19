package com.streamvault.feature.playback.player

import com.google.common.truth.Truth.assertThat
import com.streamvault.feature.playback.api.CastHlsSegmentFormat
import com.streamvault.feature.playback.api.CastMediaRequest
import com.streamvault.feature.playback.api.CastSubtitleTrack
import com.streamvault.player.HlsSegmentContainer
import com.streamvault.player.PlayerExternalSubtitle
import com.streamvault.player.PlayerTrack
import com.streamvault.player.SubtitleTrackSource
import com.streamvault.player.TrackType
import org.junit.Test

class PlayerCastTrackStateTest {

    private val request = CastMediaRequest(url = "https://example.test/live.m3u8", title = "Live")

    @Test
    fun `carries the phone's selected audio and subtitle languages`() {
        val result = applyPhoneTrackState(
            request = request,
            audioTracks = listOf(audio("en", selected = false), audio("fr", selected = true)),
            subtitleTracks = listOf(subtitle("de", selected = true)),
            externalSubtitle = null,
            hlsSegmentContainer = HlsSegmentContainer.TS
        )
        assertThat(result.trackPreferences.audioLanguage).isEqualTo("fr")
        assertThat(result.trackPreferences.subtitlesEnabled).isTrue()
        assertThat(result.trackPreferences.subtitleLanguage).isEqualTo("de")
        assertThat(result.hlsSegmentFormat).isEqualTo(CastHlsSegmentFormat.TS)
        assertThat(result.subtitleTracks).isEmpty()
    }

    @Test
    fun `subtitles off on the phone stay off`() {
        val result = applyPhoneTrackState(
            request = request,
            audioTracks = emptyList(),
            subtitleTracks = listOf(subtitle("de", selected = false)),
            externalSubtitle = null,
            hlsSegmentContainer = null
        )
        assertThat(result.trackPreferences.subtitlesEnabled).isFalse()
        assertThat(result.hlsSegmentFormat).isNull()
    }

    @Test
    fun `a shown added subtitle file is sent first and selected`() {
        val external = PlayerExternalSubtitle(
            uri = "file:///data/cache/sub.srt",
            language = "en",
            label = "English",
            source = SubtitleTrackSource.ONLINE
        )
        val result = applyPhoneTrackState(
            request = request.copy(subtitleTracks = listOf(CastSubtitleTrack("https://cdn.test/fr.vtt", "text/vtt", "fr"))),
            audioTracks = emptyList(),
            subtitleTracks = listOf(subtitle(null, selected = true, source = SubtitleTrackSource.ONLINE)),
            externalSubtitle = external,
            hlsSegmentContainer = HlsSegmentContainer.FMP4
        )
        assertThat(result.subtitleTracks.map { it.url }).containsExactly(external.uri, "https://cdn.test/fr.vtt").inOrder()
        assertThat(result.subtitleTracks.first().selected).isTrue()
        assertThat(result.trackPreferences.subtitleLanguage).isEqualTo("en")
        assertThat(result.hlsSegmentFormat).isEqualTo(CastHlsSegmentFormat.FMP4)
    }

    @Test
    fun `an added subtitle the phone no longer shows is not sent`() {
        val external = PlayerExternalSubtitle(
            uri = "https://subs.test/en.srt",
            language = "en",
            label = null,
            source = SubtitleTrackSource.STREMIO
        )
        val result = applyPhoneTrackState(
            request = request,
            audioTracks = emptyList(),
            subtitleTracks = listOf(subtitle("en", selected = true)),
            externalSubtitle = external,
            hlsSegmentContainer = null
        )
        assertThat(result.subtitleTracks).isEmpty()
    }

    private fun audio(language: String, selected: Boolean) = PlayerTrack(
        id = "a-$language",
        name = language,
        language = language,
        type = TrackType.AUDIO,
        isSelected = selected
    )

    private fun subtitle(
        language: String?,
        selected: Boolean,
        source: SubtitleTrackSource = SubtitleTrackSource.PROVIDER
    ) = PlayerTrack(
        id = "t-$language",
        name = language.orEmpty(),
        language = language,
        type = TrackType.TEXT,
        isSelected = selected,
        subtitleSource = source
    )
}
